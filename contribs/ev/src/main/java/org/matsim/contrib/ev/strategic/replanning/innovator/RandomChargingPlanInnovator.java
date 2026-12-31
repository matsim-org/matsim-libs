package org.matsim.contrib.ev.strategic.replanning.innovator;

import java.util.Iterator;
import java.util.List;
import java.util.Random;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.reservation.ChargerReservability;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.access.ChargerAccess;
import org.matsim.contrib.ev.strategic.infrastructure.ChargerProvider;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.power.PowerStrategy;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.ChargerSelector;
import org.matsim.contrib.ev.strategic.reservation.StrategicChargingReservationEngine;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder.ActivityBasedCandidate;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder.LegBasedCandidate;
import org.matsim.core.gbl.MatsimRandom;
import org.matsim.core.utils.timing.TimeInterpretation;

/**
 * This is the current default implementation of the charging plan innovator. It
 * traverses an agent's regular plan and finds all potential slots where the
 * agent may charge along a leg or during a sequence of activities. For each of
 * the viable slots, a charging activity is created with a configurable
 * probability. For
 * the generated slots, the ChargingProvider is then used to find a viable
 * charger. Existing slots from the current charging plan of the agent are kept
 * with
 * a configurable retention probability.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class RandomChargingPlanInnovator implements ChargingPlanInnovator {
	private final ChargerProvider chargerProvider;
	private final ChargingSlotFinder candidateFinder;
	private final TimeInterpretation timeInterpretation;
	private final ChargerSelector.Factory selectorFactory;
	private final ChargerReservability chargerReservability;
	private final ChargingInfrastructureSpecification infrastructure;
	private final ChargerAccess chargerAccess;
	private final ChargingTariffRegistry tariffRegistry;
	private final PowerStrategySelector powerStrategySelector;

	private final Random random;

	private final double minimumActivityChargingDuration;
	private final double maximumActivityChargingDuration;

	private final double minimumEnrouteDriveTime;
	private final double minimumEnrouteChargingDuration;
	private final double maximumEnrouteChargingDuration;

	private final double activityInclusionProbability;
	private final double legInclusionProbability;
	private final double reservationProbability;
	private final double retentionProbability;
	private final double updateChargerProbability;

	public RandomChargingPlanInnovator(ChargerProvider chargerProvider, ChargingSlotFinder candidateFinder,
	                                   TimeInterpretation timeInterpretation, StrategicChargingConfigGroup config, Parameters parameters,
	                                   ChargerSelector.Factory selectorFactory, ChargerReservability chargerReservability,
	                                   ChargingInfrastructureSpecification infrastructure, ChargerAccess chargerAccess,
									   ChargingTariffRegistry tariffRegistry, PowerStrategySelector powerStrategySelector) {
		this.chargerProvider = chargerProvider;
		this.timeInterpretation = timeInterpretation;

		this.minimumActivityChargingDuration = config.getMinimumActivityChargingDuration();
		this.maximumActivityChargingDuration = config.getMaximumActivityChargingDuration();
		this.minimumEnrouteDriveTime = config.getMinimumEnrouteDriveTime();
		this.minimumEnrouteChargingDuration = config.getMinimumEnrouteChargingDuration();
		this.maximumEnrouteChargingDuration = config.getMaximumEnrouteChargingDuration();
		this.activityInclusionProbability = parameters.getActivityInclusionProbability();
		this.legInclusionProbability = parameters.getLegInclusionProbability();
		this.reservationProbability = parameters.getReservationProbability();
		this.retentionProbability = parameters.getRetentionProbability();
		this.updateChargerProbability = parameters.getUpdateChargerProbability();
		this.candidateFinder = candidateFinder;
		this.random = MatsimRandom.getLocalInstance();
		this.selectorFactory = selectorFactory;
		this.chargerReservability = chargerReservability;
		this.infrastructure = infrastructure;
		this.chargerAccess = chargerAccess;
		this.tariffRegistry = tariffRegistry;
		this.powerStrategySelector = powerStrategySelector;
	}

	@Override
	public ChargingPlan createChargingPlan(Person person, Plan plan, ChargingPlans chargingPlans) {
		// set up the helper
		InnovationHelper helper = InnovationHelper.build(plan, timeInterpretation, candidateFinder,
			chargerReservability, tariffRegistry);
		ChargerSelector chargerSelector = selectorFactory.create(person, plan, random, helper);

		// get existing plan if available
		ChargingPlan selectedPlan = chargingPlans.getSelectedPlan();

		// first, obtain activity-based slots
		List<ActivityBasedCandidate> activityBased = helper.findActivityBased();

		// remove slots that are too short
		helper.filterByDuration(activityBased, minimumActivityChargingDuration, maximumActivityChargingDuration);

		// keep existing activities
		if (selectedPlan != null && retentionProbability > 0.0) {
			for (ChargingPlanActivity activity : selectedPlan.getChargingActivities()) {
				Iterator<ActivityBasedCandidate> iterator = activityBased.iterator();

				while (iterator.hasNext()) {
					ActivityBasedCandidate candidate = iterator.next();

					if (helper.isSame(candidate, activity)) {
						if (random.nextDouble() <= retentionProbability) {
							ChargerWithTariff selection = new ChargerWithTariff(
								infrastructure.getChargerSpecifications().get(activity.getChargerId()),
								tariffRegistry.getTariff(activity.getTariffId()));

							if (random.nextDouble() <= updateChargerProbability) {
								boolean withReservation = StrategicChargingReservationEngine
									.getReservationSlack(person) != null
									&& random.nextDouble() < reservationProbability;

								selection = helper.selectCharger(candidate, chargerProvider, chargerSelector,
									withReservation);
							}

							if (selection != null && chargerAccess.hasAccess(person, selection.charger())) {
								helper.push(candidate, selection, activity.isReserved());
								iterator.remove();
							}
						}
					}
				}
			}
		}

		// select activity-based slots
		for (ActivityBasedCandidate candidate : activityBased) {
			if (random.nextDouble() <= activityInclusionProbability) {
				boolean withReservation = StrategicChargingReservationEngine.getReservationSlack(person) != null
					&& random.nextDouble() < reservationProbability;

				// find chargers
				ChargerWithTariff selection = helper.selectCharger(candidate, chargerProvider, chargerSelector,
					withReservation);

				// integrate into plan
				helper.push(candidate, selection, withReservation);
			}
		}

		// second, obtain leg-based slots
		List<LegBasedCandidate> legBased = helper.findLegBased();

		// remove if too short
		helper.filterByDriveTime(legBased, minimumEnrouteDriveTime);

		// keep existing activities
		if (selectedPlan != null && retentionProbability > 0.0) {
			for (ChargingPlanActivity activity : selectedPlan.getChargingActivities()) {
				Iterator<LegBasedCandidate> iterator = legBased.iterator();

				while (iterator.hasNext()) {
					LegBasedCandidate candidate = iterator.next();

					if (helper.isSame(candidate, activity)) {
						if (random.nextDouble() <= retentionProbability) {
							ChargerWithTariff selection = new ChargerWithTariff(
								infrastructure.getChargerSpecifications().get(activity.getChargerId()),
								tariffRegistry.getTariff(activity.getTariffId()));

							if (random.nextDouble() <= updateChargerProbability) {
								boolean withReservation = StrategicChargingReservationEngine
									.getReservationSlack(person) != null
									&& random.nextDouble() < reservationProbability;

								selection = helper.selectCharger(candidate, activity.getDuration(), chargerProvider,
									chargerSelector,
									withReservation);
							}

							if (selection != null && chargerAccess.hasAccess(person, selection.charger())) {
								helper.push(candidate, activity.getDuration(), selection, activity.isReserved());
								iterator.remove();
							}
						}
					}
				}
			}
		}

		// select leg-based slots
		for (LegBasedCandidate candidate : legBased) {
			if (random.nextDouble() <= legInclusionProbability) {
				// define duration
				double duration = minimumEnrouteChargingDuration;
				duration += (maximumEnrouteChargingDuration - minimumEnrouteChargingDuration) * random.nextDouble();

				boolean withReservation = StrategicChargingReservationEngine.getReservationSlack(person) != null
					&& random.nextDouble() < reservationProbability;

				// find charger
				ChargerWithTariff selection = helper.selectCharger(candidate, duration, chargerProvider,
					chargerSelector, withReservation);

				// integrate into plan
				helper.push(candidate, duration, selection, withReservation);
			}
		}

		// select a power strategy
		ChargingPlan chargingPlan = helper.getChargingPlan();

		PowerStrategy powerStrategy = powerStrategySelector.choosePowerStrategy(person, chargingPlan, random);
		chargingPlan.setPowerInformation(powerStrategy.apply(person, plan, chargingPlan));

		return chargingPlan;
	}

	static public class Parameters extends ChargingInnovationParameters {
		static public final String SET_NAME = "innovation:random";

		public Parameters() {
			super(SET_NAME);
		}

		@Parameter
		private double activityInclusionProbability = 0.5;

		@Parameter
		private double legInclusionProbability = 0.5;

		@Parameter
		private double reservationProbability = 0.0;

		@Parameter
		private double retentionProbability = 0.0;

		@Parameter
		private double updateChargerProbability = 0.0;

		public double getActivityInclusionProbability() {
			return activityInclusionProbability;
		}

		public void setActivityInclusionProbability(double val) {
			activityInclusionProbability = val;
		}

		public double getLegInclusionProbability() {
			return legInclusionProbability;
		}

		public void setLegInclusionProbability(double val) {
			legInclusionProbability = val;
		}

		public double getReservationProbability() {
			return reservationProbability;
		}

		public void setReservationProbability(double val) {
			reservationProbability = val;
		}

		public double getRetentionProbability() {
			return retentionProbability;
		}

		public void setRetentionProbability(double val) {
			retentionProbability = val;
		}

		public double getUpdateChargerProbability() {
			return updateChargerProbability;
		}

		public void setUpdateChargerProbability(double val) {
			updateChargerProbability = val;
		}
	}

	static public interface PowerStrategySelector {
		PowerStrategy choosePowerStrategy(Person person, ChargingPlan chargingPlan, Random random);
	}
}
