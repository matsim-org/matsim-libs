/* *********************************************************************** *
 * project: org.matsim.*                                                   *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2012 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */
package org.matsim.contrib.accessibility;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.BasicLocation;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Route;
import org.matsim.contrib.accessibility.utils.AggregationObject;
import org.matsim.contrib.accessibility.utils.Distances;
import org.matsim.contrib.accessibility.utils.NetworkUtil;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.NetworkConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.scoring.functions.ScoringParameters;
import org.matsim.core.gbl.Gbl;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.TripRouter;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacilitiesFactory;
import org.matsim.facilities.ActivityFacilitiesFactoryImpl;
import org.matsim.facilities.ActivityFacility;
import org.matsim.facilities.ActivityFacilityImpl;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;

/**
 * @author nagel, dziemke
 */
class TripRouterAccessibilityContributionCalculator implements AccessibilityContributionCalculator {
	private static final Logger LOG = LogManager.getLogger( TripRouterAccessibilityContributionCalculator.class );
	private TripRouter tripRouter ;
	private String mode;
	private ScoringConfigGroup scoringConfigGroup;
	private NetworkConfigGroup networkConfigGroup;
	private Scenario scenario;

    Map<Id<? extends BasicLocation>, ArrayList<ActivityFacility>> aggregatedMeasurePoints;
    Map<Id<? extends BasicLocation>, AggregationObject> aggregatedOpportunities;

	private Network subNetwork;

	private double betaWalkTT;
	private double walkSpeed_m_s;

	private Node fromNode = null;

	private final TravelDisutility travelDisutility;
	private final boolean includeDailyMonetaryConstant;
	// daily monetary constant of the mode (default parameters) if includeDailyMonetaryConstant, otherwise 0
	private final double defaultFixedUtility;
	private final TravelDisutilityFactory travelDisutilityFactory;
	private final TravelTime travelTime;


	public TripRouterAccessibilityContributionCalculator(String mode, TripRouter tripRouter, ScoringConfigGroup scoringConfigGroup, Scenario scenario,
																											 TravelTime travelTime, TravelDisutilityFactory travelDisutilityFactory) {
		LOG.warn("This is currently heavliy oriented on the need of car-based computatations. Revise beofre using for other modes!");
	    this.mode = mode;
		this.tripRouter = tripRouter;
		this.scoringConfigGroup = scoringConfigGroup;
		this.networkConfigGroup = scenario.getConfig().network();
		this.scenario = scenario;

		betaWalkTT = scoringConfigGroup.getDefaultModeParams().get(TransportMode.walk).getMarginalUtilityOfTraveling() - scoringConfigGroup.getDefaultPerforming_utils_hr();

		this.walkSpeed_m_s = scenario.getConfig().routing().getTeleportedModeSpeeds().get(TransportMode.walk);

		this.travelTime = travelTime;
		this.travelDisutilityFactory = travelDisutilityFactory;
		this.travelDisutility = travelDisutilityFactory.createTravelDisutility(travelTime);
		this.includeDailyMonetaryConstant = ConfigUtils.addOrGetModule(scenario.getConfig(), AccessibilityConfigGroup.class).isIncludeDailyMonetaryConstant();
		this.defaultFixedUtility = ModeUtilityParams.fromConfig(scoringConfigGroup, mode, includeDailyMonetaryConstant).fixedUtility();
	}


    @Override
    public void initialize(ActivityFacilities measuringPoints, ActivityFacilities opportunities) {
		LOG.warn("Initializing calculator for mode " + mode + "...");
		subNetwork = AccessibilityUtils.createModeSpecificSubNetwork(scenario.getNetwork(), mode, networkConfigGroup);

		this.aggregatedMeasurePoints = AccessibilityUtils.aggregateMeasurePointsWithSameNearestNode(measuringPoints, subNetwork);
        this.aggregatedOpportunities = AccessibilityUtils.aggregateOpportunitiesWithSameNearestNode(opportunities, subNetwork, scenario.getConfig());
    }


	@Override
	public void notifyNewOriginNode(Id<? extends BasicLocation> fromNodeId, Double departureTime) {
		this.fromNode = subNetwork.getNodes().get(fromNodeId);
	}


	@Override
	public double computeContributionOfOpportunity(ActivityFacility origin,
			Map<Id<? extends BasicLocation>, AggregationObject> aggregatedOpportunities, Double departureTime) {
		double expSum = 0.;

		// person-based accessibility: the person's scoring parameters, otherwise (null) the default parameters of the config
		ScoringParameters personParams = ModeUtilityParams.getScoringParameters(origin);
		ModeUtilityParams personModeParams = personParams == null ? null : ModeUtilityParams.fromPerson(personParams, mode, includeDailyMonetaryConstant);
		double betaWalkTT = personParams == null ? this.betaWalkTT : ModeUtilityParams.fromPerson(personParams, TransportMode.walk, false).betaTravelTime_h();
		double fixedUtility = personParams == null ? defaultFixedUtility : 0.;

		for (final AggregationObject destination : aggregatedOpportunities.values()) {

			Link nearestLink = getNearestLinkInCorrectDirection(origin, subNetwork, fromNode);
			((ActivityFacilityImpl) origin).setLinkId(nearestLink.getId()); // Set nearest link to origin so that router really starts fomr here

			// Orthogonal walk to nearest link
			Distances distance = NetworkUtil.getDistances2NodeViaGivenLink(origin.getCoord(), nearestLink, fromNode);
			double walkTravelTimeMeasuringPoint2Road_h 	= distance.getDistancePoint2Intersection() / (this.walkSpeed_m_s * 3600);
			double walkUtilityMeasuringPoint2Road = (walkTravelTimeMeasuringPoint2Road_h * betaWalkTT);

			// Travel on section of first link to first node
			double distanceFraction = distance.getDistanceIntersection2Node() / nearestLink.getLength();
			double congestedCarUtilityRoad2Node = personModeParams == null ?
				-travelDisutility.getLinkTravelDisutility(nearestLink, departureTime, null, null) * distanceFraction :
				distanceFraction * (travelTime.getLinkTravelTime(nearestLink, departureTime, null, null) / 3600. * personModeParams.betaTravelTime_h()
					+ nearestLink.getLength() * personModeParams.betaDistance_m());

			ActivityFacilitiesFactory activityFacilitiesFactory = new ActivityFacilitiesFactoryImpl();
			ActivityFacility destinationFacility = activityFacilitiesFactory.createActivityFacility(null, destination.getNearestBasicLocation().getCoord());

			Gbl.assertNotNull(tripRouter);
			List<? extends PlanElement> plan = tripRouter.calcRoute(mode, origin, destinationFacility, departureTime, null, new AttributesImpl());

			double utility = 0.;
			List<Leg> legs = TripStructureUtils.getLegs(plan);
			// TODO Doing it like this, the pt interaction (e.g. waiting) times will be omitted!
			Gbl.assertIf(!legs.isEmpty());

			for (Leg leg : legs) {
				Route route = leg.getRoute();
				if (personParams != null) {
					// the person's parameters of the leg's mode, as in the leg scoring (incl. the monetary distance rate)
					Link endLink = subNetwork.getLinks().get(route.getEndLinkId());
					ModeUtilityParams legParams = ModeUtilityParams.fromPerson(personParams, leg.getMode(), false);
					utility += (route.getDistance() + endLink.getLength()) * legParams.betaDistance_m();
					utility += (route.getTravelTime().seconds() + endLink.getLength() / endLink.getFreespeed()) / 3600. * legParams.betaTravelTime_h();
					continue;
				}
				Link endLink = subNetwork.getLinks().get(route.getEndLinkId());
				double endLinkLength = endLink.getLength();
				double estimatedEndLinkTT = endLinkLength / endLink.getFreespeed(); // This is an assumption as it is only the freespeed

				// Note: The following computation where the end link length is added is only correct once the end link is removed from the route
				// in the NetworkRoutingModule (route.setDistance(RouteUtils.calcDistance(route, 1.0, 0.0, this.network));)
				double betaLegDist_m = ModeUtilityParams.fromConfig(this.scoringConfigGroup, leg.getMode(), false).betaDistance_m();
				if (betaLegDist_m != 0.) {
					LOG.warn("A computation including a marginal utility of distance will only be correct if the route time/distance" +
							"inconsistency in the NetworkRoutingModule is solved.");
				}
				utility += (leg.getRoute().getDistance() + endLinkLength) * betaLegDist_m;
				utility += (leg.getRoute().getTravelTime().seconds() + estimatedEndLinkTT) * this.scoringConfigGroup.getDefaultModeParams().get(leg.getMode()).getMarginalUtilityOfTraveling() / 3600.;
				utility += -(leg.getRoute().getTravelTime().seconds() + estimatedEndLinkTT) * this.scoringConfigGroup.getDefaultPerforming_utils_hr() / 3600.;
			}

			// Utility based on opportunities that are attached to destination node
			double sumExpVjkWalk = destination.getSum();

			// exp(beta * a) * exp(beta * b) = exp(beta * (a+b))
			double modeSpecificConstant = personModeParams == null ?
				AccessibilityUtils.getModeSpecificConstantForAccessibilities(mode, scoringConfigGroup) + fixedUtility :
				personModeParams.constant() + personModeParams.fixedUtility();
			expSum += Math.exp(this.scoringConfigGroup.getBrainExpBeta() * (utility + modeSpecificConstant + walkUtilityMeasuringPoint2Road + congestedCarUtilityRoad2Node)) * sumExpVjkWalk;

		}
		return expSum;
	}


	@Override
	public TripRouterAccessibilityContributionCalculator duplicate() {
		TripRouterAccessibilityContributionCalculator tripRouterAccessibilityContributionCalculator =
				new TripRouterAccessibilityContributionCalculator(this.mode, this.tripRouter, this.scoringConfigGroup,
						this.scenario, this.travelTime, this.travelDisutilityFactory);
		tripRouterAccessibilityContributionCalculator.subNetwork = this.subNetwork;
		tripRouterAccessibilityContributionCalculator.aggregatedMeasurePoints = this.aggregatedMeasurePoints;
		tripRouterAccessibilityContributionCalculator.aggregatedOpportunities = this.aggregatedOpportunities;
		return tripRouterAccessibilityContributionCalculator;
	}


    @Override
    public Map<Id<? extends BasicLocation>, ArrayList<ActivityFacility>> getAggregatedMeasurePoints() {
        return aggregatedMeasurePoints;
    }


    @Override
    public Map<Id<? extends BasicLocation>, AggregationObject> getAgregatedOpportunities() {
        return aggregatedOpportunities;
    }


	private Link getNearestLinkInCorrectDirection(ActivityFacility origin, Network network, Node nodeInWhichLinkHasToEnd) {
		Link nearestLink = NetworkUtils.getNearestLinkExactly(network, origin.getCoord());
		Link reverseLink = NetworkUtils.getConnectingLink(nearestLink.getToNode(), nearestLink.getFromNode());
		if (nearestLink.getToNode().getId() != nodeInWhichLinkHasToEnd.getId()) {
			LOG.info("Link does not have nearest node " + nodeInWhichLinkHasToEnd.getId() + " of origin as toNode. ToNode is " + nearestLink.getToNode().getId());
			if (reverseLink.getToNode().getId() == nodeInWhichLinkHasToEnd.getId()) {
				LOG.info("Use reverse direction of link " + nearestLink.getId() + ", i.e. use link " + reverseLink.getId());
				nearestLink = reverseLink;
			}
		}
		return nearestLink;
	}
}
