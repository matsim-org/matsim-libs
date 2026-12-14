package org.matsim.contrib.ev.strategic.v2g;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.ChargingEndEvent;
import org.matsim.contrib.ev.charging.ChargingEndEventHandler;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.EnergyChargedEventHandler;
import org.matsim.contrib.ev.charging.QuitQueueAtChargerEvent;
import org.matsim.contrib.ev.charging.QuitQueueAtChargerEventHandler;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysis;
import org.matsim.contrib.ev.strategic.power.DynamicChargingStrategy;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Plan;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Request;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Step;
import org.matsim.contrib.ev.withinday.WithinDayEvUtils;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.vehicles.Vehicle;

import com.google.common.base.Preconditions;

/**
 * Shared, receding-horizon operator. Before profit optimization, a max-flow
 * reservation minimizes the fleet's total departure-energy shortfall. Unreachable
 * targets are reduced only to the reserved achievable energies, not discarded.
 * Emergency minimum-SoC recovery still takes priority (earliest departure first),
 * and vehicle/aggregate power limits remain hard. Both resolution algorithms
 * protect the resulting reservations from optional profit-driven trading.
 */
public final class V2GOperator implements EnergyChargedEventHandler, ChargingEndEventHandler,
        QuitQueueAtChargerEventHandler, IterationEndsListener {
    private static final Logger logger = LogManager.getLogger(V2GOperator.class);
    private final V2GOperatorParameters parameters;
    private final V2GMembership membership;
    private final V2GChargingTariff tariff;
    private final double chargeTimeStep;
    private final double simulationEndTime;
    private final ChargingTariffAnalysis analysis;
    private final Map<Id<Vehicle>, Session> sessions = new LinkedHashMap<>();
    private Map<Session, TimeSequence<Double>> schedules = Map.of();
    private Map<Session, Double> tickPowers = Map.of();
    // Events can arrive after another partition advances dispatch or retires a session.
    // Remove entries on receipt; unmatched commands (e.g. fully clipped by a charger)
    // are retained until iteration reset, since absence of an event is not an acknowledgement.
    private final Map<TransferKey, Dispatch> pendingTransfers = new HashMap<>();
    private Set<Session> plannedSessions = Set.of();
    private Map<Session, Double> plannedDepartures = Map.of();
    private Map<Session, Double> expectedEnergy = Map.of();
    private final Map<Session, Integer> realizedDirections = new HashMap<>();
    private double tickTime = Double.NaN;
    private long operatorInterval = Long.MIN_VALUE;
    private long plannedInterval = Long.MIN_VALUE;
    private boolean invalidated;
    private boolean recovering;
    private int infeasibleReplans;

    public V2GOperator(V2GOperatorParameters parameters, V2GMembership membership, V2GChargingTariff tariff,
            double chargeTimeStep, double simulationEndTime) {
        this(parameters, membership, tariff, chargeTimeStep, simulationEndTime, null);
    }

    public V2GOperator(V2GOperatorParameters parameters, V2GMembership membership, V2GChargingTariff tariff,
            double chargeTimeStep, double simulationEndTime, ChargingTariffAnalysis analysis) {
        Preconditions.checkArgument(Double.isFinite(chargeTimeStep) && chargeTimeStep > 0.0);
        Preconditions.checkArgument(parameters.getTimestep() >= chargeTimeStep
                && parameters.getTimestep() % chargeTimeStep == 0.0,
                "operator interval must be a multiple of the EV charging interval");
        Preconditions.checkArgument(Double.isFinite(simulationEndTime) && simulationEndTime > 0.0);
        validatePowerLimits(parameters.getMaximumChargingPower_kW(), chargeTimeStep, simulationEndTime);
        validatePowerLimits(parameters.getMaximumFeedingPower_kW(), chargeTimeStep, simulationEndTime);
        this.parameters = parameters;
        this.membership = membership;
        this.tariff = tariff;
        this.chargeTimeStep = chargeTimeStep;
        this.simulationEndTime = simulationEndTime;
        this.analysis = analysis;
    }

    public synchronized ChargingStrategy createChargingStrategy(Person person, Activity activity,
            ElectricVehicle vehicle,
            Charger charger, DoubleSupplier estimatedEndTime) {
        return createChargingStrategy(person, activity, vehicle, charger, estimatedEndTime, null);
    }

    /** Session-level agreement supplied by a customer planner; no itinerary is required. */
    public synchronized ChargingStrategy createChargingStrategy(Person person, ElectricVehicle vehicle,
            Charger charger, DoubleSupplier estimatedEndTime, DoubleUnaryOperator departureEnergyAtStart) {
        return createChargingStrategy(person, vehicle, charger, t -> estimatedEndTime.getAsDouble(), departureEnergyAtStart);
    }

    /** Departure estimates receive the current dispatch time, including on subsequent replans. */
    public synchronized ChargingStrategy createChargingStrategy(Person person, ElectricVehicle vehicle,
            Charger charger, DoubleUnaryOperator estimatedEndTime, DoubleUnaryOperator departureEnergyAtStart) {
        Session session = createChargingStrategy(person, null, vehicle, charger, estimatedEndTime, null);
        session.departureEnergyAtStart = Preconditions.checkNotNull(departureEnergyAtStart);
        return session;
    }

    /** Constant session target, in J. */
    public synchronized ChargingStrategy createChargingStrategy(Person person, ElectricVehicle vehicle,
            Charger charger, DoubleSupplier estimatedEndTime, double departureEnergy) {
        Preconditions.checkArgument(Double.isFinite(departureEnergy) && departureEnergy >= 0.0);
        return createChargingStrategy(person, null, vehicle, charger, estimatedEndTime, departureEnergy);
    }

    private Session createChargingStrategy(Person person, Activity activity, ElectricVehicle vehicle,
            Charger charger, DoubleSupplier estimatedEndTime, Double requestedEnergy) {
        return createChargingStrategy(person, activity, vehicle, charger, t -> estimatedEndTime.getAsDouble(), requestedEnergy);
    }

    private Session createChargingStrategy(Person person, Activity activity, ElectricVehicle vehicle,
            Charger charger, DoubleUnaryOperator estimatedEndTime, Double requestedEnergy) {
        Preconditions.checkArgument(membership.contains(person.getId(), charger.getId()),
                "not enrolled in this operator");

        double minimumSoc = 0.0;
        minimumSoc = StrategicChargingUtils.getMinimumSoc(person, minimumSoc);
        minimumSoc = V2GAttributes.getMinimumSoc(person, minimumSoc);

        double maximumSoc = 1.0;
        maximumSoc = WithinDayEvUtils.getMaximumSoc(vehicle, maximumSoc);
        maximumSoc = V2GAttributes.getMaximumSoc(person, maximumSoc);

        double departureSoc = minimumSoc;
        if (activity != null) {
            departureSoc = V2GAttributes.getDepartureSoc(activity, departureSoc);
        }
        if (requestedEnergy != null) {
            departureSoc = Math.max(minimumSoc, Math.min(maximumSoc, requestedEnergy / vehicle.getBattery().getCapacity()));
        }

        Preconditions.checkArgument(Double.isFinite(minimumSoc) && minimumSoc >= 0.0
                && Double.isFinite(maximumSoc) && maximumSoc >= minimumSoc && maximumSoc <= 1.0,
                "Invalid V2G SoC bounds for person %s", person.getId());
        Preconditions.checkArgument(Double.isFinite(departureSoc) && departureSoc >= minimumSoc
                && departureSoc <= maximumSoc, "Invalid V2G departure SoC for person %s", person.getId());

        double minimumEnergy = minimumSoc * vehicle.getBattery().getCapacity();
        double maximumEnergy = maximumSoc * vehicle.getBattery().getCapacity();
        double departureEnergy = departureSoc * vehicle.getBattery().getCapacity();

        Session session = new Session(vehicle, charger, estimatedEndTime,
                minimumEnergy, maximumEnergy, departureEnergy);
        sessions.put(vehicle.getId(), session);
        return session;
    }

    private synchronized double power(Session session, double now, double period) {
        Preconditions.checkArgument(period == chargeTimeStep, "unexpected EV charging interval");
        Preconditions.checkArgument(Double.isFinite(now) && now >= 0.0 && now % chargeTimeStep == 0.0,
                "V2G dispatch must use EV charging ticks");
        if (now >= simulationEndTime || sessions.get(session.vehicle.getId()) != session) {
            return 0.0;
        }
        if (tickTime != now) {
            updateInterval(now);
            List<State> plugged = snapshot(now);
            Set<Session> currentSessions = plugged.stream().map(State::session).collect(Collectors.toSet());
            boolean outsideBounds = plugged.stream().anyMatch(s -> s.energy() < s.session().minimumEnergy
                    || s.energy() > s.session().maximumEnergy);
            boolean changed = plugged.stream()
                    .anyMatch(s -> plannedDepartures.getOrDefault(s.session(), s.end()) != s.end()
                            || Math.abs(expectedEnergy.getOrDefault(s.session(), s.energy()) - s.energy()) > 1e-3);
            if (plannedInterval != operatorInterval || !plannedSessions.equals(currentSessions) || invalidated
                    || recovering || outsideBounds || changed) {
                replan(now, plugged);
                plannedSessions = Set.copyOf(currentSessions);
                plannedDepartures = plugged.stream().collect(Collectors.toUnmodifiableMap(State::session, State::end));
                plannedInterval = operatorInterval;
                invalidated = false;
            }
            recovering = outsideBounds;
            // Snapshot every vehicle before any charger applies this tick. Subsequent
            // callbacks must not reallocate energy already dispatched to another car.
            Map<Session, Double> powers = new HashMap<>();
            double charge = 0.0;
            double feed = 0.0;
            for (State state : plugged) {
                double requested = schedules.getOrDefault(state.session(), TimeSequence.of(0.0)).at(now);
                double available = requested >= 0.0
                        ? Math.max(0.0, state.session().maximumEnergy - state.energy())
                        : Math.max(0.0, state.energy() - state.session().minimumEnergy);
                double powerLimit = requested >= 0.0 ? state.chargingPower() : state.feedingPower();
                double bounded = Math.copySign(Math.min(Math.min(Math.abs(requested), powerLimit),
                        available / chargeTimeStep), requested);
                if (Math.abs(bounded - requested) > 1e-6) {
                    invalidated = true;
                }
                powers.put(state.session(), bounded);
                charge += Math.max(0.0, bounded) * chargeTimeStep;
                feed += Math.max(0.0, -bounded) * chargeTimeStep;
            }
            double chargeScale = charge == 0.0 ? 1.0
                    : Math.min(1.0, parameters.getMaximumChargingPower_kW().at(now) * 1000.0 * chargeTimeStep / charge);
            double feedScale = feed == 0.0 ? 1.0
                    : Math.min(1.0, parameters.getMaximumFeedingPower_kW().at(now) * 1000.0 * chargeTimeStep / feed);
            powers.replaceAll((s, p) -> p * (p >= 0.0 ? chargeScale : feedScale));
            tickPowers = Map.copyOf(powers);
            expectedEnergy = plugged.stream().collect(Collectors.toUnmodifiableMap(State::session,
                    s -> s.energy() + tickPowers.get(s.session()) * chargeTimeStep));
            tickTime = now;
        }
        double power = tickPowers.getOrDefault(session, 0.0);
        if (power != 0.0) {
            pendingTransfers.putIfAbsent(new TransferKey(session.vehicle.getId(), session.charger.getId(), now),
                    new Dispatch(session, power));
        }
        return power;
    }

    private List<State> snapshot(double now) {
        List<State> plugged = new ArrayList<>();
        for (Session session : sessions.values()) {
            boolean isPlugged = session.charger.getLogic().getPluggedVehicles().stream()
                    .anyMatch(cv -> cv.ev() == session.vehicle && cv.strategy() == session);
            if (!isPlugged) {
                continue;
            }
            if (session.departureEnergyAtStart != null) {
                double requested = session.departureEnergyAtStart.applyAsDouble(now);
                Preconditions.checkArgument(Double.isFinite(requested) && requested >= 0.0);
                session.departureEnergy = Math.max(session.minimumEnergy, Math.min(session.maximumEnergy, requested));
                session.departureEnergyAtStart = null;
            }
            double end = Math.min(simulationEndTime, session.estimatedEndTime.applyAsDouble(now));
            Preconditions.checkState(Double.isFinite(end), "non-finite V2G departure estimate");
            // Match ChargingWithQueueingLogic: a tick started before unplugging is
            // applied in full, even if departure occurs during that tick.
            end = Math.ceil(end / chargeTimeStep) * chargeTimeStep;
            if (end <= now) {
                continue;
            }
            double vehiclePower = session.vehicle.getChargingPower().calcChargingPower(session.charger.getSpecification());
            Preconditions.checkState(Double.isFinite(vehiclePower) && vehiclePower >= 0.0);
            double chargingPower = Math.min(session.charger.getPlugPower(), vehiclePower);
            double feedingPower = ElectricFleetUtils.calculateMaximumFeedingPower(session.vehicle,
                    session.charger.getSpecification());
            Preconditions.checkState(Double.isFinite(chargingPower) && chargingPower >= 0.0);
            double energy = session.vehicle.getBattery().getCharge();
            Preconditions.checkState(Double.isFinite(energy) && energy >= 0.0);
            plugged.add(new State(session, end, energy, chargingPower, feedingPower));
        }
        plugged.sort(Comparator.comparingDouble(State::end).reversed()
                .thenComparing(s -> s.session().vehicle.getId().toString()));
        return plugged;
    }

    private void replan(double now, List<State> plugged) {
        if (plugged.isEmpty()) {
            schedules = Map.of();
            return;
        }
        List<Step> steps = steps(now, plugged);
        double duration = steps.getFirst().end() - now;
        double remainingImport = steps.getFirst().chargingLimit();
        double remainingExport = steps.getFirst().feedingLimit();
        Map<Session, Double> emergency = new HashMap<>();
        // Emergency recovery precedes optional trading; earlier departures win
        // when the operator cannot repair every out-of-band arrival immediately.
        for (State state : plugged.stream().sorted(Comparator.comparingDouble(State::end)
                .thenComparing(s -> s.session().vehicle.getId().toString())).toList()) {
            double energy = state.energy();
            Session session = state.session();
            if (energy < session.minimumEnergy) {
                double amount = Math.min(Math.min(session.minimumEnergy - energy, state.chargingPower() * duration),
                        remainingImport);
                emergency.put(session, amount);
                remainingImport -= amount;
            } else if (energy > session.maximumEnergy) {
                double amount = Math.min(Math.min(energy - session.maximumEnergy, state.feedingPower() * duration),
                        remainingExport);
                emergency.put(session, -amount);
                remainingExport -= amount;
            }
        }

        List<Request> requests = new ArrayList<>();
        for (State state : plugged) {
            Session session = state.session();
            double first = emergency.getOrDefault(session, Double.NaN);
            double repaired = state.energy() + (Double.isNaN(first) ? 0.0 : first);
            // Out-of-band arrivals may remain out of band if physical/aggregate
            // limits prevent immediate recovery, but may never worsen it.
            requests.add(new Request(session.vehicle.getId().toString(), state.energy(),
                    Math.min(session.minimumEnergy, repaired), Math.max(session.maximumEnergy, repaired),
                    session.departureEnergy,
                    state.energy() > session.maximumEnergy ? 0.0 : state.chargingPower(),
                    state.energy() < session.minimumEnergy ? 0.0 : state.feedingPower(), state.end(), first,
                    emergency.containsKey(session) ? 0 : realizedDirections.getOrDefault(session, 0)));
        }

        Map<String, Plan> baseline = V2GSequentialPlanner.reserveBestEffort(requests, steps)
                .orElseThrow(() -> new IllegalStateException("V2G mandatory recovery allocation unexpectedly infeasible"));
        List<Request> achievable = new ArrayList<>();
        double shortfall = 0.0;
        for (Request request : requests) {
            double target = Math.max(request.minimumEnergy(), Math.min(request.minimumEndEnergy(),
                    Math.min(request.maximumEnergy(), baseline.get(request.id()).endEnergy().getLast())));
            shortfall += Math.max(0.0, request.minimumEndEnergy() - target);
            achievable.add(new Request(request.id(), request.initialEnergy(), request.minimumEnergy(), request.maximumEnergy(),
                    target, request.chargingPower(), request.feedingPower(), request.endTime(), request.firstEnergy(),
                    request.currentDirection()));
        }
        if (shortfall > 1e-3) {
            infeasibleReplans++;
            logger.warn("V2G operator {} cannot fully satisfy departure targets at {}; charging best effort (shortfall {} kWh)",
                    parameters.getOperatorId(), now, shortfall / EvUnits.J_PER_kWh);
        }
        Map<String, Plan> selected = select(achievable, steps, baseline);
        if (selected == null) {
            logger.warn("V2G operator {} profit optimization failed at {}; using feasible charging reservations",
                    parameters.getOperatorId(), now);
            selected = baseline;
        }
        Map<Session, TimeSequence<Double>> result = new HashMap<>();
        for (State state : plugged) {
            Plan plan = selected.get(state.session().vehicle.getId().toString());
            TimeSequence.SlotBuilder<Double> schedule = TimeSequence.slotBuilder(0.0);
            for (int t = 0; t < steps.size(); t++) {
                Step step = steps.get(t);
                schedule.slot(step.start(), step.end(),
                        (plan.chargingEnergy().get(t) - plan.feedingEnergy().get(t)) / (step.end() - step.start()));
            }
            result.put(state.session(), schedule.build());
        }
        schedules = Map.copyOf(result);
    }

    private Map<String, Plan> select(List<Request> requests, List<Step> steps, Map<String, Plan> baseline) {
        if (parameters.getResolutionAlgorithm() == V2GOperatorParameters.ResolutionAlgorithm.Sequential) {
            return V2GSequentialPlanner.run(requests, steps, baseline).orElse(null);
        }
        Map<String, Plan> fixed = new LinkedHashMap<>();
        for (Request request : requests) {
            var solution = V2GProfitMaximization.run(requests, steps, request.id(), fixed);
            if (solution.isEmpty()) {
                return null;
            }
            fixed.put(request.id(), solution.get().get(request.id()));
        }
        return fixed;
    }

    private List<Step> steps(double now, List<State> plugged) {
        double end = plugged.stream().mapToDouble(State::end).max().orElseThrow();
        TreeSet<Double> boundaries = new TreeSet<>();
        boundaries.add(now);
        boundaries.add(Math.min(end, now + chargeTimeStep));
        plugged.forEach(s -> boundaries.add(s.end()));
        for (var slot : parameters.getMaximumChargingPower_kW().slots(now, end)) {
            boundaries.add(slot.start());
            boundaries.add(slot.end());
        }
        for (var slot : parameters.getMaximumFeedingPower_kW().slots(now, end)) {
            boundaries.add(slot.start());
            boundaries.add(slot.end());
        }
        for (double time = (Math.floor(now / parameters.getTimestep()) + 1.0)
                * parameters.getTimestep(); time < end; time += parameters.getTimestep()) {
            boundaries.add(time);
        }
        List<Double> times = new ArrayList<>(boundaries);
        List<Step> result = new ArrayList<>();
        for (int t = 0; t < times.size() - 1; t++) {
            double start = times.get(t);
            double stop = times.get(t + 1);
            double charging = parameters.getMaximumChargingPower_kW().at(start) * 1000.0 * (stop - start);
            double feeding = parameters.getMaximumFeedingPower_kW().at(start) * 1000.0 * (stop - start);
            result.add(new Step(start, stop, charging, feeding,
                    averagePrice(parameters.getChargingPrice_kWh(), start, stop),
                    averagePrice(parameters.getFeedingPrice_kWh(), start, stop),
                    Double.doubleToLongBits(start),
                    (long) Math.floor(start / parameters.getTimestep())));
        }
        return result;
    }

    private static double averagePrice(TimeSequence<Double> prices, double start, double end) {
        double total = 0.0;
        for (var slot : prices.slots(start, end)) {
            Preconditions.checkArgument(Double.isFinite(slot.value()), "V2G prices must be finite");
            total += slot.duration() * slot.value();
        }
        return total / (end - start);
    }

    private static void validatePowerLimits(TimeSequence<Double> limits, double tick, double end) {
        Preconditions.checkNotNull(limits, "V2G power limits are required");
        for (var slot : limits.slots(0.0, end)) {
            Preconditions.checkArgument(slot.value() != null && slot.value() >= 0.0,
                    "V2G power limits must be nonnegative kW (or positive infinity)");
            Preconditions.checkArgument(slot.start() % tick == 0.0,
                    "V2G power-limit changes must align with EV charging ticks");
        }
    }

    private void updateInterval(double now) {
        long interval = (long) Math.floor(now / parameters.getTimestep());
        if (operatorInterval != interval) {
            operatorInterval = interval;
            realizedDirections.clear();
        }
    }

    @Override
    public synchronized void handleEvent(EnergyChargedEvent event) {
        Dispatch dispatch = pendingTransfers.remove(
                new TransferKey(event.getVehicleId(), event.getChargerId(), event.getTime()));
        if (dispatch == null) {
            return;
        }
        double energy = event.getEnergy();
        double price = averagePrice(
                energy >= 0.0 ? parameters.getChargingPrice_kWh() : parameters.getFeedingPrice_kWh(),
                event.getTime(), event.getTime() + chargeTimeStep);
        double costOrRevenue = Math.abs(energy) / EvUnits.J_PER_kWh * price;
        tariff.record(energy, costOrRevenue);
        if (analysis != null) {
            analysis.recordGridTransfer(parameters.getOperatorId(), tariff.getId(), event.getTime(), energy, costOrRevenue);
        }
        // A late event must not rewind the operator interval or modify a newer tick.
        // Newer dispatches already reconcile actual battery energy in snapshot().
        if (event.getTime() == tickTime && sessions.get(event.getVehicleId()) == dispatch.session()) {
            if (energy != 0.0) {
                realizedDirections.put(dispatch.session(), energy > 0.0 ? 1 : -1);
            }
            if (Math.abs(energy - dispatch.power() * chargeTimeStep) > 1e-3) {
                invalidated = true;
            }
        }
    }

    @Override
    public synchronized void handleEvent(ChargingEndEvent event) {
        remove(event.getVehicleId(), event.getChargerId());
    }

    @Override
    public synchronized void handleEvent(QuitQueueAtChargerEvent event) {
        remove(event.getVehicleId(), event.getChargerId());
    }

    private void remove(Id<Vehicle> vehicle, Id<Charger> charger) {
        Session session = sessions.get(vehicle);
        if (session != null && session.charger.getId().equals(charger)) {
            sessions.remove(vehicle);
        }
    }

    @Override
    public synchronized void reset(int iteration) {
        sessions.clear();
        schedules = Map.of();
        tickPowers = Map.of();
        pendingTransfers.clear();
        plannedSessions = Set.of();
        plannedDepartures = Map.of();
        expectedEnergy = Map.of();
        realizedDirections.clear();
        tickTime = Double.NaN;
        operatorInterval = Long.MIN_VALUE;
        plannedInterval = Long.MIN_VALUE;
        invalidated = false;
        recovering = false;
        infeasibleReplans = 0;
        tariff.resetAccounting();
    }

    @Override
    public synchronized void notifyIterationEnds(IterationEndsEvent event) {
        if (!tariff.updatePrice()) {
            logger.warn(
                    "V2G operator {} has no positive net delivered energy; retaining its tariff price. Statistics: {}",
                    parameters.getOperatorId(), tariff.getStatistics());
        }
    }

    public synchronized int getInfeasibleReplans() {
        return infeasibleReplans;
    }

    private record TransferKey(Id<Vehicle> vehicle, Id<Charger> charger, double time) {
    }

    private record Dispatch(Session session, double power) {
    }

    private record State(Session session, double end, double energy, double chargingPower, double feedingPower) {
    }

    private final class Session extends DynamicChargingStrategy {
        private final ElectricVehicle vehicle;
        private final Charger charger;
        private final DoubleUnaryOperator estimatedEndTime;
        private final double minimumEnergy;
        private final double maximumEnergy;
        private double departureEnergy;
        private DoubleUnaryOperator departureEnergyAtStart;

        private Session(ElectricVehicle vehicle, Charger charger, DoubleUnaryOperator estimatedEndTime,
                double minimumEnergy, double maximumEnergy, double departureEnergy) {
            this.vehicle = vehicle;
            this.charger = charger;
            this.estimatedEndTime = estimatedEndTime;
            this.minimumEnergy = minimumEnergy;
            this.maximumEnergy = maximumEnergy;
            this.departureEnergy = departureEnergy;
        }

        @Override
        public double getPower(double now, double chargeTimeStep) {
            return power(this, now, chargeTimeStep);
        }
    }
}
