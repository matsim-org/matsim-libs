package org.matsim.contrib.ev.strategic.scoring;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdMap;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.PersonMoneyEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.events.handler.LinkEnterEventHandler;
import org.matsim.api.core.v01.events.handler.LinkLeaveEventHandler;
import org.matsim.api.core.v01.events.handler.VehicleLeavesTrafficEventHandler;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.ev.charging.ChargingEndEvent;
import org.matsim.contrib.ev.charging.ChargingEndEventHandler;
import org.matsim.contrib.ev.charging.ChargingStartEvent;
import org.matsim.contrib.ev.charging.ChargingStartEventHandler;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.EnergyChargedEventHandler;
import org.matsim.contrib.ev.charging.QueuedAtChargerEvent;
import org.matsim.contrib.ev.charging.QueuedAtChargerEventHandler;
import org.matsim.contrib.ev.charging.QuitQueueAtChargerEvent;
import org.matsim.contrib.ev.charging.QuitQueueAtChargerEventHandler;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.discharging.DrivingEnergyConsumptionEvent;
import org.matsim.contrib.ev.discharging.DrivingEnergyConsumptionEventHandler;
import org.matsim.contrib.ev.discharging.IdlingEnergyConsumptionEvent;
import org.matsim.contrib.ev.discharging.IdlingEnergyConsumptionEventHandler;
import org.matsim.contrib.ev.fleet.ElectricFleetSpecification;
import org.matsim.contrib.ev.fleet.ElectricVehicleSpecification;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.reservation.AdvanceReservationEvent;
import org.matsim.contrib.ev.strategic.reservation.AdvanceReservationEventHandler;
import org.matsim.contrib.ev.strategic.scoring.ChargingPlanScoringParameters.ChargerTypeParams;
import org.matsim.contrib.ev.strategic.tariff.ChargingCostListener;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffEvent;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffEventListener;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.withinday.WithinDayEvEngine;
import org.matsim.contrib.ev.withinday.events.AbortChargingAttemptEvent;
import org.matsim.contrib.ev.withinday.events.AbortChargingAttemptEventHandler;
import org.matsim.contrib.ev.withinday.events.AbortChargingProcessEvent;
import org.matsim.contrib.ev.withinday.events.AbortChargingProcessEventHandler;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.controler.events.IterationStartsEvent;
import org.matsim.core.controler.events.ScoringEvent;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.controler.listener.ScoringListener;
import org.matsim.core.mobsim.qsim.InternalInterface;
import org.matsim.core.mobsim.qsim.interfaces.MobsimEngine;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;

import com.google.common.base.Preconditions;
import com.google.common.util.concurrent.AtomicDouble;

/**
 * This class manages the scoring of charging plans. See the documentation of
 * the package or the respective ChargingPlanScoringParameters for more
 * information on the individaul scoring dimensions.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class ChargingPlanScoring implements IterationStartsListener, ScoringListener, AbortChargingProcessEventHandler,
		AbortChargingAttemptEventHandler, DrivingEnergyConsumptionEventHandler, IdlingEnergyConsumptionEventHandler,
		ChargingEndEventHandler, QueuedAtChargerEventHandler, QuitQueueAtChargerEventHandler, ChargingStartEventHandler,
		LinkEnterEventHandler, LinkLeaveEventHandler, VehicleLeavesTrafficEventHandler, EnergyChargedEventHandler,
		AdvanceReservationEventHandler, ChargingTariffEventListener,
		MobsimEngine {
	static public final String MINIMUM_SOC_PERSON_ATTRIBUTE = "sevc:minimumSoc";
	static public final String MINIMUM_END_SOC_PERSON_ATTRIBUTE = "sevc:minimumEndSoc";
	static public final String TARGET_SOC_PERSON_ATTRIBUTE = "sevc:targetSoc";

	static public final String MONEY_EVENT_PURPOSE = "strategic charging";

	private final EventsManager eventsManager;

	private final Population population;
	private final Network network;

	private final ElectricFleetSpecification fleet;
	private final ChargingInfrastructureSpecification infrastructure;

	private final ChargingPlanScoringParameters parameters;
	private final ChargingTariffRegistry tariffRegistry;

	private final String chargingMode;

	private final ScoringTracker tracker;
	private final TimeInterpretation timeInterpretation;
	private final ChargingCostListener costListener;

	public ChargingPlanScoring(EventsManager eventsManager, Population population, Network network,
			TimeInterpretation timeInterpretation, ElectricFleetSpecification fleet,
			ChargingInfrastructureSpecification infrastructure,
			ChargingTariffRegistry tariffRegistry,
			ChargingPlanScoringParameters parameters, String chargingMode, ScoringTracker tracker, double chargeTimeStep) {
		this(eventsManager, population, network, timeInterpretation, fleet, infrastructure, tariffRegistry,
				parameters, chargingMode, tracker, chargeTimeStep, new ChargingCostListener() {});
	}

	public ChargingPlanScoring(EventsManager eventsManager, Population population, Network network,
			TimeInterpretation timeInterpretation, ElectricFleetSpecification fleet,
			ChargingInfrastructureSpecification infrastructure, ChargingTariffRegistry tariffRegistry,
			ChargingPlanScoringParameters parameters, String chargingMode, ScoringTracker tracker, double chargeTimeStep,
			ChargingCostListener costListener) {
		this.eventsManager = eventsManager;
		this.costListener = costListener;
		this.population = population;
		this.network = network;
		this.timeInterpretation = timeInterpretation;
		this.fleet = fleet;
		this.infrastructure = infrastructure;
		this.tariffRegistry = tariffRegistry;
		this.parameters = parameters;
		this.chargingMode = chargingMode;
		this.tracker = tracker;
		this.chargingPeriod = chargeTimeStep;

		initializePersons();
		initializeChargerTypeConstants();
	}

	// PERSONS for vehicles: vehicle-related scoring is added to the score of the
	// owning person

	private final List<Person> activePersons = new ArrayList<>();
	private final IdMap<Vehicle, Id<Person>> vehiclePersons = new IdMap<>(Vehicle.class);

	private void initializePersons() {
		for (Person person : population.getPersons().values()) {
			if (WithinDayEvEngine.isActive(person) && VehicleUtils.hasVehicleId(person, chargingMode)) {
				Id<Vehicle> vehicleId = VehicleUtils.getVehicleId(person, chargingMode);
				Id<Person> previousId = vehiclePersons.put(vehicleId, person.getId());
				activePersons.add(person);

				if (previousId != null) {
					throw new IllegalStateException(
							"Vehicle " + vehicleId + " is attached to multiple persons (at least " + person.getId()
									+ " and " + previousId + ")");
				}
			}
		}
	}

	private Id<Person> getPerson(Id<Vehicle> vehicleId) {
		return vehiclePersons.get(vehicleId);
	}

	// SCORING handling

	private final IdMap<Person, AtomicDouble> scores = new IdMap<>(Person.class);
	private boolean finalized = false;

	@Override
	public void notifyIterationStarts(IterationStartsEvent event) {
		tracker.start(event.getIteration(), event.isLastIteration());

		// scoring per day starts here

		initializeEnergy();
		initializeCosts();
		initializeWaiting();
		initializeDetours();

		finalized = false;
		scores.clear();

		for (Person person : activePersons) {
			scores.put(person.getId(), new AtomicDouble(0.0));
		}

		eventsManager.addHandler(this);
	}

	public void addScoreForPerson(Id<Person> personId, double score) {
		if (score != 0.0) {
			AtomicDouble item = scores.get(personId);

			if (item != null) {
				item.addAndGet(score);
			}
		}
	}

	public void trackScoreForPerson(double time, Id<Person> personId, String dimension, double score, Double value) {
		if (score != 0.0) {
			tracker.trackScore(time, personId, dimension, score, value);
		}
	}

	public void addScoreForVehicle(Id<Vehicle> vehicleId, double score) {
		Id<Person> personId = getPerson(vehicleId);

		if (personId != null) {
			addScoreForPerson(personId, score);
		}
	}

	public void trackScoreForVehicle(double time, Id<Vehicle> vehicleId, String dimension, double score,
			Double value) {
		Id<Person> personId = getPerson(vehicleId);

		if (personId != null) {
			trackScoreForPerson(time, personId, dimension, score, value);
		}
	}

	void finalizeScoring() {
		// this may be called by standard scoring or directly by notifyScoring,
		// depending
		// on whether charging scoring is fed back to standard scoring

		if (finalized) {
			return;
		}

		finalized = true;

		// scoring per day ends here

		finalizeSoc(simStepTime);
		finalizeDetours(simStepTime);
		finalizeCosts(simStepTime);

		eventsManager.removeHandler(this);
		tracker.finish();

		for (Person person : activePersons) {
			AtomicDouble score = scores.get(person.getId());
			ChargingPlans chargingPlans = ChargingPlans.get(person.getSelectedPlan());

			if (chargingPlans.getChargingPlans().size() > 0) {
				chargingPlans.getSelectedPlan().setScore(score.get());
			}
		}
	}

	@Override
	public void notifyScoring(ScoringEvent event) {
		finalizeScoring();
	}

	double getScore(Id<Person> personId) {
		return scores.getOrDefault(personId, new AtomicDouble(0.0)).get();
	}

	// SOC TRACKING

	private class EnergyEntry {
		double total;
		double current;
	}

	private final IdMap<Vehicle, EnergyEntry> energy = new IdMap<>(Vehicle.class);
	private final IdMap<Person, Double> minimumSoc = new IdMap<>(Person.class);

	private void initializeEnergy() {
		energy.clear();
		minimumSoc.clear();

		for (ElectricVehicleSpecification vehicle : fleet.getVehicleSpecifications().values()) {
			EnergyEntry entry = new EnergyEntry();
			entry.total = vehicle.getBatteryCapacity();
			entry.current = vehicle.getInitialCharge();
			energy.put(vehicle.getId(), entry);
		}

		for (Person person : activePersons) {
			Double minimumSoc = getMinimumSoc(person);

			if (minimumSoc != null) {
				this.minimumSoc.put(person.getId(), minimumSoc);
			}
		}
	}

	private void handleEnergy(double now, Id<Vehicle> vehicleId, double endCharge) {
		EnergyEntry entry = this.energy.get(vehicleId);
		double initialSoc = entry.current / entry.total;

		// entry can not be null because we initialize the energy map with all vehicles,
		// see initializeEnergy()
		entry.current = endCharge;

		double finalSoc = entry.current / entry.total;
		handleChangeSoc(now, vehicleId, initialSoc, finalSoc);
	}

	@Override
	public void handleEvent(IdlingEnergyConsumptionEvent event) {
		handleEnergy(event.getTime(), event.getVehicleId(), event.getEndCharge());
	}

	@Override
	public void handleEvent(DrivingEnergyConsumptionEvent event) {
		handleEnergy(event.getTime(), event.getVehicleId(), event.getEndCharge());
	}

	@Override
	public void handleEvent(EnergyChargedEvent event) {
		trackPowerForEnergyCost(event);
		handleEnergy(event.getTime(), event.getVehicleId(), event.getEndCharge());
	}

	@Override
	public void handleEvent(ChargingEndEvent event) {
		handleEnergy(event.getTime(), event.getVehicleId(), event.getCharge());
		handleFinishCharging(event);
	}

	// SOC: handle soc-related scoring

	private void handleChangeSoc(double now, Id<Vehicle> vehicleId, double initialSoc, double finalSoc) {
		if (parameters.getZeroSoc() != 0.0) {
			if (initialSoc > 0.0 && finalSoc <= 0.0) {
				addScoreForVehicle(vehicleId, parameters.getZeroSoc());
				trackScoreForVehicle(now, vehicleId, "zero_soc", parameters.getZeroSoc(), null);
			}
		}

		if (parameters.getBelowMinimumSoc() != 0.0) {
			Id<Person> personId = getPerson(vehicleId);
			if (personId != null && minimumSoc.containsKey(personId)) {
				double personMinimumSoc = minimumSoc.get(personId);

				if (initialSoc >= personMinimumSoc && finalSoc < personMinimumSoc) {
					addScoreForPerson(personId, parameters.getBelowMinimumSoc());
					trackScoreForPerson(now, personId, "minimum_soc", parameters.getBelowMinimumSoc(), finalSoc);
				}
			}
		}
	}

	private void finalizeSoc(double now) {
		if (parameters.getBelowMinimumEndSoc() != 0.0) {
			for (Person person : activePersons) {
				Double minimumEndOfDaySoc = getMinimumEndSoc(person);

				if (minimumEndOfDaySoc != null) {
					Id<Vehicle> vehicleId = VehicleUtils.getVehicleId(person, chargingMode);

					if (energy.containsKey(vehicleId)) {
						EnergyEntry entry = energy.get(vehicleId);

						if (entry.current / entry.total < minimumEndOfDaySoc) {
							addScoreForPerson(person.getId(), parameters.getBelowMinimumEndSoc());
							trackScoreForPerson(now, person.getId(), "minimum_end_soc",
									parameters.getBelowMinimumEndSoc(),
									entry.current / entry.total);
						}
					}
				}
			}
		}

		if (parameters.getTargetSoc() != 0.0) {
			for (Person person : activePersons) {
				Double targetSoc = getTargetSoc(person);

				if (targetSoc != null) {
					Id<Vehicle> vehicleId = VehicleUtils.getVehicleId(person, chargingMode);

					if (energy.containsKey(vehicleId)) {
						EnergyEntry entry = energy.get(vehicleId);

						double delta = Math.abs(entry.current / entry.total - targetSoc);
						if (delta > 0.0) {
							addScoreForPerson(person.getId(), delta * parameters.getTargetSoc());
							trackScoreForPerson(now, person.getId(), "target_soc",
									delta * parameters.getTargetSoc(),
									delta);
						}
					}
				}
			}
		}
	}

	// CHARGING PROCESS: handle failed attempts

	@Override
	public void handleEvent(AbortChargingAttemptEvent event) {
		// handles an unsuccessful charging attempt, but the agent tries another one
		addScoreForPerson(event.getPersonId(), parameters.getFailedChargingAttempt());
		trackScoreForPerson(event.getTime(), event.getPersonId(), "failed_attempt",
				parameters.getFailedChargingAttempt(),
				null);
	}

	@Override
	public void handleEvent(AbortChargingProcessEvent event) {
		// handles an unsuccessful charging process after trying several chargers
		addScoreForPerson(event.getPersonId(), parameters.getFailedChargingProcess());
		trackScoreForPerson(event.getTime(), event.getPersonId(), "failed_process",
				parameters.getFailedChargingProcess(),
				null);
	}

	// RESERVATION scoring

	@Override
	public void handleEvent(AdvanceReservationEvent event) {
		if (!event.getSuccessful()) {
			addScoreForPerson(event.getPersonId(), parameters.getFailedReservation());
		} else {
			handleReservationCost(event);
		}
	}

	// WAITING scoring

	private final IdMap<Vehicle, Double> enterQueueTimes = new IdMap<>(Vehicle.class);

	private void initializeWaiting() {
		enterQueueTimes.clear();
	}

	@Override
	public void handleEvent(QueuedAtChargerEvent event) {
		enterQueueTimes.put(event.getVehicleId(), event.getTime());
	}

	private void handleQuitQueue(Id<Vehicle> vehicleId, double quitTime) {
		Double enterTime = enterQueueTimes.remove(vehicleId);

		if (enterTime != null && parameters.getWaitTime_min() != 0.0) {
			double waitTime_min = (quitTime - enterTime) / 60.0;
			addScoreForVehicle(vehicleId, parameters.getWaitTime_min() * waitTime_min);
			trackScoreForVehicle(quitTime, vehicleId, "wait_time_min", parameters.getWaitTime_min() * waitTime_min,
					waitTime_min);
		}
	}

	@Override
	public void handleEvent(QuitQueueAtChargerEvent event) {
		handleQuitQueue(event.getVehicleId(), event.getTime());
	}

	@Override
	public void handleEvent(ChargingStartEvent event) {
		handleQuitQueue(event.getVehicleId(), event.getTime());
		handleStartCharging(event);
		handleChargerType(event);
	}

	// COST scoring

	private final double chargingPeriod;

	static class PowerTracker {
		private final double chargeTimeStep;
		private TimeSequence.Builder<Double> sequence_W = null;

		private double previousEndTime = Double.NEGATIVE_INFINITY;
		private double previousPower = 0.0;

		PowerTracker(double chargeTimeStep) {
			this.chargeTimeStep = chargeTimeStep;
		}

		void process(double eventTime, double chargedEnergy_J) {
			Preconditions.checkArgument(eventTime % chargeTimeStep == 0);
			double power_W = chargedEnergy_J / chargeTimeStep;

			if (sequence_W == null) {
				sequence_W = TimeSequence.builder(0.0);
				previousEndTime = eventTime;
			}

			if (eventTime - previousEndTime > 1e-3) {
				// not continuous, there has been a zero power gap
				sequence_W.breakpoint(previousEndTime, 0.0);
				previousPower = 0.0;
			}

			if (power_W != previousPower) {
				// current period has a different power level
				sequence_W.breakpoint(eventTime, power_W);
				previousPower = power_W;
			}

			previousEndTime = eventTime + chargeTimeStep;
		}

		TimeSequence<Double> finish() {
			if (sequence_W == null) {
				return TimeSequence.of(0.0);
			}

			return sequence_W.breakpoint(previousEndTime, 0.0).build();
		}
	}

	private record ChargingStartState(double time, double charge, Id<Charger> chargerId, PowerTracker powerTracker) {
	}

	private final IdMap<Vehicle, ChargingStartState> chargingStartStates = new IdMap<>(Vehicle.class);
	private final IdMap<Vehicle, Id<ChargingTariff>> registeredTariffs = new IdMap<>(Vehicle.class);

	private record MoneyRecord(Id<Person> personId, Id<Charger> chargerId, double amount) {
	}

	private final List<MoneyRecord> moneyEvents = Collections.synchronizedList(new LinkedList<>());

	private void initializeCosts() {
		chargingStartStates.clear();
		moneyEvents.clear();
	}

	private void handleStartCharging(ChargingStartEvent event) {
		registeredTariffs.remove(event.getVehicleId());

		chargingStartStates.put(event.getVehicleId(),
				new ChargingStartState(event.getTime(), event.getCharge(), event.getChargerId(), new PowerTracker(chargingPeriod)));
	}

	private void trackPowerForEnergyCost(EnergyChargedEvent event) {
		ChargingStartState state = Objects.requireNonNull(chargingStartStates.get(event.getVehicleId()));
		state.powerTracker.process(event.getTime(), event.getEnergy());
	}

	private void handleFinishCharging(ChargingEndEvent event) {
		handleFinishCharging(event.getVehicleId(), event.getTime(), event.getCharge());
	}

	@Override
	public void handleEvent(ChargingTariffEvent event) {
		registeredTariffs.put(event.getVehicleId(), event.getTariffId());
	}

	private void handleFinishCharging(Id<Vehicle> vehicleId, double endTime, double endCharge) {
		ChargingStartState start = chargingStartStates.remove(vehicleId);

		if (start != null) {
			Id<Person> personId = getPerson(vehicleId);

			if (personId != null) {
				TimeSequence<Double> power_W = start.powerTracker.finish();

				ChargingTariff tariff = tariffRegistry.getTariff(registeredTariffs.get(vehicleId));
				double cost = tariff.calculateChargingCost(personId, start.chargerId, start.time, endTime,
						power_W);
				costListener.recordChargingCost(personId, vehicleId, start.chargerId, tariff, start.time, endTime,
						power_W, cost);

				addScoreForVehicle(vehicleId, cost * parameters.getCost());
				trackScoreForVehicle(endTime, vehicleId, "cost", cost * parameters.getCost(), cost);

				if (cost != 0.0) {
					moneyEvents.add(new MoneyRecord(personId, start.chargerId, cost));
				}
			}
		}
	}

	private void finalizeCosts(double time) {
		for (Id<Vehicle> vehicleId : new ArrayList<>(chargingStartStates.keySet())) {
			handleFinishCharging(vehicleId, time, energy.get(vehicleId).current);
		}
		costListener.finishCosts(time);
	}

	private void handleReservationCost(AdvanceReservationEvent event) {
		ChargingTariff tariff = tariffRegistry.getTariff(event.getTariffId());
		double cost = tariff.calculateReservationCost(event.getPersonId(), event.getChargerId(),
				event.getEndTime() - event.getStartTime());
		costListener.recordReservationCost(event, cost);

		addScoreForVehicle(event.getVehicleId(), cost * parameters.getCost());
		trackScoreForVehicle(event.getTime(), event.getVehicleId(), "reservation_cost", cost * parameters.getCost(),
				cost);

		if (cost != 0.0) {
			moneyEvents.add(new MoneyRecord(event.getPersonId(), event.getChargerId(), cost));
		}
	}

	// CHARGER TYPE SCORING

	private final Map<String, Double> chargerTypeConstants = new HashMap<>();

	private void initializeChargerTypeConstants() {
		for (ChargerTypeParams type : parameters.getChargerTypeParams()) {
			chargerTypeConstants.put(type.getChargerType(), type.getConstant());
		}
	}

	private void handleChargerType(ChargingStartEvent event) {
		String chargerType = infrastructure.getChargerSpecifications().get(event.getChargerId()).getChargerType();
		Double score = chargerTypeConstants.get(chargerType);

		if (score != null) {
			addScoreForVehicle(event.getVehicleId(), score);
			trackScoreForVehicle(event.getTime(), event.getVehicleId(), "charger_type", score, score);
		}
	}

	// DETOUR scoring : works by calculating the travel time according to schedule
	// and comparing the recorded travel time

	private record DetourPair(AtomicDouble travelTime, AtomicDouble travelDistance) {
	}

	private final IdMap<Vehicle, DetourPair> detours = new IdMap<>(Vehicle.class);
	private final IdMap<Vehicle, Double> linkEnterTimes = new IdMap<>(Vehicle.class);

	private void initializeDetours() {
		linkEnterTimes.clear();
		detours.clear();

		for (Person person : activePersons) {
			Id<Vehicle> vehicleId = VehicleUtils.getVehicleId(person, chargingMode);

			AtomicDouble travelTimeOffset = new AtomicDouble(0.0);
			AtomicDouble travelDistanceOffset = new AtomicDouble(0.0);

			for (Leg leg : TripStructureUtils.getLegs(person.getSelectedPlan())) {
				if (leg.getMode().equals(chargingMode)) {
					travelTimeOffset.addAndGet(-this.timeInterpretation.decideOnLegTravelTime(leg).seconds());
					travelDistanceOffset.addAndGet(-leg.getRoute().getDistance());
				}
			}

			detours.put(vehicleId, new DetourPair(travelTimeOffset, travelDistanceOffset));
		}
	}

	@Override
	public void handleEvent(LinkEnterEvent event) {
		if (detours.containsKey(event.getVehicleId())) {
			linkEnterTimes.put(event.getVehicleId(), event.getTime());
		}
	}

	@Override
	public void handleEvent(LinkLeaveEvent event) {
		processLinkMovement(event.getTime(), event.getVehicleId(), event.getLinkId());
	}

	@Override
	public void handleEvent(VehicleLeavesTrafficEvent event) {
		processLinkMovement(event.getTime(), event.getVehicleId(), event.getLinkId());
	}

	private void processLinkMovement(double time, Id<Vehicle> vehicleId, Id<Link> linkId) {
		Double enterTime = linkEnterTimes.remove(vehicleId);

		if (enterTime != null) {
			DetourPair pair = detours.get(vehicleId);
			pair.travelTime.addAndGet(time - enterTime);
			pair.travelDistance.addAndGet(network.getLinks().get(linkId).getLength());
		}
	}

	private void finalizeDetours(double now) {
		for (var entry : detours.entrySet()) {
			double detourTravelTime_min = Math.max(0.0, entry.getValue().travelTime().get()) / 60.0;
			double detourTravelDistance_km = Math.max(0.0, entry.getValue().travelDistance().get()) * 1e-3;

			if (detourTravelTime_min * parameters.getDetourTime_min() != 0.0) {
				addScoreForVehicle(entry.getKey(), detourTravelTime_min * parameters.getDetourTime_min());
				trackScoreForVehicle(now, entry.getKey(), "detour_time_min",
						detourTravelTime_min * parameters.getDetourTime_min(),
						detourTravelTime_min);
			}

			if (detourTravelDistance_km * parameters.getDetourDistance_km() != 0.0) {
				addScoreForVehicle(entry.getKey(), detourTravelDistance_km * parameters.getDetourDistance_km());
				trackScoreForVehicle(now, entry.getKey(), "detour_distance_km",
						detourTravelDistance_km * parameters.getDetourDistance_km(), detourTravelDistance_km);
			}
		}
	}

	private double simStepTime = 0.0;

	@Override
	public void doSimStep(double time) {
		simStepTime = time;

		for (MoneyRecord moneyRecord : moneyEvents) {
			eventsManager.processEvent(
					new PersonMoneyEvent(time, moneyRecord.personId, moneyRecord.amount, MONEY_EVENT_PURPOSE,
							moneyRecord.chargerId.toString(),
							null));
		}

		moneyEvents.clear();
	}

	@Override
	public void setInternalInterface(InternalInterface internalInterface) {
	}

	/**
	 * Sets the minimum SoC under which a person doesn't want to fall.
	 */
	static public void setMinimumSoc(Person person, double minimumSoc) {
		person.getAttributes().putAttribute(MINIMUM_SOC_PERSON_ATTRIBUTE, minimumSoc);
	}

	/**
	 * Returns the minimum SoC under which a person doesn't want to fall.
	 */
	static public Double getMinimumSoc(Person person) {
		return (Double) person.getAttributes().getAttribute(MINIMUM_SOC_PERSON_ATTRIBUTE);
	}

	/**
	 * Sets the minimum SoC under which a person doesn't want to be at the end of
	 * the day.
	 */
	static public void setMinimumEndSoc(Person person, double minimumEndSoc) {
		person.getAttributes().putAttribute(MINIMUM_END_SOC_PERSON_ATTRIBUTE, minimumEndSoc);
	}

	/**
	 * Returns the minimum SoC under which a person doesn't want to be at the end of
	 * the day.
	 */
	static public Double getMinimumEndSoc(Person person) {
		return (Double) person.getAttributes().getAttribute(MINIMUM_END_SOC_PERSON_ATTRIBUTE);
	}

	/**
	 * Sets the target SoC at the end of the day.
	 */
	static public void setTargetSoc(Person person, double targetSoc) {
		person.getAttributes().putAttribute(TARGET_SOC_PERSON_ATTRIBUTE, targetSoc);
	}

	/**
	 * Returns the target SoC at the end of the day.
	 */
	static public Double getTargetSoc(Person person) {
		return (Double) person.getAttributes().getAttribute(TARGET_SOC_PERSON_ATTRIBUTE);
	}
}
