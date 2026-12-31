package org.matsim.contrib.ev.strategic.power;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.ChargingPower;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.discharging.DriveEnergyConsumption;
import org.matsim.contrib.ev.fleet.ElectricFleetSpecification;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.fleet.ElectricVehicleSpecification;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.PlanEnergyForecast;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotFactory.HasChargingPlanActivity;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.power.DailyCostMinimization.Solution;
import org.matsim.contrib.ev.strategic.tariff.ChargingCostHelper;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.HasChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ManagedChargingTariff;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.WithinDayEvUtils;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.VehicleUtils;

/**
 * Plans customer-side departure targets over the day. Managed service tariffs
 * execute individual sessions, without receiving the customer's itinerary.
 * At the next charging decision, deviations from forecast arrival energy trigger
 * optimization of the remaining opportunities using actual energy. Forecast
 * travel consumption and future availability remain customer-side estimates.
 */
public class DailySmartPowerStrategy implements PowerStrategy {
    static public final String NAME = "daily";

    private final ElectricFleetSpecification fleetSpecification;
    private final DriveEnergyConsumption.Factory driveEnergyConsumptionFactory;
    private final ChargingPower.Factory chargingPowerFactory;
    private final String chargingMode;
    private final Network network;
    private final TravelTime travelTime;
    private final TimeInterpretation timeInterpretation;
    private final ChargingInfrastructureSpecification infrastructure;
    private final double chargeTimeStep;
    private final ChargingTariffRegistry tariffRegistry;
    private final ChargingStrategyResolver chargingStrategyResolver;
    private final double simulationEndTime;

    public DailySmartPowerStrategy(
            ElectricFleetSpecification fleetSpecification,
            DriveEnergyConsumption.Factory driveEnergyConsumptionFactory,
            ChargingPower.Factory chargingPowerFactory,
            String chargingMode,
            Network network,
            TravelTime travelTime,
            TimeInterpretation timeInterpretation,
            ChargingInfrastructureSpecification infrastructure,
            double chargeTimeStep,
            double simulationEndTime,
            ChargingTariffRegistry tariffRegistry) {
        this.fleetSpecification = fleetSpecification;
        this.driveEnergyConsumptionFactory = driveEnergyConsumptionFactory;
        this.chargingPowerFactory = chargingPowerFactory;
        this.chargingMode = chargingMode;
        this.network = network;
        this.travelTime = travelTime;
        this.timeInterpretation = timeInterpretation;
        this.infrastructure = infrastructure;
        this.chargeTimeStep = chargeTimeStep;
        this.tariffRegistry = tariffRegistry;
        this.chargingStrategyResolver = new ChargingStrategyResolver(tariffRegistry, chargeTimeStep);
        this.simulationEndTime = simulationEndTime;
    }

    @Override
    public ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle,
            ChargingSlot slot, ChargingAgentContext context, PowerInformation information_) {
        DailyInformation information = (DailyInformation) information_;

        // Unplanned recovery charging has no daily target. Use myopic full
        // charging rather than consuming another planned slot's target.
        int lookupIndex = getLookupIndex(slot, context);
        return chargingStrategyResolver.resolve(person, vehicle, slot,
                t -> targetEnergy(t, person, vehicle, slot, context, information, lookupIndex),
                t -> estimateEndTime(t, context));
    }

    private double targetEnergy(double now, Person person, ElectricVehicle vehicle, ChargingSlot slot,
            ChargingAgentContext context, DailyInformation information, int lookupIndex) {
        if (lookupIndex >= 0 && information.forecast != null && information.arrivalSocs.size() == information.targetSocs.size()
                && Math.abs(vehicle.getBattery().getCharge() / vehicle.getBattery().getCapacity()
                        - information.arrivalSocs.get(lookupIndex)) > 1e-6) {
            Plan livePlan = context.getPlan();
            ChargingPlan chargingPlan = ChargingPlans.getSelected(livePlan);
            reconcile(person, chargingPlan, information, lookupIndex, vehicle.getBattery().getCharge(), now,
                    estimateEndTime(now, context), slot);
        }

        double targetSoc = lookupIndex >= 0 ? information.targetSocs.get(lookupIndex)
                : WithinDayEvUtils.getMaximumSoc(vehicle, 1.0);
        return Math.max(0.0, targetSoc * vehicle.getBattery().getCapacity());
    }

    private int getLookupIndex(ChargingSlot slot, ChargingAgentContext context) {
        if (slot instanceof HasChargingPlanActivity h) {
            ChargingPlan chargingPlan = ChargingPlans.getSelected(context.getPlan());

            if (chargingPlan != null) {
                return chargingPlan.getChargingActivities().indexOf(h.getChargingPlanActivity());
            }
        }

        return -1;
    }

    private double estimateEndTime(double now, ChargingAgentContext context) {
        return Math.min(context.estimateDepartureTime(now).orElse(simulationEndTime), simulationEndTime);
    }

    @Override
    public PowerInformation apply(Person person, Plan plan, ChargingPlan chargingPlan) {
        if (chargingPlan.getChargingActivities().isEmpty()) {
            return new DailyInformation();
        }

        PlanningVehicle planningVehicle = planningVehicle(person);
        double vehicleEnergy = planningVehicle.specification().getBatteryCapacity();
        double initialEnergy = planningVehicle.specification().getInitialSoc() * vehicleEnergy;
        PlanEnergyForecast travel = PlanEnergyForecast.calculate(plan, chargingMode, network, travelTime,
                timeInterpretation, planningVehicle.specification().getMatsimVehicle(),
                planningVehicle.vehicle().getDriveEnergyConsumption(), 1.0, Double.POSITIVE_INFINITY);
        List<PlanningOpportunity> opportunities = new ArrayList<>();
        List<Double> consumedEnergy = new ArrayList<>();
        double previousConsumption = 0.0;
        // Innovation may append opportunities out of order; keep their original result indices.
        for (IndexedActivity indexed : chronologicalActivities(chargingPlan)) {
            ChargingPlanActivity activity = indexed.activity();
            int trigger = activity.isEnroute() ? activity.getFollowingActivityIndex() : activity.getStartActivityIndex();
            double start = travel.startTimes().get(trigger);
            double end = activity.isEnroute() ? start + activity.getDuration()
                    : travel.endTimes().get(activity.getEndActivityIndex());
            opportunities.add(opportunity(indexed.referenceIndex(), person, planningVehicle.vehicle(),
                    infrastructure.getChargerSpecifications().get(activity.getChargerId()),
                    tariffRegistry.getTariff(activity.getTariffId()), start, end));
            double cumulative = travel.consumptionBeforeActivity().get(trigger);
            consumedEnergy.add(cumulative - previousConsumption);
            previousConsumption = cumulative;
        }
        consumedEnergy.add(travel.totalConsumption() - previousConsumption);
        Solution solution = optimize(person, planningVehicle, opportunities, consumedEnergy, initialEnergy);

        int references = chargingPlan.getChargingActivities().size();
        List<Double> targetSocs = new ArrayList<>(java.util.Collections.nCopies(references, Double.NaN));
        List<Double> arrivalSocs = new ArrayList<>(java.util.Collections.nCopies(references, Double.NaN));
        Forecast forecast = new Forecast();
        forecast.startTimes = new ArrayList<>(java.util.Collections.nCopies(references, 0.0));
        forecast.endTimes = new ArrayList<>(forecast.startTimes);
        forecast.consumptionBefore = new ArrayList<>(forecast.startTimes);
        forecast.finalConsumption = consumedEnergy.getLast();
        for (int k = 0; k < opportunities.size(); k++) {
            PlanningOpportunity opportunity = opportunities.get(k);
            int referenceIndex = opportunity.referenceIndex();
            targetSocs.set(referenceIndex, solution.endEnergy().get(k) / vehicleEnergy);
            arrivalSocs.set(referenceIndex, ((k == 0 ? initialEnergy : solution.endEnergy().get(k - 1))
                    - consumedEnergy.get(k)) / vehicleEnergy);
            forecast.startTimes.set(referenceIndex, opportunity.start());
            forecast.endTimes.set(referenceIndex, Math.min(opportunity.end(), simulationEndTime));
            forecast.consumptionBefore.set(referenceIndex, consumedEnergy.get(k));
        }
        DailyInformation result = new DailyInformation(targetSocs);
        result.arrivalSocs = arrivalSocs;
        result.forecast = forecast;
        return result;
    }

    /** Replan only the unexecuted suffix using actual energy and customer-side travel forecasts. */
    private void reconcile(Person person, ChargingPlan plan, DailyInformation information, int currentIndex,
            double actualEnergy, double now, double currentEnd, ChargingSlot slot) {
        List<IndexedActivity> ordered = chronologicalActivities(plan);
        int first = 0;
        while (ordered.get(first).referenceIndex() != currentIndex) {
            first++;
        }
        ordered = ordered.subList(first, ordered.size());
        PlanningVehicle planningVehicle = planningVehicle(person);
        List<PlanningOpportunity> opportunities = new ArrayList<>();
        List<Double> consumption = new ArrayList<>();
        for (int k = 0; k < ordered.size(); k++) {
            var indexed = ordered.get(k);
            var activity = indexed.activity();
            int index = indexed.referenceIndex();
            double start = k == 0 ? now : Math.max(now, information.forecast.startTimes.get(index));
            double end = k == 0 ? currentEnd : information.forecast.endTimes.get(index);
            consumption.add(k == 0 ? 0.0 : information.forecast.consumptionBefore.get(index));
            ChargerSpecification charger = k == 0 ? slot.getCharger().getSpecification()
                    : infrastructure.getChargerSpecifications().get(activity.getChargerId());
            ChargingTariff tariff = tariffRegistry.getTariff(k == 0 ? ((HasChargingTariff) slot).getTariffId()
                    : activity.getTariffId());
            opportunities.add(opportunity(index, person, planningVehicle.vehicle(), charger, tariff, start, end));
        }
        consumption.add(information.forecast.finalConsumption);
        double capacity = planningVehicle.specification().getBatteryCapacity();
        var solution = optimize(person, planningVehicle, opportunities, consumption, actualEnergy);
        for (int k = 0; k < ordered.size(); k++) {
            int index = ordered.get(k).referenceIndex();
            information.targetSocs.set(index, solution.endEnergy().get(k) / capacity);
            information.arrivalSocs.set(index, ((k == 0 ? actualEnergy : solution.endEnergy().get(k - 1))
                    - consumption.get(k)) / capacity);
        }
    }

    private Solution solve(int numberOfActivities,
            int numberOfTimesteps,

            List<Double> price, // price for each time step
            List<Double> gain, // energy that is added for each time step

            List<Double> consumption,

            double initialEnergy,
            double minimumEnergy,
            double maximumEnergy,
            double minimumEndEnergy,

            List<List<Integer>> membership,

            double vehicleEnergy, List<Double> maximumFractions) {
        // all constraints
        Optional<Solution> solution = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain,
                consumption, initialEnergy, minimumEnergy, maximumEnergy, minimumEndEnergy, membership, maximumFractions);

        if (!solution.isPresent()) {
            // remove end of day constraint
            solution = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain,
                    consumption, initialEnergy, minimumEnergy, maximumEnergy, Double.NEGATIVE_INFINITY, membership, maximumFractions);
        }

        if (!solution.isPresent() && (minimumEnergy > 0.0 || maximumEnergy < vehicleEnergy)) {
            // require energy [0, maximum battery]
            solution = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain,
                    consumption, initialEnergy, 0.0, vehicleEnergy, Double.NEGATIVE_INFINITY, membership, maximumFractions);
        }

        if (!solution.isPresent()) {
            // remove energy constraints
            solution = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain,
                    consumption, initialEnergy, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY,
                    Double.NEGATIVE_INFINITY, membership, maximumFractions);
        }

        return solution.get();
    }

    private TimestepData calculateTimestepInformation(List<PlanningOpportunity> opportunities) {
        List<Double> price = new ArrayList<>();
        List<List<Integer>> membership = new ArrayList<>();
        List<Double> maximumFractions = new ArrayList<>();
        int timestepIndex = 0;
        for (PlanningOpportunity opportunity : opportunities) {
            List<Integer> activityMembership = new ArrayList<>();
            double actualStartTime = Math.ceil(opportunity.start() / chargeTimeStep) * chargeTimeStep;
            double actualEndTime = Math.ceil(Math.min(opportunity.end(), simulationEndTime) / chargeTimeStep) * chargeTimeStep;
            TimeSequence<Double> power = TimeSequence.of(opportunity.power());
            double time = actualStartTime;
            while (time < actualEndTime) {
                activityMembership.add(timestepIndex++);
                price.add(ChargingCostHelper.calculateChargingCost(time, time + chargeTimeStep,
                        power, opportunity.price()));
                double fraction = 0.0;
                if (opportunity.power() != 0.0) {
                    fraction = opportunity.servicePower() == null ? 1.0
                            : Math.min(1.0, opportunity.servicePower().slots(time, time + chargeTimeStep).stream()
                                    .mapToDouble(TimeSequence.Slot::value).min().orElse(0.0) / opportunity.power());
                }
                maximumFractions.add(fraction);
                time += chargeTimeStep;
            }
            membership.add(activityMembership);
        }
        return new TimestepData(price, membership, maximumFractions);
    }

    private record TimestepData(List<Double> price, List<List<Integer>> membership, List<Double> maximumFractions) {
    }

    @Override
    public Class<? extends PowerInformation> getInformationType() {
        return DailyInformation.class;
    }

    static public class DailyInformation extends PowerInformation {
        public List<Double> targetSocs = new ArrayList<>();
        /** Forecast arrivals in the same reference order; empty in legacy plans. */
        public List<Double> arrivalSocs = new ArrayList<>();
        public Forecast forecast;

        public DailyInformation() {
            super(NAME);
        }

        DailyInformation(List<Double> targetSocs) {
            this();
            this.targetSocs = targetSocs;
        }

        @Override
        public PowerInformation copy() {
            DailyInformation copy = new DailyInformation();
            copy.targetSocs = new ArrayList<>(targetSocs);
            copy.arrivalSocs = new ArrayList<>(arrivalSocs);
            copy.forecast = forecast == null ? null : forecast.copy();
            return copy;
        }
    }

    /** Customer-side forecasts; never passed to a managed charging service. */
    public static class Forecast {
        public List<Double> startTimes = new ArrayList<>();
        public List<Double> endTimes = new ArrayList<>();
        public List<Double> consumptionBefore = new ArrayList<>();
        public double finalConsumption;

        Forecast copy() {
            Forecast copy = new Forecast();
            copy.startTimes = new ArrayList<>(startTimes);
            copy.endTimes = new ArrayList<>(endTimes);
            copy.consumptionBefore = new ArrayList<>(consumptionBefore);
            copy.finalConsumption = finalConsumption;
            return copy;
        }
    }

    /**
     * Models are local to one optimization, never cached across people or iterations.
     * Charging power retains the existing initial-SoC approximation: forecasting
     * driving consumption does not discharge this battery between opportunities.
     */
    private record PlanningVehicle(ElectricVehicleSpecification specification, ElectricVehicle vehicle) {}

    private PlanningVehicle planningVehicle(Person person) {
        ElectricVehicleSpecification specification = fleetSpecification.getVehicleSpecifications()
                .get(VehicleUtils.getVehicleId(person, chargingMode));
        return new PlanningVehicle(specification, ElectricFleetUtils.create(specification,
                driveEnergyConsumptionFactory, ev -> (a, b, c) -> 0.0, chargingPowerFactory));
    }

    private record IndexedActivity(int referenceIndex, ChargingPlanActivity activity) {}

    private List<IndexedActivity> chronologicalActivities(ChargingPlan plan) {
        List<ChargingPlanActivity> activities = plan.getChargingActivities();
        List<IndexedActivity> ordered = new ArrayList<>(activities.size());
        for (int i = 0; i < activities.size(); i++) {
            ordered.add(new IndexedActivity(i, activities.get(i)));
        }
        ordered.sort(Comparator.comparingInt(indexed -> indexed.activity().isEnroute()
                ? 2 * indexed.activity().getFollowingActivityIndex() - 1 : 2 * indexed.activity().getStartActivityIndex()));
        return ordered;
    }

    private record PlanningOpportunity(int referenceIndex, double start, double end, double power,
            TimeSequence<Double> price, TimeSequence<Double> servicePower) {}

    private PlanningOpportunity opportunity(int referenceIndex, Person person, ElectricVehicle vehicle,
            ChargerSpecification charger, ChargingTariff tariff, double start, double end) {
        return new PlanningOpportunity(referenceIndex, start, end, vehicle.getChargingPower().calcChargingPower(charger),
                tariff.getChargingPrice_kWh(person.getId(), charger.getId()),
                tariff instanceof ManagedChargingTariff managed
                        ? managed.getMaximumChargingPower_W(person.getId(), charger.getId()) : null);
    }

    private record EnergyBounds(double minimum, double maximum, double terminal) {}

    private EnergyBounds energyBounds(Person person, PlanningVehicle vehicle) {
        double capacity = vehicle.specification().getBatteryCapacity();
        double minimum = StrategicChargingUtils.getMinimumSoc(person, 0.0) * capacity;
        Double maximumSoc = WithinDayEvUtils.getMaximumSoc(vehicle.specification().getMatsimVehicle());
        double maximum = maximumSoc == null ? capacity : maximumSoc * capacity;
        Double preferred = StrategicChargingUtils.getTargetSoc(person);
        Double minimumEnd = StrategicChargingUtils.getMinimumEndSoc(person);
        double target = preferred != null ? preferred * capacity : minimumEnd != null ? minimumEnd * capacity : minimum;
        if (minimumEnd != null) {
            target = Math.max(target, minimumEnd * capacity);
        }
        return new EnergyBounds(minimum, maximum, target);
    }

    private Solution optimize(Person person, PlanningVehicle vehicle, List<PlanningOpportunity> opportunities,
            List<Double> consumption, double initialEnergy) {
        EnergyBounds bounds = energyBounds(person, vehicle);
        TimestepData data = calculateTimestepInformation(opportunities);
        List<Double> gains = opportunities.stream().map(o -> o.power() * chargeTimeStep).toList();
        return solve(opportunities.size(), data.price().size(), data.price(), gains, consumption,
                initialEnergy, bounds.minimum(), bounds.maximum(), bounds.terminal(), data.membership(),
                vehicle.specification().getBatteryCapacity(), data.maximumFractions());
    }
}
