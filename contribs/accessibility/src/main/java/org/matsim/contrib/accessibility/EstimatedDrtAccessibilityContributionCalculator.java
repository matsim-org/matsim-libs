package org.matsim.contrib.accessibility;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.locationtech.jts.util.Assert;
import org.matsim.api.core.v01.*;
import org.matsim.api.core.v01.network.Link;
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

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import java.io.IOException;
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
	private static final Logger LOG = LogManager.getLogger(EstimatedDrtAccessibilityContributionCalculator.class);

	private final String mode;
	private final Scenario scenario;
	private final ScoringConfigGroup scoringConfigGroup;
	private final QueriedStopPairRecorder queriedStopPairRecorder;
	private final RejectionStats rejectionStats;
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


	EstimatedDrtAccessibilityContributionCalculator(String mode, Scenario scenario, DvrpRoutingModule.AccessEgressFacilityFinder stopFinder,
			TripRouter tripRouter, DrtEstimator drtEstimator, Path queriedStopPairsOutputFile) {
		this(mode, scenario, stopFinder, tripRouter, drtEstimator,
			queriedStopPairsOutputFile == null ? null : new QueriedStopPairRecorder(queriedStopPairsOutputFile, scenario.getConfig().global().getDefaultDelimiter()),
			new RejectionStats());
	}

	private EstimatedDrtAccessibilityContributionCalculator(String mode, Scenario scenario, DvrpRoutingModule.AccessEgressFacilityFinder stopFinder,
			TripRouter tripRouter, DrtEstimator drtEstimator, QueriedStopPairRecorder queriedStopPairRecorder,
			RejectionStats rejectionStats) {

		this.mode = mode;

		this.scenario = scenario;
		this.scoringConfigGroup = scenario.getConfig().scoring();
		this.queriedStopPairRecorder = queriedStopPairRecorder;
		this.rejectionStats = rejectionStats;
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
		this.betaDrtTT_h = scoringConfigGroup.getDefaultModeParams().get(TransportMode.drt).getMarginalUtilityOfTraveling() - scoringConfigGroup.getDefaultPerforming_utils_hr();
		this.betaDrtDist_m = scoringConfigGroup.getDefaultModeParams().get(TransportMode.drt).getMarginalUtilityOfDistance();

		// walk params
		this.betaWalkTT_h = scoringConfigGroup.getDefaultModeParams().get(TransportMode.walk).getMarginalUtilityOfTraveling() - scoringConfigGroup.getDefaultPerforming_utils_hr();
		this.betaWalkDist_m = scoringConfigGroup.getDefaultModeParams().get(TransportMode.walk).getMarginalUtilityOfDistance();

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

		// find the closest stop to measuring point (for door-to-door services: the measuring point's link).
		Facility nearestStopAccess = findClosestStop(origin);


		// UTILITY OF ACCESS WALK LEG
		// use walk router to calculate access walk time. Since it is a walk trip, there should only be a single leg.
		List<? extends PlanElement> planElementsAccess = tripRouter.calcRoute(TransportMode.walk, origin, nearestStopAccess, departureTime, null, null);
		Leg accessLeg = extractLeg(planElementsAccess, TransportMode.walk);
		double accessTime_h = accessLeg.getTravelTime().seconds() / 3600;
		double accessDist_m = accessLeg.getRoute().getDistance();
		double utilityAccess = accessTime_h * betaWalkTT_h + accessDist_m * betaWalkDist_m;

		Attributes routingAttributes = new AttributesImpl();

		// now we iterate through opportunities, to calculate the combined econometric accessibility from a single measuring point to all opportunities
		for (AggregationObject destination : aggregatedOpportunities.values()) {


			// find closest DRT stop to opportunity
			Facility opportunity = (Facility) destination.getNearestBasicLocation();
			Facility nearestStopEgress = findClosestStop(opportunity);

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
			if (!sameStop) {
				rejectionStats.record(nearestStopAccess.getLinkId(), nearestStopEgress.getLinkId(), estimate.rejectionRate() == 1);
			}
			double waitTime_s = estimate.waitingTime();
			double rideTime_s = estimate.rideTime();

			// calculate time-based utility of DRT leg, based on the estimated wait and ride time
			double totalTime_h = (waitTime_s + rideTime_s) / 3600;
			double utilityDrtTime = betaDrtTT_h * totalTime_h;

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
			double drtUtility =
					utilityAccess +
					utilityDrtTime +
					utilityDrtDistance +
					utilityEgress +
					utilityDrtConstant;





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

			// rejected (or otherwise NaN) DRT estimates fall back to direct walk; NaN must never reach expSum
			double travelUtility = sameStop || estimate.rejectionRate() == 1 || Double.isNaN(drtUtility)
				? directWalkUtility : Math.max(directWalkUtility, drtUtility);

			// utility from measuring point to specific opportunity is added into the total utility from that measuring point.
			expSum += Math.exp(this.scoringConfigGroup.getBrainExpBeta() * travelUtility);

		}
		return expSum;
	}



	@Override
	public EstimatedDrtAccessibilityContributionCalculator duplicate() {
		LOG.info("Creating another EstimatedDrtAccessibilityContributionCalculator object.");
		EstimatedDrtAccessibilityContributionCalculator estimatedDrtAccessibilityContributionCalculator =
			new EstimatedDrtAccessibilityContributionCalculator(this.mode, this.scenario, this.stopFinder, this.tripRouter,
				this.drtEstimator, this.queriedStopPairRecorder, this.rejectionStats);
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

	private Facility findClosestStop(Facility facility) {
		try {
			return stopFinder.findClosestStop(facility);
		} catch (UnsupportedOperationException e) {
			throw new IllegalStateException("DRT accessibility for mode " + mode + " needs a stop finder that supports findClosestStop(), "
				+ "e.g. ClosestAccessEgressFacilityFinder (stop-based) or DecideOnLinkAccessEgressFacilityFinder (door-to-door). Got: "
				+ stopFinder.getClass().getName(), e);
		}
	}

	private void recordQueriedStopPair(Facility nearestStopAccess, Facility nearestStopEgress) {
		if (queriedStopPairRecorder != null) {
			queriedStopPairRecorder.record(new StopPair(
				nearestStopAccess instanceof DrtStopFacility stop ? stop.getId().toString() : "",
				nearestStopAccess.getLinkId().toString(),
				nearestStopEgress instanceof DrtStopFacility stop ? stop.getId().toString() : "",
				nearestStopEgress.getLinkId().toString()));
		}
	}

	@Override
	public void finish() {
		rejectionStats.log(mode);
		if (queriedStopPairRecorder != null) {
			queriedStopPairRecorder.write();
		}
	}

	/**
	 * Counts DRT estimates that came back as rejected (rejectionRate == 1), e.g. probe rows where no vehicle was found.
	 * Those trips fall back to direct walk, so a high share means the accessibility is mostly walk-based. Shared across duplicates.
	 */
	private static final class RejectionStats {
		private final LongAdder estimates = new LongAdder();
		private final LongAdder rejectedEstimates = new LongAdder();
		private final Set<String> linkPairs = ConcurrentHashMap.newKeySet();
		private final Set<String> rejectedLinkPairs = ConcurrentHashMap.newKeySet();

		private void record(Id<Link> fromLinkId, Id<Link> toLinkId, boolean rejected) {
			String pair = fromLinkId + "->" + toLinkId;
			estimates.increment();
			linkPairs.add(pair);
			if (rejected) {
				rejectedEstimates.increment();
				rejectedLinkPairs.add(pair);
			}
		}

		private void log(String mode) {
			long total = estimates.sum();
			if (total == 0) {
				return;
			}
			long rejected = rejectedEstimates.sum();
			LOG.info("DRT accessibility for mode {}: {} of {} DRT estimates were rejected ({} %), covering {} of {} unique link pairs; "
					+ "rejected trips are evaluated as direct walk.", mode, rejected, total, String.format("%.1f", 100.0 * rejected / total),
				rejectedLinkPairs.size(), linkPairs.size());
		}
	}

	private static final class QueriedStopPairRecorder {
		private final Path outputFile;
		private final ConcurrentHashMap<StopPair, LongAdder> stopPairs = new ConcurrentHashMap<>();

		private final CSVFormat format;

		private QueriedStopPairRecorder(Path outputFile, String delimiter) {
			this.format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter).build();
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
				try (CSVPrinter writer = new CSVPrinter(Files.newBufferedWriter(outputFile), format)) {
					writer.printRecord("accessStopId", "accessLinkId", "egressStopId", "egressLinkId", "queryCount");
					for (var entry : sortedStopPairs) {
						StopPair pair = entry.getKey();
						writer.printRecord(pair.accessStopId, pair.accessLinkId, pair.egressStopId, pair.egressLinkId, entry.getValue().sum());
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
			int egressStopComparison = egressStopId.compareTo(other.egressStopId);
			if (egressStopComparison != 0) {
				return egressStopComparison;
			}
			int accessLinkComparison = accessLinkId.compareTo(other.accessLinkId);
			return accessLinkComparison != 0 ? accessLinkComparison : egressLinkId.compareTo(other.egressLinkId);
		}

	}
}
