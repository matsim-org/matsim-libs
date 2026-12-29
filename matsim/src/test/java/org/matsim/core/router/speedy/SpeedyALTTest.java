/* *********************************************************************** *
 * project: org.matsim.*
 * DijkstraTest.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2008 by the members listed in the COPYING,        *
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

package org.matsim.core.router.speedy;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.AbstractLeastCostPathCalculatorTest;
import org.matsim.core.router.AbstractLeastCostPathCalculatorTestWithTurnRestrictions;
import org.matsim.core.router.costcalculators.FreespeedTravelTimeAndDisutility;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

import java.util.List;

/**
 * @author mrieser
 */
public class SpeedyALTTest extends AbstractLeastCostPathCalculatorTestWithTurnRestrictions {

	@Override
	protected LeastCostPathCalculator getLeastCostPathCalculator(final Network network) {
		FreespeedTravelTimeAndDisutility travelTimeCostCalculator = new FreespeedTravelTimeAndDisutility(new ScoringConfigGroup());
		SpeedyGraph g = SpeedyGraphBuilder.build(network);
		SpeedyALTData altData = new SpeedyALTData(g, 4, travelTimeCostCalculator, 4);
		return new SpeedyALT(altData, travelTimeCostCalculator, travelTimeCostCalculator);
	}

	/**
	 * The destination, node 3, has a colored copy (reached by link 2) with higher costs to the landmarks than the original node.
	 */
	@Test
	void testLeastCostPathIsFoundIfDestinationHasColoredCopies() {
		Network network = NetworkUtils.createNetwork();
		Node[] nodes = new Node[5];
		for (int i = 0; i < nodes.length; i++) {
			nodes[i] = NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i, 0));
		}
		int[][] links = {{0, 1, 2}, {1, 2, 2}, {2, 3, 2}, {3, 4, 8}, {4, 0, 6}, {3, 2, 7}, {1, 3, 9}}; // from, to, travel time
		for (int i = 0; i < links.length; i++) {
			NetworkUtils.createAndAddLink(network, Id.createLinkId(i), nodes[links[i][0]], nodes[links[i][1]], links[i][2] * 10, 10, 1000, 1);
		}
		Link fromLink = network.getLinks().get(Id.createLinkId(0));
		Link toLink = network.getLinks().get(Id.createLinkId(3));
		NetworkUtils.addDisallowedNextLinks(network.getLinks().get(Id.createLinkId(2)), TransportMode.car, List.of(Id.createLinkId(5)));

		FreeSpeedTravelTime travelTime = new FreeSpeedTravelTime();
		OnlyTimeDependentTravelDisutility travelDisutility = new OnlyTimeDependentTravelDisutility(travelTime);
		SpeedyALTData altData = new SpeedyALTData(SpeedyGraphBuilder.build(network), 5, travelDisutility, 1);
		LeastCostPathCalculator.Path path = new SpeedyALT(altData, travelTime, travelDisutility).calcLeastCostPath(fromLink, toLink, 0, null, null);

		Assertions.assertEquals(4, path.travelCost, 1e-9);
	}

}
