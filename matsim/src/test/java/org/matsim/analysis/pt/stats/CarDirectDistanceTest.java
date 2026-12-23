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
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.SingleModeNetworksCache;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class CarDirectDistanceTest {

	private Network network;

	/** A car ring 0→1→2→0 of 100 m links, and a walk-only link 3→4 ending next to node 2. */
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
		link("34", n3, n4, 100).setAllowedModes(Set.of(TransportMode.walk));
	}

	@Test
	void distance_isPathPlusDestinationLink() {
		assertThat(distance("01", "20")).isEqualTo(200);
	}

	@Test
	void sameLink_isZero() {
		assertThat(distance("01", "01")).isZero();
	}

	@Test
	void linkNotOnTheCarNetwork_mapsToTheNearestCarLink() {
		// 34 ends next to node 2, whose nearest car link is 12 (or 20); routing from it must not fail
		assertThat(distance("34", "01")).isPositive();
	}

	@Test
	void missingInput_namesWhatIsMissing() {
		assertThat(directDistance(1).missingInput(new FreeSpeedTravelTime())).isNull();
		assertThat(directDistance(1).missingInput(null)).isEqualTo("travel time");
		network = NetworkUtils.createNetwork();
		assertThat(directDistance(1).missingInput(new FreeSpeedTravelTime())).isEqualTo("network");
	}

	@Test
	void forTrips_withoutCarTravelTime_isEmpty() {
		PtTripRecord trip = trip("01", "20", 0);

		assertThat(directDistance(1).forTrips(List.of(trip), null).apply(trip)).isEmpty();
	}

	@Test
	void forTrips_pairWithoutCarPath_isEmptyAndLeavesTheOthersRouted() {
		Node n5 = node("5", 1000, 1000);
		Node n6 = node("6", 1100, 1000);
		link("56", n5, n6, 100);
		PtTripRecord unroutable = trip("01", "56", 0);
		PtTripRecord routable = trip("01", "20", 0);

		Function<PtTripRecord, OptionalDouble> distances = directDistance(1)
			.forTrips(List.of(unroutable, routable), new FreeSpeedTravelTime());

		assertThat(distances.apply(unroutable)).isEmpty();
		assertThat(distances.apply(routable)).hasValue(200);
	}

	@Test
	void forTrips_skipsStuckTrips() {
		PtTripRecord stuck = new PtTripRecord(Id.createPersonId("stuck"), 0, Double.NaN, Id.createLinkId("01"), null, false,
			List.of(), 0, 0, Double.NaN);
		PtTripRecord completed = trip("01", "20", 0);

		assertThat(directDistance(1).forTrips(List.of(stuck, completed), new FreeSpeedTravelTime()).apply(completed))
			.hasValue(200);
	}

	@Test
	void parallelRouting_equalsSequentialRouting() {
		useGrid(6);
		List<PtTripRecord> trips = allPairsAtSeveralTimes();
		// congestion that grows over the day, so the bins route different paths
		TravelTime travelTime = (link, time, person, vehicle) -> link.getLength() / link.getFreespeed()
			* (1 + (time / 3600) * (link.getId().toString().hashCode() % 3 == 0 ? 1 : 0));

		List<OptionalDouble> sequential = distances(directDistance(1).forTrips(trips, travelTime), trips);
		List<OptionalDouble> parallel = distances(directDistance(4).forTrips(trips, travelTime), trips);

		assertThat(parallel).containsExactlyElementsOf(sequential);
		assertThat(sequential).anyMatch(distance -> distance.orElse(0) > 0);
	}

	private double distance(String from, String to) {
		PtTripRecord trip = trip(from, to, 0);
		return directDistance(1).forTrips(List.of(trip), new FreeSpeedTravelTime()).apply(trip).orElseThrow();
	}

	private CarDirectDistance directDistance(int threads) {
		Network carNetwork = new SingleModeNetworksCache(network, ConfigUtils.createConfig().network())
			.getOrCreateSingleModeNetwork(TransportMode.car);
		return new CarDirectDistance(network, carNetwork, new SpeedyALTFactory(), 900, threads);
	}

	private static List<OptionalDouble> distances(Function<PtTripRecord, OptionalDouble> directDistance, List<PtTripRecord> trips) {
		return trips.stream().map(directDistance).toList();
	}

	/** Every ordered pair of links, departing in four different hours. */
	private List<PtTripRecord> allPairsAtSeveralTimes() {
		List<PtTripRecord> trips = new ArrayList<>();
		for (double departure : new double[]{0, 3600, 7200, 10800}) {
			for (Id<Link> from : network.getLinks().keySet()) {
				for (Id<Link> to : network.getLinks().keySet()) {
					trips.add(trip(from.toString(), to.toString(), departure));
				}
			}
		}
		return trips;
	}

	/** Replaces the network by size × size nodes 100 m apart, linked both ways to their right and upper neighbours. */
	private void useGrid(int size) {
		network = NetworkUtils.createNetwork();
		Node[][] nodes = new Node[size][size];
		for (int x = 0; x < size; x++) {
			for (int y = 0; y < size; y++) {
				nodes[x][y] = node(x + "_" + y, x * 100, y * 100);
			}
		}
		for (int x = 0; x < size; x++) {
			for (int y = 0; y < size; y++) {
				if (x + 1 < size) {
					linkBothWays(nodes[x][y], nodes[x + 1][y]);
				}
				if (y + 1 < size) {
					linkBothWays(nodes[x][y], nodes[x][y + 1]);
				}
			}
		}
	}

	private void linkBothWays(Node a, Node b) {
		link(a.getId() + "-" + b.getId(), a, b, 100);
		link(b.getId() + "-" + a.getId(), b, a, 100);
	}

	private static PtTripRecord trip(String from, String to, double departure) {
		return new PtTripRecord(Id.createPersonId("p"), departure, departure + 900, Id.createLinkId(from), Id.createLinkId(to),
			true, List.of(), 1, 0, Double.NaN);
	}

	private Node node(String id, double x, double y) {
		return NetworkUtils.createAndAddNode(network, Id.createNodeId(id), new Coord(x, y));
	}

	private Link link(String id, Node from, Node to, double length) {
		Link link = NetworkUtils.createAndAddLink(network, Id.createLinkId(id), from, to, length, 10, 1000, 1);
		link.setAllowedModes(Set.of(TransportMode.car));
		return link;
	}
}
