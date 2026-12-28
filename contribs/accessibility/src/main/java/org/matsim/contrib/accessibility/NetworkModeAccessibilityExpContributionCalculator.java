package org.matsim.contrib.accessibility;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.BasicLocation;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.accessibility.utils.*;
import org.matsim.contrib.roadpricing.RoadPricingSchemes;
import org.matsim.contrib.roadpricing.RoadPricingUtils;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.NetworkConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.gbl.Gbl;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scoring.functions.ScoringParameters;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;
import org.matsim.utils.leastcostpathtree.LeastCostPathTree;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * @author thibautd, dziemke
 */
final class NetworkModeAccessibilityExpContributionCalculator implements AccessibilityContributionCalculator {
	private static final Logger LOG = LogManager.getLogger( NetworkModeAccessibilityExpContributionCalculator.class );

	private final String mode;
	private final TravelDisutilityFactory travelDisutilityFactory;
	private final TravelTime travelTime;
	private final Scenario scenario;

	private final TravelDisutility travelDisutility;
	private final ScoringConfigGroup scoringConfigGroup;
	private final NetworkConfigGroup networkConfigGroup;

	private Network subNetwork;

	private double betaWalkTT;
	private double walkSpeed_m_s;

	// person-based accessibility: utilities from each person's scoring parameters instead of the tree's travel disutility
	private final boolean personBased;
	private final boolean includeDailyMonetaryConstant;
	private final ModeUtilityParams defaultModeParams;

	private Node fromNode = null;
	private LeastCostPathTree lcpt;
	// same tree as lcpt (routed with the default travel disutility), but also tracks distance and toll per node; only person-based
	private LeastCostPathTreeExtended lcptExtended;
	//private final DijkstraTree dijkstraTree;
	//private final MultiNodePathCalculator multiNodePathCalculator;
	//private ImaginaryNode aggregatedToNodes;

	private Map<Id<? extends BasicLocation>, ArrayList<ActivityFacility>> aggregatedMeasurePoints;
	private Map<Id<? extends BasicLocation>, AggregationObject> aggregatedOpportunities;



	public NetworkModeAccessibilityExpContributionCalculator(String mode, final TravelTime travelTime, final TravelDisutilityFactory travelDisutilityFactory, Scenario scenario) {
		this.mode = mode;
		this.travelTime = travelTime;
		this.travelDisutilityFactory = travelDisutilityFactory;
		this.scenario = scenario;

		Gbl.assertNotNull(travelDisutilityFactory);
		this.travelDisutility = travelDisutilityFactory.createTravelDisutility(travelTime);

		scoringConfigGroup = scenario.getConfig().scoring();
		networkConfigGroup = scenario.getConfig().network();

		AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(scenario.getConfig(), AccessibilityConfigGroup.class);
		this.personBased = acg.isPersonBased();
		this.includeDailyMonetaryConstant = acg.isIncludeDailyMonetaryConstant();
		this.defaultModeParams = ModeUtilityParams.fromConfig(scoringConfigGroup, mode, includeDailyMonetaryConstant);

		if (personBased) {
			boolean hasToll = !RoadPricingUtils.addOrGetRoadPricingSchemes(scenario).getTollSchemes().isEmpty();
			RoadPricingSchemes schemes = hasToll ? RoadPricingUtils.getRoadPricingSchemes(scenario) : null;
			// The route is the least-cost route of the default travel disutility. Its travel time, distance and toll are then valued
			// with the person's scoring parameters (e.g. an income-dependent marginal utility of money).
			this.lcptExtended = new LeastCostPathTreeExtended(travelTime, travelDisutility, schemes);
			this.lcpt = this.lcptExtended;
		} else {
			this.lcpt = new LeastCostPathTree(travelTime, travelDisutility);
		}
		//this.dijkstraTree = new DijkstraTree(network, travelDisutility, travelTime);
		//FastMultiNodeDijkstraFactory fastMultiNodeDijkstraFactory = new FastMultiNodeDijkstraFactory(true);
		//this.multiNodePathCalculator = (MultiNodePathCalculator) fastMultiNodeDijkstraFactory.createPathCalculator(network, travelDisutility, travelTime);

		betaWalkTT = scoringConfigGroup.getDefaultModeParams().get(TransportMode.walk).getMarginalUtilityOfTraveling() - scoringConfigGroup.getDefaultPerforming_utils_hr();

		this.walkSpeed_m_s = scenario.getConfig().routing().getTeleportedModeSpeeds().get(TransportMode.walk);
	}


	@Override
	public void initialize(ActivityFacilities measuringPoints, ActivityFacilities opportunities) {
		LOG.warn("Initializing calculator for mode " + mode + "...");
		LOG.warn("Full network has " + scenario.getNetwork().getNodes().size() + " nodes.");
        subNetwork = NetworkUtils.createNetwork(networkConfigGroup);
        Set<String> modeSet = new HashSet<>();
        TransportModeNetworkFilter filter = new TransportModeNetworkFilter(scenario.getNetwork());
        if (mode.equals(Modes4Accessibility.freespeed.name())) {
        	modeSet.add(TransportMode.car);
		} else {
        	modeSet.add(mode);
		}
        filter.filter(subNetwork, modeSet);
        if (subNetwork.getNodes().isEmpty()) {
        	throw new RuntimeException("Network has 0 nodes for mode " + mode + ". Something is wrong.");
        }
		LOG.warn("sub-network for mode " + modeSet.toString() + " now has " + subNetwork.getNodes().size() + " nodes.");

        this.aggregatedMeasurePoints = AccessibilityUtils.aggregateMeasurePointsWithSameNearestNode(measuringPoints, subNetwork);
		this.aggregatedOpportunities = AccessibilityUtils.aggregateOpportunitiesWithSameNearestNode(opportunities, subNetwork, scenario.getConfig());
	}


	@Override
	public void notifyNewOriginNode(Id<? extends BasicLocation> fromNodeId, Double departureTime) {
		this.fromNode = subNetwork.getNodes().get(fromNodeId);
		if (lcptExtended != null) {
			this.lcptExtended.calculateExtended(subNetwork, fromNode, departureTime);
		} else {
			this.lcpt.calculate(subNetwork, fromNode, departureTime);
		}
		//this.dijkstraTree.calcLeastCostPathTree(fromNode, departureTime);
		//multiNodePathCalculator.calcLeastCostPath(fromNode, aggregatedToNodes, departureTime, null, null);
	}


	@Override
	public double computeContributionOfOpportunity(ActivityFacility origin,
			Map<Id<? extends BasicLocation>, AggregationObject> aggregatedOpportunities, Double departureTime) {
		ScoringParameters personParams = ModeUtilityParams.getScoringParameters(origin);
		if (personParams != null) {
			return computePersonContribution(origin, personParams, aggregatedOpportunities, departureTime);
		}
		double expSum = 0.;

		Link nearestLink = NetworkUtils.getNearestLinkExactly(subNetwork, origin.getCoord());
		Distances distance = NetworkUtil.getDistances2NodeViaGivenLink(origin.getCoord(), nearestLink, fromNode);
		double walkTravelTimeMeasuringPoint2Road_h = distance.getDistancePoint2Intersection() / (this.walkSpeed_m_s * 3600);
		// Orthogonal walk to nearest link
		double walkUtilityMeasuringPoint2Road = (walkTravelTimeMeasuringPoint2Road_h * betaWalkTT);
		// NEW AV MODE
		//		double waitingTime_h = (Double) origin.getAttributes().getAttribute("waitingTime_s") / 3600.;
		//		double walkUtilityMeasuringPoint2Road = ((walkTravelTimeMeasuringPoint2Road_h + waitingTime_h) * betaWalkTT)
		//					+ (distance.getDistancePoint2Intersection() * betaWalkTD);
		// END NEW AV MODE

		// Travel on section of first link to first node
		double distanceFraction = distance.getDistanceIntersection2Node() / nearestLink.getLength();
		double congestedCarUtilityRoad2Node = -travelDisutility.getLinkTravelDisutility(nearestLink, departureTime, null, null) * distanceFraction;

		// Combine all utility components (using the identity: exp(a+b) = exp(a) * exp(b)); the fixed utility is the daily monetary
		// constant if includeDailyMonetaryConstant, otherwise 0
		double modeSpecificConstant = AccessibilityUtils.getModeSpecificConstantForAccessibilities(mode, scoringConfigGroup)
			+ defaultModeParams.fixedUtility();

		for (final AggregationObject destination : aggregatedOpportunities.values()) {



			// Remaining travel on network
			double congestedCarUtility = -lcpt.getTree().get(((Node) destination.getNearestBasicLocation()).getId()).getCost();
			//double congestedCarUtility = - dijkstraTree.getLeastCostPath(destination.getNearestNode()).travelCost;
			//double congestedCarUtility = - multiNodePathCalculator.constructPath(fromNode, destination.getNearestNode(), departureTime).travelCost;

			// Pre-computed effect of all opportunities reachable from destination network node
			double sumExpVjkWalk = destination.getSum();

				expSum += Math.exp(this.scoringConfigGroup.getBrainExpBeta() * (walkUtilityMeasuringPoint2Road + modeSpecificConstant
					+ congestedCarUtilityRoad2Node + congestedCarUtility)) * sumExpVjkWalk;
		}
		return expSum;
	}


	// Needed if MultiNodePathCalculator is used as router -- experimental
//	public void setToNodes(ImaginaryNode aggregatedToNodes) {
//		log.warn("Setting toNodes.");
//		this.aggregatedToNodes = aggregatedToNodes;
//	}


	/**
	 * Same as {@link #computeContributionOfOpportunity}, but the utility of each route is computed from its travel time, distance and toll
	 * with the person's scoring parameters, as the leg scoring does.
	 */
	private double computePersonContribution(ActivityFacility origin, ScoringParameters personParams,
											 Map<Id<? extends BasicLocation>, AggregationObject> aggregatedOpportunities, double departureTime) {
		Gbl.assertNotNull(lcptExtended);
		ModeUtilityParams modeParams = ModeUtilityParams.fromPerson(personParams, mode, includeDailyMonetaryConstant);
		ModeUtilityParams walkParams = ModeUtilityParams.fromPerson(personParams, TransportMode.walk, false);
		double marginalUtilityOfMoney = personParams.marginalUtilityOfMoney;

		Link nearestLink = NetworkUtils.getNearestLinkExactly(subNetwork, origin.getCoord());
		Distances distance = NetworkUtil.getDistances2NodeViaGivenLink(origin.getCoord(), nearestLink, fromNode);

		// Orthogonal walk to nearest link
		double walkDistance_m = distance.getDistancePoint2Intersection();
		double walkUtilityMeasuringPoint2Road = walkDistance_m / (this.walkSpeed_m_s * 3600) * walkParams.betaTravelTime_h()
			+ walkDistance_m * walkParams.betaDistance_m();

		// Travel on section of first link to first node
		double road2NodeDistance_m = distance.getDistanceIntersection2Node();
		double road2NodeTime_h = travelTime.getLinkTravelTime(nearestLink, departureTime, null, null) / 3600.
			* road2NodeDistance_m / nearestLink.getLength();
		double utilityRoad2Node = road2NodeTime_h * modeParams.betaTravelTime_h() + road2NodeDistance_m * modeParams.betaDistance_m();

		double constant = modeParams.constant() + modeParams.fixedUtility();

		double expSum = 0.;
		for (final AggregationObject destination : aggregatedOpportunities.values()) {
			Id<Node> toNodeId = ((Node) destination.getNearestBasicLocation()).getId();
			double travelTime_h = (lcptExtended.getTree().get(toNodeId).getTime() - departureTime) / 3600.;
			LeastCostPathTreeExtended.NodeDataExtended routeData = lcptExtended.getTreeExtended().get(toNodeId);
			// a toll is a payment, i.e. negative utility
			double utilityNetwork = travelTime_h * modeParams.betaTravelTime_h() + routeData.getDistance() * modeParams.betaDistance_m()
				- routeData.getToll() * marginalUtilityOfMoney;

			expSum += Math.exp(this.scoringConfigGroup.getBrainExpBeta() * (walkUtilityMeasuringPoint2Road + constant
				+ utilityRoad2Node + utilityNetwork)) * destination.getSum();
		}
		return expSum;
	}


	@Override
	public NetworkModeAccessibilityExpContributionCalculator duplicate() {
		LOG.info("Creating another NetworkModeAccessibilityExpContributionCalculator object.");
		NetworkModeAccessibilityExpContributionCalculator networkModeAccessibilityExpContributionCalculator =
				new NetworkModeAccessibilityExpContributionCalculator(this.mode, this.travelTime, this.travelDisutilityFactory, this.scenario);
		networkModeAccessibilityExpContributionCalculator.subNetwork = this.subNetwork;
		networkModeAccessibilityExpContributionCalculator.aggregatedMeasurePoints = this.aggregatedMeasurePoints;
		networkModeAccessibilityExpContributionCalculator.aggregatedOpportunities = this.aggregatedOpportunities;
		return networkModeAccessibilityExpContributionCalculator;
	}


	@Override
    public Map<Id<? extends BasicLocation>, ArrayList<ActivityFacility>> getAggregatedMeasurePoints() {
        return aggregatedMeasurePoints;
    }


	@Override
	public Map<Id<? extends BasicLocation>, AggregationObject> getAgregatedOpportunities() {
		return aggregatedOpportunities;
	}
}
