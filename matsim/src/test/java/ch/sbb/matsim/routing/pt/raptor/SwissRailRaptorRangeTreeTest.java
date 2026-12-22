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
package ch.sbb.matsim.routing.pt.raptor;

import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptorCore.TravelInfo;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Tests {@link SwissRailRaptor#calcTreeRange} against separate trees from {@link SwissRailRaptor#calcTree} (the
 * oracle) for every departure time.
 * <p>
 * Both keep one label per stop, which is a heuristic with generalized costs: an arrival that is more expensive, but
 * earlier, at a transfer stop can be dropped although it would allow a cheaper connection later on. The range tree
 * reuses the labels of later departure times, so it runs into this at other places than the separate trees. Hence
 * exact equality is only expected for a single departure time. For several times, every connection must be valid, and
 * differences must be rare: ties, cheaper connections, connections a separate tree finds for a later departure time,
 * and (rarer) more expensive connections built from labels inherited over several departure times.
 */
public class SwissRailRaptorRangeTreeTest {

	private static final double COST_TOLERANCE = 1e-6;

	@Test
	void singleDepartureTimeGivesExactlyTheTree() {
		for (RaptorStaticConfig.RaptorOptimization optimization : RaptorStaticConfig.RaptorOptimization.values()) {
			Fixture f = new Fixture();
			f.init();
			SwissRailRaptor raptor = createRaptor(f, optimization);
			RaptorParameters parameters = RaptorUtils.createParameters(f.config);
			for (TransitStopFacility stop : f.schedule.getFacilities().values()) {
				for (double time : new double[]{6.5 * 3600, 7 * 3600 + 40 * 60, 7 * 3600 + 50 * 60, 8.5 * 3600}) {
					Comparison c = compare(raptor, List.of(stop), new double[]{time}, parameters);
					Assertions.assertEquals(c.cells, c.identical, optimization + " from " + stop.getId() + " at " + time + ": " + c);
					Assertions.assertEquals(0, c.onlyRange + c.onlyTree, c.toString());
				}
			}
		}
	}

	@Test
	void everySingleStop() {
		for (RaptorStaticConfig.RaptorOptimization optimization : RaptorStaticConfig.RaptorOptimization.values()) {
			Fixture f = new Fixture();
			f.init();
			SwissRailRaptor raptor = createRaptor(f, optimization);
			RaptorParameters parameters = RaptorUtils.createParameters(f.config);
			Comparison total = new Comparison();
			for (TransitStopFacility stop : f.schedule.getFacilities().values()) {
				total.add(compare(raptor, List.of(stop), grid(6.5 * 3600, 9 * 3600, 120), parameters));
			}
			assertPlausible(total, optimization.toString());
		}
	}

	@Test
	void multipleStops() {
		Fixture f = new Fixture();
		f.init();
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		Comparison c = compare(raptor, List.of(stop(f, 2), stop(f, 15)), grid(6.5 * 3600, 9 * 3600, 120), parameters);
		assertPlausible(c, "B and H");
	}

	@Test
	void fewTransfers() {
		for (int maxTransfers : new int[]{0, 1}) {
			Fixture f = new Fixture();
			f.init();
			SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
			RaptorParameters parameters = RaptorUtils.createParameters(f.config);
			parameters.setMaxTransfers(maxTransfers);
			Comparison total = new Comparison();
			for (TransitStopFacility stop : f.schedule.getFacilities().values()) {
				total.add(compare(raptor, List.of(stop), grid(6.5 * 3600, 9 * 3600, 120), parameters));
			}
			assertPlausible(total, "maxTransfers " + maxTransfers);
		}
	}

	@Test
	void noDepartureTimes() {
		Fixture f = new Fixture();
		f.init();
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorRangeTree range = raptor.calcTreeRange(List.of(stop(f, 2)), new double[0], RaptorUtils.createParameters(f.config), null);
		Assertions.assertEquals(0, range.getDepartureTimes().length);
	}

	@Test
	void startStopWithoutRoutesIsIgnored() {
		Fixture f = new Fixture();
		f.init();
		TransitStopFacility unserved = f.schedule.getFactory().createTransitStopFacility(Id.create("unserved", TransitStopFacility.class), stop(f, 2).getCoord(), false);
		f.schedule.addStopFacility(unserved);
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		double[] times = grid(7 * 3600, 8 * 3600, 600);
		RaptorRangeTree withUnserved = raptor.calcTreeRange(List.of(unserved, stop(f, 2)), times, parameters, null);
		RaptorRangeTree without = raptor.calcTreeRange(List.of(stop(f, 2)), times, parameters, null);
		for (int k = 0; k < times.length; k++) {
			Assertions.assertEquals(without.getTree(k).keySet(), withUnserved.getTree(k).keySet());
		}
	}

	@Test
	void invalidInputIsRejected() {
		Fixture f = new Fixture();
		f.init();
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		List<TransitStopFacility> from = List.of(stop(f, 2));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{7 * 3600, 7 * 3600}, parameters, null));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{8 * 3600, 7 * 3600}, parameters, null));
		parameters.setExactDeparturesOnly(true);
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{7 * 3600}, parameters, null));
	}

	@Test
	void timetableUpdatesAreRejected() {
		Fixture f = new Fixture();
		f.init();
		RaptorStaticConfig config = RaptorUtils.createStaticConfig(f.config);
		config.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		config.setUseTimetableUpdates(true);
		SwissRailRaptorData data = SwissRailRaptorData.create(f.scenario.getTransitSchedule(), null, config, f.scenario.getNetwork(), null);
		SwissRailRaptor raptor = new SwissRailRaptor.Builder(data, f.scenario.getConfig()).build();
		Assertions.assertThrows(IllegalStateException.class,
				() -> raptor.calcTreeRange(List.of(stop(f, 2)), new double[]{7 * 3600}, RaptorUtils.createParameters(f.config), null));
	}

	/**
	 * Random schedules (seeded): stops scattered over a few kilometres, lines with random stop sequences, headways and
	 * service periods, and walking transfers between nearby stops.
	 */
	@Test
	void randomSchedules() {
		for (long seed = 1; seed <= 6; seed++) {
			org.matsim.api.core.v01.Scenario scenario = createRandomScenario(new java.util.Random(seed));
			RaptorStaticConfig config = RaptorUtils.createStaticConfig(scenario.getConfig());
			config.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
			config.setBeelineWalkConnectionDistance(400);
			SwissRailRaptorData data = SwissRailRaptorData.create(scenario.getTransitSchedule(), null, config, scenario.getNetwork(), null);
			SwissRailRaptor raptor = new SwissRailRaptor.Builder(data, scenario.getConfig()).build();
			RaptorParameters parameters = RaptorUtils.createParameters(scenario.getConfig());
			java.util.Random random = new java.util.Random(seed * 31);
			// only stops that a route serves: the separate trees cannot start at other stops
			List<TransitStopFacility> stops = scenario.getTransitSchedule().getTransitLines().values().stream()
					.flatMap(line -> line.getRoutes().values().stream()).flatMap(route -> route.getStops().stream())
					.map(org.matsim.pt.transitSchedule.api.TransitRouteStop::getStopFacility).distinct().toList();
			Comparison total = new Comparison();
			for (int i = 0; i < 8; i++) {
				List<TransitStopFacility> from = new ArrayList<>();
				for (int n = 1 + random.nextInt(3); from.size() < n; ) {
					TransitStopFacility stop = stops.get(random.nextInt(stops.size()));
					if (!from.contains(stop)) {
						from.add(stop);
					}
				}
				total.add(compare(raptor, from, grid(6 * 3600, 8 * 3600, 120), parameters));
			}
			assertPlausible(total, "seed " + seed);
		}
	}

	private static org.matsim.api.core.v01.Scenario createRandomScenario(java.util.Random random) {
		org.matsim.core.config.Config config = org.matsim.core.config.ConfigUtils.createConfig();
		config.transit().setUseTransit(true);
		org.matsim.api.core.v01.Scenario scenario = org.matsim.core.scenario.ScenarioUtils.createScenario(config);
		org.matsim.api.core.v01.network.Network network = scenario.getNetwork();
		org.matsim.api.core.v01.network.Node n0 = network.getFactory().createNode(Id.createNodeId(0), new org.matsim.api.core.v01.Coord(0, 0));
		org.matsim.api.core.v01.network.Node n1 = network.getFactory().createNode(Id.createNodeId(1), new org.matsim.api.core.v01.Coord(1, 0));
		network.addNode(n0);
		network.addNode(n1);
		org.matsim.api.core.v01.network.Link link = network.getFactory().createLink(Id.createLinkId(0), n0, n1);
		network.addLink(link);

		org.matsim.pt.transitSchedule.api.TransitSchedule schedule = scenario.getTransitSchedule();
		org.matsim.pt.transitSchedule.api.TransitScheduleFactory sf = schedule.getFactory();
		List<TransitStopFacility> stops = new ArrayList<>();
		for (int i = 0; i < 30; i++) {
			TransitStopFacility stop = sf.createTransitStopFacility(Id.create(i, TransitStopFacility.class),
					new org.matsim.api.core.v01.Coord(random.nextDouble() * 4000, random.nextDouble() * 4000), false);
			// the stops need a link, but distances along the routes are not needed here
			stop.setLinkId(link.getId());
			schedule.addStopFacility(stop);
			stops.add(stop);
		}
		for (int l = 0; l < 10; l++) {
			List<TransitStopFacility> lineStops = new ArrayList<>();
			for (int n = 3 + random.nextInt(6); lineStops.size() < n; ) {
				TransitStopFacility stop = stops.get(random.nextInt(stops.size()));
				if (!lineStops.contains(stop)) {
					lineStops.add(stop);
				}
			}
			List<org.matsim.pt.transitSchedule.api.TransitRouteStop> routeStops = new ArrayList<>();
			double offset = 0;
			for (int i = 0; i < lineStops.size(); i++) {
				if (i > 0) {
					offset += 60 + org.matsim.core.utils.geometry.CoordUtils.calcEuclideanDistance(lineStops.get(i - 1).getCoord(), lineStops.get(i).getCoord()) / (5 + random.nextDouble() * 10);
				}
				routeStops.add(sf.createTransitRouteStop(lineStops.get(i), Math.floor(offset), Math.floor(offset) + 30));
			}
			org.matsim.core.population.routes.NetworkRoute networkRoute = org.matsim.core.population.routes.RouteUtils.createLinkNetworkRouteImpl(link.getId(), List.of(), link.getId());
			org.matsim.pt.transitSchedule.api.TransitRoute route = sf.createTransitRoute(Id.create("r" + l, org.matsim.pt.transitSchedule.api.TransitRoute.class), networkRoute, routeStops,
					random.nextBoolean() ? "bus" : "rail");
			double headway = 300 + 60 * random.nextInt(40);
			double first = 5 * 3600 + random.nextInt(3600);
			double last = first + 3600 + random.nextInt(4 * 3600);
			int d = 0;
			for (double t = first; t <= last; t += headway) {
				route.addDeparture(sf.createDeparture(Id.create("r" + l + "_" + d++, org.matsim.pt.transitSchedule.api.Departure.class), t));
			}
			org.matsim.pt.transitSchedule.api.TransitLine line = sf.createTransitLine(Id.create("l" + l, org.matsim.pt.transitSchedule.api.TransitLine.class));
			line.addRoute(route);
			schedule.addTransitLine(line);
		}
		return scenario;
	}

	static void assertPlausible(Comparison c, String context) {
		Assertions.assertEquals(0, c.invalid, context + ": connections departing before the departure time: " + c);
		// the heuristic differences must stay rare; more expensive connections that no single separate tree finds come
		// from labels inherited over several departure times and must be rarer still
		Assertions.assertTrue(c.cheaper + c.inherited + c.unexplained <= 0.05 * c.cells, context + ": " + c);
		Assertions.assertTrue(c.unexplained <= 0.01 * c.cells, context + ": " + c + " " + c.examples);
		Assertions.assertTrue(c.onlyRange + c.onlyTree <= 0.05 * c.cells, context + ": " + c);
	}

	static final class Comparison {
		long cells;
		long identical;
		long ties;
		/** the range tree found a cheaper connection than the separate tree */
		long cheaper;
		/** more expensive, but the separate tree of a later departure time finds the same connection */
		long inherited;
		/** more expensive, and no separate tree finds it */
		long unexplained;
		/** departs before the departure time or arrives before it departs */
		long invalid;
		long onlyRange;
		long onlyTree;
		final List<String> examples = new ArrayList<>();

		void add(Comparison o) {
			this.cells += o.cells;
			this.identical += o.identical;
			this.ties += o.ties;
			this.cheaper += o.cheaper;
			this.inherited += o.inherited;
			this.unexplained += o.unexplained;
			this.invalid += o.invalid;
			this.onlyRange += o.onlyRange;
			this.onlyTree += o.onlyTree;
			if (this.examples.size() < 5) {
				this.examples.addAll(o.examples.subList(0, Math.min(o.examples.size(), 5 - this.examples.size())));
			}
		}

		@Override
		public String toString() {
			return "cells=" + cells + " identical=" + identical + " ties=" + ties + " cheaper=" + cheaper + " inherited=" + inherited
					+ " unexplained=" + unexplained + " invalid=" + invalid + " onlyRange=" + onlyRange + " onlyTree=" + onlyTree;
		}
	}

	static Comparison compare(SwissRailRaptor raptor, Collection<TransitStopFacility> fromStops, double[] times, RaptorParameters parameters) {
		RaptorRangeTree range = raptor.calcTreeRange(fromStops, times, parameters, null);
		List<Map<Id<TransitStopFacility>, TravelInfo>> trees = new ArrayList<>();
		for (double time : times) {
			trees.add(raptor.calcTree(fromStops, time, parameters, null));
		}
		Comparison c = new Comparison();
		for (int k = 0; k < times.length; k++) {
			Map<Id<TransitStopFacility>, TravelInfo> expected = trees.get(k);
			Map<Id<TransitStopFacility>, TravelInfo> actual = range.getTree(k);
			for (Id<TransitStopFacility> id : actual.keySet()) {
				if (!expected.containsKey(id)) {
					c.onlyRange++;
				}
			}
			for (Map.Entry<Id<TransitStopFacility>, TravelInfo> e : expected.entrySet()) {
				c.cells++;
				TravelInfo exp = e.getValue();
				TravelInfo act = actual.get(e.getKey());
				if (act == null) {
					c.onlyTree++;
					continue;
				}
				if (act.ptDepartureTime < times[k] || act.ptArrivalTime < act.ptDepartureTime) {
					c.invalid++;
				} else if (sameConnection(exp, act)) {
					c.identical++;
				} else if (Math.abs(totalCost(exp) - totalCost(act)) < COST_TOLERANCE) {
					c.ties++;
				} else if (totalCost(act) < totalCost(exp)) {
					c.cheaper++;
				} else if (foundLater(trees, k, e.getKey(), act)) {
					c.inherited++;
				} else {
					c.unexplained++;
					if (c.examples.size() < 5) {
						c.examples.add("from " + fromStops.stream().map(s -> s.getId().toString()).toList() + " at " + times[k] + " to " + e.getKey()
								+ ": tree " + describe(exp) + " range " + describe(act));
					}
				}
			}
		}
		return c;
	}

	private static boolean foundLater(List<Map<Id<TransitStopFacility>, TravelInfo>> trees, int k, Id<TransitStopFacility> stopId, TravelInfo connection) {
		for (int j = k + 1; j < trees.size(); j++) {
			TravelInfo other = trees.get(j).get(stopId);
			if (other != null && other.departureStop.equals(connection.departureStop) && other.ptDepartureTime == connection.ptDepartureTime
					&& other.ptArrivalTime == connection.ptArrivalTime && other.transferCount == connection.transferCount) {
				return true;
			}
		}
		return false;
	}

	static boolean sameConnection(TravelInfo a, TravelInfo b) {
		return a.departureStop.equals(b.departureStop) && a.ptDepartureTime == b.ptDepartureTime && a.ptArrivalTime == b.ptArrivalTime
				&& a.transferCount == b.transferCount && a.isWalkOnly == b.isWalkOnly && a.accessTime == b.accessTime && a.waitingTime == b.waitingTime
				&& Math.abs(a.travelCost - b.travelCost) < COST_TOLERANCE;
	}

	/** the cost the router minimizes for a tree from the departure time: access, waiting at the start, travel and transfers */
	static double totalCost(TravelInfo ti) {
		return ti.accessCost + ti.waitingCost + ti.travelCost + ti.getTransferCost();
	}

	static String describe(TravelInfo ti) {
		return ti.departureStop + "@" + ti.ptDepartureTime + "-" + ti.ptArrivalTime + " tr=" + ti.transferCount + " c=" + totalCost(ti);
	}

	static double[] grid(double from, double to, double step) {
		List<Double> times = new ArrayList<>();
		for (double t = from; t < to; t += step) {
			times.add(t);
		}
		return times.stream().mapToDouble(Double::doubleValue).toArray();
	}

	private static TransitStopFacility stop(Fixture f, int id) {
		return f.schedule.getFacilities().get(Id.create(id, TransitStopFacility.class));
	}

	private static SwissRailRaptor createRaptor(Fixture f, RaptorStaticConfig.RaptorOptimization optimization) {
		RaptorStaticConfig config = RaptorUtils.createStaticConfig(f.config);
		config.setOptimization(optimization);
		SwissRailRaptorData data = SwissRailRaptorData.create(f.scenario.getTransitSchedule(), null, config, f.scenario.getNetwork(), null);
		return new SwissRailRaptor.Builder(data, f.scenario.getConfig()).build();
	}
}
