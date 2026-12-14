/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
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

package org.matsim.analysis.pt.stats;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CarDirectDistanceTest {

	private Network network;
	private CarDirectDistance directDistance;

	/**
	 * A car ring 0→1→2→0 of 100 m links, and a one-way car link 3→4 next to node 2 that cannot be left again: not
	 * strongly connected.
	 */
	@BeforeEach
	void setUp() {
		network = NetworkUtils.createNetwork();
		Node n0 = node("0", 0, 0);
		Node n1 = node("1", 100, 0);
		Node n2 = node("2", 100, 100);
		Node n3 = node("3", 200, 100);
		Node n4 = node("4", 101, 101);
		link("01", n0, n1, 100);
		link("12", n1, n2, 100);
		link("20", n2, n0, 100);
		link("34", n3, n4, 100);

		directDistance = new CarDirectDistance(network, CarDirectDistance.carNetwork(network), new FreeSpeedTravelTime(),
			new SpeedyALTFactory(), 900);
	}

	@Test
	void distance_isPathPlusDestinationLink() {
		assertThat(directDistance.distance(Id.createLinkId("01"), Id.createLinkId("20"), 0)).isEqualTo(200);
	}

	@Test
	void missingInput_namesWhatIsMissing() {
		Network carNetwork = CarDirectDistance.carNetwork(network);

		assertThat(CarDirectDistance.missingInput(carNetwork, new FreeSpeedTravelTime())).isNull();
		assertThat(CarDirectDistance.missingInput(carNetwork, null)).isEqualTo("travel time");
		assertThat(CarDirectDistance.missingInput(NetworkUtils.createNetwork(), new FreeSpeedTravelTime())).isEqualTo("network");
	}

	@Test
	void forTrips_withoutCarTravelTime_isNaN() {
		var distance = CarDirectDistance.forTrips(network, CarDirectDistance.carNetwork(network), null, new SpeedyALTFactory(), 900);

		assertThat(distance.applyAsDouble(null)).isNaN();
	}

	@Test
	void sameLink_isZero() {
		assertThat(directDistance.distance(Id.createLinkId("01"), Id.createLinkId("01"), 0)).isZero();
	}

	@Test
	void linkOutsideTheConnectedPart_mapsToTheNearestConnectedLink() {
		// 34 ends next to node 2, whose nearest connected link is 12 (or 20); routing from it must not fail
		assertThat(directDistance.distance(Id.createLinkId("34"), Id.createLinkId("01"), 0)).isPositive();
	}

	private Node node(String id, double x, double y) {
		return NetworkUtils.createAndAddNode(network, Id.createNodeId(id), new Coord(x, y));
	}

	private void link(String id, Node from, Node to, double length) {
		Link link = NetworkUtils.createAndAddLink(network, Id.createLinkId(id), from, to, length, 10, 1000, 1);
		link.setAllowedModes(Set.of(TransportMode.car));
	}
}
