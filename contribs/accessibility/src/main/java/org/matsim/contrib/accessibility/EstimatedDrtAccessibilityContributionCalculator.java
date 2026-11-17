package org.matsim.contrib.accessibility;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.locationtech.jts.util.Assert;
import org.matsim.api.core.v01.*;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.contrib.accessibility.utils.*;
import org.matsim.contrib.drt.estimator.DrtEstimator;
import org.matsim.contrib.drt.routing.DrtRoute;
import org.matsim.contrib.drt.routing.DrtStopFacility;
import org.matsim.contrib.dvrp.router.ClosestAccessEgressFacilityFinder;
import org.matsim.contrib.dvrp.router.DvrpRoutingModule;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.gbl.Gbl;
import org.matsim.core.router.*;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;
import org.matsim.facilities.Facility;
import org.matsim.utils.objectattributes.attributable.Attributes;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.LongAdder;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.matsim.contrib.accessibility.AccessibilityUtils.extractLeg;

/**
 * @author jakobrehmann
 */
final class EstimatedDrtAccessibilityContributionCalculator implements AccessibilityContributionCalculator {
	// Set false to disable the per-origin/destination utility component CSV.
	private static final boolean WRITE_UTILITY_COMPONENTS = true;

	private static final Logger LOG = LogManager.getLogger(EstimatedDrtAccessibilityContributionCalculator.class);

	private final String mode;
	private final Scenario scenario;
	private final ScoringConfigGroup scoringConfigGroup;
	private final QueriedStopPairRecorder queriedStopPairRecorder;
	private final UtilityComponentRecorder utilityComponentRecorder;
	private Network subNetwork;
	private final double betaDrtTT_h;
	private final double betaDrtDist_m;
	private final double betaWalkTT_h;
	private final double betaWalkDist_m;

	private Map<Id<? extends BasicLocation>, ArrayList<ActivityFacility>> aggregatedMeasurePoints;
	private Map<Id<? extends BasicLocation>, AggregationObject> aggregatedOpportunities;

	private final TripRouter tripRouter ;

	private final DvrpRoutingModule.AccessEgressFacilityFinder stopFinder;

	private final DrtEstimator drtEstimator;
	private final Person dummyPerson;
	private double betaDrtWaitTime_h;


	EstimatedDrtAccessibilityContributionCalculator(String mode, Scenario scenario, DvrpRoutingModule.AccessEgressFacilityFinder stopFinder,
			TripRouter tripRouter, DrtEstimator drtEstimator, Path queriedStopPairsOutputFile, Path accessibilityOutputDirectory) {
		this(mode, scenario, stopFinder, tripRouter, drtEstimator,
			queriedStopPairsOutputFile == null ? null : new QueriedStopPairRecorder(queriedStopPairsOutputFile),
			WRITE_UTILITY_COMPONENTS ? new UtilityComponentRecorder(
				accessibilityOutputDirectory.resolve("drt_utility_components.csv")) : null);
	}

	private EstimatedDrtAccessibilityContributionCalculator(String mode, Scenario scenario, DvrpRoutingModule.AccessEgressFacilityFinder stopFinder,
			TripRouter tripRouter, DrtEstimator drtEstimator, QueriedStopPairRecorder queriedStopPairRecorder, UtilityComponentRecorder utilityComponentRecorder) {

		this.mode = mode;

		this.scenario = scenario;
		this.scoringConfigGroup = scenario.getConfig().scoring();
		this.queriedStopPairRecorder = queriedStopPairRecorder;
		this.utilityComponentRecorder = utilityComponentRecorder;
		this.tripRouter = tripRouter;
		this.stopFinder = stopFinder;
		this.drtEstimator = drtEstimator;

		// We need a dummy person, with a dummy vehicle, for the trip routers
		this.dummyPerson = scenario.getPopulation().getFactory().createPerson(Id.createPersonId("dummy"));

		// Add default veh type, if doesn't yet exist
		VehicleType vehicleType = VehicleUtils.createDefaultVehicleType();
		if(!scenario.getVehicles().getVehicleTypes().containsKey(vehicleType.getId()))
			scenario.getVehicles().addVehicleType(vehicleType);

		// add dummy vehicle of default type
		Id<Vehicle> dummyVehicleId = Id.createVehicleId("dummy-veh");
		VehicleUtils.insertVehicleIdsIntoPersonAttributes(dummyPerson, Map.of(TransportMode.car, dummyVehicleId));

		if (!scenario.getVehicles().getVehicles().containsKey(dummyVehicleId)) {
			Vehicle vehicle = VehicleUtils.createVehicle(dummyVehicleId,vehicleType);
			scenario.getVehicles().addVehicle(vehicle);
		}

		// drt params
		this.betaDrtTT_h = scoringConfigGroup.getModes().get(TransportMode.drt).getMarginalUtilityOfTraveling() - scoringConfigGroup.getPerforming_utils_hr();

		this.betaDrtWaitTime_h = scoringConfigGroup.getMarginalUtlOfWaitingPt_utils_hr() - scoringConfigGroup.getPerforming_utils_hr();

//		this.betaDrtDist_m = scoringConfigGroup.getModes().get(TransportMode.drt).getMarginalUtilityOfDistance() + scoringConfigGroup.getModes().get(TransportMode.drt).getMonetaryDistanceRate() * scoringConfigGroup.getMarginalUtilityOfMoney();
		this.betaDrtDist_m = scoringConfigGroup.getModes().get(TransportMode.drt).getMarginalUtilityOfDistance();

		// walk params
		this.betaWalkTT_h = scoringConfigGroup.getModes().get(TransportMode.walk).getMarginalUtilityOfTraveling() - scoringConfigGroup.getPerforming_utils_hr();
		this.betaWalkDist_m = scoringConfigGroup.getModes().get(TransportMode.walk).getMarginalUtilityOfDistance();

	}


	@Override
	public void initialize(ActivityFacilities measuringPoints, ActivityFacilities opportunities) {

		LOG.warn("Initializing calculator for mode " + mode + "...");

		// Prepare measure points
		this.aggregatedMeasurePoints = new ConcurrentHashMap<>();
		Gbl.assertNotNull(measuringPoints);
		Gbl.assertNotNull(measuringPoints.getFacilities());

		// We decided to keep the measuring points on a disaggregate level (not aggregated by nearest DRT Stop) to allow for the calculation of the direct
		// walk from measuring point to opportunity
		for (ActivityFacility measuringPoint : measuringPoints.getFacilities().values()) {
			Id<ActivityFacility> facilityId = measuringPoint.getId();
			if(!aggregatedMeasurePoints.containsKey(facilityId)) {
				aggregatedMeasurePoints.put(facilityId, new ArrayList<>());
			}
			aggregatedMeasurePoints.get(facilityId).add(measuringPoint);
		}



		// We decided to keep opportunities disaggregated for same reason as stated above.
//		this.aggregatedOpportunities = aggregateOpportunitiesWithSameNearestDrtStop(opportunities, scenario.getConfig());
		this.aggregatedOpportunities = keepOpportunitiesDisaggregated(opportunities, scenario.getConfig());


	}


	@Override
	public void notifyNewOriginNode(Id<? extends BasicLocation> fromNodeId, Double departureTime) {
	//		nothing to do here...
	}


	@Override
	public double computeContributionOfOpportunity(ActivityFacility origin,
												   Map<Id<? extends BasicLocation>, AggregationObject> aggregatedOpportunities, Double departureTime) {
		// quite possibly, the person should be part of the computeContributionOfOpportunity signature
		// quite possibly, the routingAttributes should be part of the computeContributionOfOpportunity signature

		// initialize sum of utilities
		double expSum = 0.;
		List<DestinationUtilities> components = utilityComponentRecorder == null ? null : new ArrayList<>();

		// find the closest stop to measuring point.
		Assert.isTrue(stopFinder instanceof ClosestAccessEgressFacilityFinder, "So far, findClosestStop() is only implemented in ClosestAccessEgressFacilityFinder");
		Facility nearestStopAccess = ((ClosestAccessEgressFacilityFinder) stopFinder).findClosestStop(origin);


		// UTILITY OF ACCESS WALK LEG
		// use walk router to calculate access walk time. Since it is a walk trip, there should only be a single leg.
		List<? extends PlanElement> planElementsAccess = tripRouter.calcRoute(TransportMode.walk, origin, nearestStopAccess, departureTime, null, null);
		Leg accessLeg = extractLeg(planElementsAccess, TransportMode.walk);
		double accessTime_h = accessLeg.getTravelTime().seconds() / 3600;
		double accessDist_m = accessLeg.getRoute().getDistance();
		double utilityAccess = accessTime_h * betaWalkTT_h + accessDist_m * betaWalkDist_m;

		Attributes routingAttributes = new AttributesImpl();

		// now we iterate through opportunities, to calculate the combined econometric accessibility from a single measuring point to all opportunities
		for (var destinationEntry : aggregatedOpportunities.entrySet()) {
			AggregationObject destination = destinationEntry.getValue();


			// find closest DRT stop to opportunity
			Facility opportunity = (Facility) destination.getNearestBasicLocation();
			Facility nearestStopEgress = ((ClosestAccessEgressFacilityFinder) stopFinder).findClosestStop(opportunity);

			// DRT Estimator needs a route with stop links. CSV-backed estimates do not require car routing.
			DrtRoute drtRoute = new DrtRoute(nearestStopAccess.getLinkId(), nearestStopEgress.getLinkId());
			recordQueriedStopPair(nearestStopAccess, nearestStopEgress);
			boolean sameStop = nearestStopAccess.getLinkId().equals(nearestStopEgress.getLinkId());
			if (!sameStop && drtEstimator.requiresDirectTripRouting()) {
				List<? extends PlanElement> planElements = tripRouter.calcRoute(TransportMode.car, nearestStopAccess, nearestStopEgress,
					departureTime, dummyPerson, routingAttributes);
				Leg mainLeg = extractLeg(planElements, TransportMode.car);
				drtRoute.setDistance(mainLeg.getRoute().getDistance());
				drtRoute.setDirectRideTime(mainLeg.getRoute().getTravelTime().seconds());
			}

			// Use DRT Estimator to gather estimate ride time including detours, as well as wait time.
			DrtEstimator.Estimate estimate = sameStop
				? new DrtEstimator.Estimate(0, 0, 0, 0)
				: drtEstimator.estimate(drtRoute, OptionalTime.defined(departureTime));
			double waitTime_s = estimate.waitingTime();
			double rideTime_s = estimate.rideTime();
			boolean drtAvailable = Double.isFinite(waitTime_s) && Double.isFinite(rideTime_s)
				&& Double.isFinite(estimate.rideDistance());


			// calculate time-based utility of wait for DRT vehicle, based on the wait time
			double utilityDrtWait = betaDrtWaitTime_h * waitTime_s / 3600;


			// calculate time-based utility of DRT leg, based ride time
			double utilityDrtTime = betaDrtTT_h * rideTime_s / 3600;


			// Calculate distance-based utility from the estimator's ride distance. Probe-backed estimates include detours.
			double utilityDrtDistance = betaDrtDist_m * estimate.rideDistance();


			// UTILITY OF EGRESS
			List<? extends PlanElement> planElementsEgress = tripRouter.calcRoute(TransportMode.walk, nearestStopEgress, opportunity, departureTime, null, null);
			Leg egressLeg = extractLeg(planElementsEgress, TransportMode.walk);
			double egressTime_h = egressLeg.getTravelTime().seconds() / 3600;
			double egressDist_m = egressLeg.getRoute().getDistance();
			double utilityEgress = egressTime_h * betaWalkTT_h + egressDist_m * betaWalkDist_m;

			// ASC
			double utilityDrtConstant = AccessibilityUtils.getModeSpecificConstantForAccessibilities(TransportMode.drt, scoringConfigGroup);

			// TOTAL UTILITY OF DRT TRIP (including access/egress/etc)
			double drtUtility = drtAvailable ?
				utilityAccess +
					utilityDrtWait +
					utilityDrtTime +
					utilityDrtDistance +
					utilityEgress +
					utilityDrtConstant : Double.NEGATIVE_INFINITY;





			// DIRECT WALK UTILITY
			// We need to also calculate direct walk utility to see whether it has a higher utility than DRT.
			List<? extends PlanElement> planElementsDirectWalk = tripRouter.calcRoute(TransportMode.walk, origin, opportunity, departureTime, null, null);
			Leg directWalkLeg = extractLeg(planElementsDirectWalk, TransportMode.walk);
			double directWalkTime_h = directWalkLeg.getTravelTime().seconds() / 3600;
			double directWalkDist_m = directWalkLeg.getRoute().getDistance();
			double directWalkUtility = directWalkTime_h * betaWalkTT_h +
				directWalkDist_m * betaWalkDist_m +
				AccessibilityUtils.getModeSpecificConstantForAccessibilities(TransportMode.walk, scoringConfigGroup);


			// Now we have to decide, whether DRT or direct is used.
			// We choose walk if it's utility if:
			// 		(a) walk utility is higher (less negative) than that of DRT
			// 		(b) the access drt stop is same as the egress drt stop (which means they don't actually take drt)

			double travelUtility;

			boolean selectedWalk = !drtAvailable || sameStop || directWalkUtility > drtUtility;
			if (selectedWalk) {
				travelUtility = directWalkUtility;
			} else {
				travelUtility = drtUtility;
			}

			// utility from measuring point to specific opportunity is added into the total utility from that measuring point.
			expSum += Math.exp(this.scoringConfigGroup.getBrainExpBeta() * travelUtility);
			if (components != null) {
				components.add(new DestinationUtilities(destinationEntry.getKey().toString(), travelUtility,
					drtUtility, directWalkUtility, selectedWalk, drtAvailable,
					new double[] {utilityDrtWait, utilityDrtTime, utilityDrtDistance, utilityAccess,
						utilityEgress, utilityDrtConstant, directWalkTime_h * betaWalkTT_h,
						directWalkDist_m * betaWalkDist_m,
						AccessibilityUtils.getModeSpecificConstantForAccessibilities(TransportMode.walk, scoringConfigGroup)}));
			}

		}
		if (components != null) utilityComponentRecorder.record(origin, departureTime, scoringConfigGroup.getBrainExpBeta(), components);
		return expSum;
	}



	@Override
	public EstimatedDrtAccessibilityContributionCalculator duplicate() {
		LOG.info("Creating another EstimatedDrtAccessibilityContributionCalculator object.");
		EstimatedDrtAccessibilityContributionCalculator estimatedDrtAccessibilityContributionCalculator =
			new EstimatedDrtAccessibilityContributionCalculator(this.mode, this.scenario, this.stopFinder, this.tripRouter,
				this.drtEstimator, this.queriedStopPairRecorder, this.utilityComponentRecorder);
		estimatedDrtAccessibilityContributionCalculator.subNetwork = this.subNetwork;
//		estimatedDrtAccessibilityContributionCalculator.aggregatedMeasurePoints = this.aggregatedMeasurePoints;
		estimatedDrtAccessibilityContributionCalculator.aggregatedOpportunities = this.aggregatedOpportunities;
		return estimatedDrtAccessibilityContributionCalculator;
	}


	@Override
	public Map<Id<? extends BasicLocation>, ArrayList<ActivityFacility>> getAggregatedMeasurePoints() {
		return aggregatedMeasurePoints;
	}


	@Override
	public Map<Id<? extends BasicLocation>, AggregationObject> getAgregatedOpportunities() {
		return aggregatedOpportunities;
	}


	private Map<Id<? extends BasicLocation>, AggregationObject> keepOpportunitiesDisaggregated(final ActivityFacilities opportunities, Config config ) {
		Map<Id<? extends BasicLocation>, AggregationObject> opportunityMap = new ConcurrentHashMap<>();

		for (ActivityFacility opportunity : opportunities.getFacilities().values()) {
			AggregationObject opportunityAsAggObj = new AggregationObject(opportunity.getId(), null, null, opportunity, 0.);
			opportunityMap.put(opportunity.getId(), opportunityAsAggObj);
		}
		return opportunityMap;
	}
	private Map<Id<? extends BasicLocation>, AggregationObject> aggregateOpportunitiesWithSameNearestDrtStop(
		final ActivityFacilities opportunities, Config config ) {

		AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.GROUP_NAME, AccessibilityConfigGroup.class);

		LOG.info("Aggregating " + opportunities.getFacilities().size() + " opportunities with same nearest drt stop...");
		Map<Id<? extends BasicLocation>, AggregationObject> opportunityClusterMap = new ConcurrentHashMap<>();

		for (ActivityFacility opportunity : opportunities.getFacilities().values()) {

			Assert.isTrue(stopFinder instanceof ClosestAccessEgressFacilityFinder, "So far, findClosestStop() is only implemented in ClosestAccessEgressFacilityFinder");
			DrtStopFacility nearestStop = (DrtStopFacility) ((ClosestAccessEgressFacilityFinder) stopFinder).findClosestStop(opportunity);

			List<? extends PlanElement> planElements = tripRouter.calcRoute(TransportMode.walk, nearestStop, opportunity, 10 * 3600., null, null);// departure time shouldn't matter for walk
			Leg leg = extractLeg(planElements, TransportMode.walk);
			double egressTime_s = leg.getTravelTime().seconds();

			double VjkWalkTravelTime = egressTime_s / 3600 * betaWalkTT_h; // a.k.a utility_egress

			double expVjk = Math.exp(config.scoring().getBrainExpBeta() * VjkWalkTravelTime);


			// add Vjk to sum
			AggregationObject jco = opportunityClusterMap.get(nearestStop.getId());
			if (jco == null) {
				jco = new AggregationObject(opportunity.getId(), null, null, nearestStop, 0.);
				opportunityClusterMap.put(nearestStop.getId(), jco);
			}
			if (acg.isUseOpportunityWeights()) {
				if (opportunity.getAttributes().getAttribute( Labels.WEIGHT ) == null) {
					throw new RuntimeException("If option \"useOpportunityWeights\" is used, the facilities must have an attribute with key " + Labels.WEIGHT + ".");
				} else {
					double weight = Double.parseDouble(opportunity.getAttributes().getAttribute( Labels.WEIGHT ).toString() );
					jco.addObject(opportunity.getId(), expVjk * Math.pow(weight, acg.getWeightExponent()));
				}
			} else {
				jco.addObject(opportunity.getId(), expVjk);
			}
		}
		LOG.info("Aggregated " + opportunities.getFacilities().size() + " opportunities to " + opportunityClusterMap.size() + " drt stops.");
		return opportunityClusterMap;
	}

	private void recordQueriedStopPair(Facility nearestStopAccess, Facility nearestStopEgress) {
		if (queriedStopPairRecorder != null) {
			if (!(nearestStopAccess instanceof DrtStopFacility accessStop) || !(nearestStopEgress instanceof DrtStopFacility egressStop)) {
				throw new IllegalStateException("DRT accessibility stop finder must return DrtStopFacility instances");
			}
			queriedStopPairRecorder.record(new StopPair(accessStop.getId().toString(), accessStop.getLinkId().toString(),
				egressStop.getId().toString(), egressStop.getLinkId().toString()));
		}
	}

	@Override
	public void finish() {
		if (queriedStopPairRecorder != null) {
			queriedStopPairRecorder.write();
		}
	}

	/** Raw components for both alternatives; never zeroed because an alternative was rejected. */
	private record DestinationUtilities(String destinationId, double selectedUtility, double drtUtility,
			double directWalkUtility, boolean directWalkChosen, boolean drtAvailable, double[] components) {}

	private static final class UtilityComponentRecorder {
		private final Path outputFile;
		private boolean initialized;

		private UtilityComponentRecorder(Path outputFile) {
			this.outputFile = outputFile;
		}

		// Shared by duplicates. Buffer one origin's destinations and close after each batch.
		private synchronized void record(ActivityFacility origin, double time, double beta, List<DestinationUtilities> destinations) {
			try {
				if (!initialized) {
					Files.createDirectories(outputFile.toAbsolutePath().getParent());
					try (BufferedWriter writer = Files.newBufferedWriter(outputFile)) {
						writer.write("id,xcoord,ycoord,time,destination_id,brain_exp_beta,destination_probability,selected_travel_utility,drt_utility,direct_walk_utility,wait_utility,ride_time_utility,ride_distance_utility,access_walk_utility,egress_walk_utility,drt_constant_utility,direct_walk_time_utility,direct_walk_distance_utility,walk_constant_utility,direct_walk_chosen,drt_available");
						writer.newLine();
					}
					initialized = true;
					LOG.info("Writing DRT destination utility components to {}", outputFile);
				}
				// Stable destination probabilities allow later reconstruction of the selected logsum.
				boolean valid = Double.isFinite(beta) && beta > 0;
				double max = Double.NEGATIVE_INFINITY;
				for (DestinationUtilities destination : destinations) {
					double exponent = beta * destination.selectedUtility();
					valid &= Double.isFinite(exponent);
					max = Math.max(max, exponent);
				}
				double sum = 0;
				if (valid) for (DestinationUtilities destination : destinations) {
					sum += Math.exp(beta * destination.selectedUtility() - max);
				}
				try (BufferedWriter writer = Files.newBufferedWriter(outputFile, StandardOpenOption.APPEND)) {
					for (DestinationUtilities destination : destinations) {
						double probability = valid ? Math.exp(beta * destination.selectedUtility() - max) / sum : Double.NaN;
						StringJoiner row = new StringJoiner(",");
						for (Object value : new Object[] {origin.getId(), origin.getCoord().getX(), origin.getCoord().getY(),
							time, destination.destinationId(), beta, probability, destination.selectedUtility(),
							destination.drtUtility(), destination.directWalkUtility()}) {
							row.add("\"" + value.toString().replace("\"", "\"\"") + "\"");
						}
						for (double component : destination.components()) row.add(Double.toString(component));
						row.add(Boolean.toString(destination.directWalkChosen()));
						row.add(Boolean.toString(destination.drtAvailable()));
						writer.write(row.toString());
						writer.newLine();
					}
				}
			} catch (IOException e) {
				throw new UncheckedIOException("Could not write DRT utility components", e);
			}
		}
	}

	private static final class QueriedStopPairRecorder {
		private final Path outputFile;
		private final ConcurrentHashMap<StopPair, LongAdder> stopPairs = new ConcurrentHashMap<>();

		private QueriedStopPairRecorder(Path outputFile) {
			this.outputFile = outputFile;
		}

		private void record(StopPair pair) {
			stopPairs.computeIfAbsent(pair, ignored -> new LongAdder()).increment();
		}

		private void write() {
			List<Map.Entry<StopPair, LongAdder>> sortedStopPairs = stopPairs.entrySet().stream()
				.sorted(Map.Entry.comparingByKey())
				.toList();

			try {
				Files.createDirectories(outputFile.toAbsolutePath().getParent());
				try (BufferedWriter writer = Files.newBufferedWriter(outputFile)) {
					writer.write("accessStopId;accessLinkId;egressStopId;egressLinkId;queryCount");
					writer.newLine();
					for (Map.Entry<StopPair, LongAdder> stopPair : sortedStopPairs) {
						writer.write(stopPair.getKey().toCsvRow(stopPair.getValue().sum()));
						writer.newLine();
					}
				}
				LOG.info("Wrote {} unique queried DRT stop pairs to {}", sortedStopPairs.size(), outputFile);
			} catch (IOException e) {
				LOG.error("Could not write queried DRT stop pairs to {}", outputFile, e);
			}
		}
	}

	private record StopPair(String accessStopId, String accessLinkId, String egressStopId, String egressLinkId)
		implements Comparable<StopPair> {

		@Override
		public int compareTo(StopPair other) {
			int accessStopComparison = accessStopId.compareTo(other.accessStopId);
			if (accessStopComparison != 0) {
				return accessStopComparison;
			}
			return egressStopId.compareTo(other.egressStopId);
		}

		private String toCsvRow(long queryCount) {
			return String.join(";",
				accessStopId,
				accessLinkId,
				egressStopId,
				egressLinkId,
				String.valueOf(queryCount)
			);
		}
	}
}
