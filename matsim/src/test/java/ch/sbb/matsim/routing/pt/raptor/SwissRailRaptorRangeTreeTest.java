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
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.DoubleFunction;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.geometry.CoordUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Tests {@link SwissRailRaptor#calcTreeRange} against separate trees from {@link SwissRailRaptor#calcTree} (the
 * oracle) for every departure time.
 * <p>
 * Both keep one label per stop, which is a heuristic with generalized costs: an arrival that is more expensive, but
 * earlier, at a transfer stop can be dropped although it would allow a cheaper connection later on. The range tree
 * reuses the labels of later departure times, so it runs into this at other places than the separate trees. Hence
 * exact equality is only expected for a single departure time. For several times, every connection must be valid,
 * and the differences are bounded: on the Fixture, the range tree is never more expensive (only ties and cheaper
 * connections); on random schedules, more expensive connections are rare.
 */
public class SwissRailRaptorRangeTreeTest {

	private static final double COST_TOLERANCE = 1e-6;

	@Test
	void singleDepartureTimeGivesExactlyTheTree() {
		for (RaptorStaticConfig.RaptorOptimization optimization : RaptorStaticConfig.RaptorOptimization.values()) {
			Fixture f = fixture();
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
	void neverMoreExpensiveOnTheFixture() {
		for (RaptorStaticConfig.RaptorOptimization optimization : RaptorStaticConfig.RaptorOptimization.values()) {
			for (int maxTransfers : new int[]{0, 1, RaptorUtils.createParameters(fixture().config).getMaxTransfers()}) {
				Fixture f = fixture();
				SwissRailRaptor raptor = createRaptor(f, optimization);
				RaptorParameters parameters = RaptorUtils.createParameters(f.config);
				parameters.setMaxTransfers(maxTransfers);
				Comparison total = new Comparison();
				for (TransitStopFacility stop : f.schedule.getFacilities().values()) {
					total.add(compare(raptor, List.of(stop), grid(6.5 * 3600, 9 * 3600, 120), parameters));
				}
				String context = optimization + ", maxTransfers " + maxTransfers;
				assertValid(total, context);
				Assertions.assertEquals(0, total.inherited + total.unexplained, context + ": " + total + " " + total.examples);
				Assertions.assertEquals(0, total.onlyTree, context + ": " + total);
			}
		}
	}

	@Test
	void multipleStops() {
		Fixture f = fixture();
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		Comparison c = compare(raptor, List.of(stop(f, 2), stop(f, 15)), grid(6.5 * 3600, 9 * 3600, 120), parameters);
		assertValid(c, "B and H");
		Assertions.assertEquals(0, c.inherited + c.unexplained + c.onlyTree, c.toString());
	}

	/**
	 * Random schedules (seeded): stops scattered over a few kilometres, lines with random stop sequences, headways and
	 * service periods, and walking transfers between nearby stops.
	 */
	@Test
	void randomSchedules() {
		for (long seed = 1; seed <= 6; seed++) {
			Scenario scenario = createRandomScenario(new Random(seed));
			RaptorStaticConfig config = RaptorUtils.createStaticConfig(scenario.getConfig());
			config.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
			config.setBeelineWalkConnectionDistance(400);
			SwissRailRaptorData data = SwissRailRaptorData.create(scenario.getTransitSchedule(), null, config, scenario.getNetwork(), null);
			SwissRailRaptor raptor = new SwissRailRaptor.Builder(data, scenario.getConfig()).build();
			RaptorParameters parameters = RaptorUtils.createParameters(scenario.getConfig());
			Random random = new Random(seed * 31);
			// only stops that a route serves: the separate trees cannot start at other stops
			List<TransitStopFacility> stops = scenario.getTransitSchedule().getTransitLines().values().stream()
					.flatMap(line -> line.getRoutes().values().stream()).flatMap(route -> route.getStops().stream())
					.map(TransitRouteStop::getStopFacility).distinct().toList();
			Comparison total = new Comparison();
			for (int i = 0; i < 8; i++) {
				total.add(compare(raptor, randomStops(stops, random), grid(6 * 3600, 8 * 3600, 120), parameters));
			}
			String context = "seed " + seed;
			assertValid(total, context);
			// measured: at most 0.52 % more expensive, 0.15 % not found by any separate tree (seed 2)
			Assertions.assertTrue(total.inherited + total.unexplained <= 0.01 * total.cells, context + ": " + total);
			Assertions.assertTrue(total.unexplained <= 0.005 * total.cells, context + ": " + total + " " + total.examples);
			Assertions.assertTrue(total.onlyRange + total.onlyTree <= 0.05 * total.cells, context + ": " + total);
		}
	}

	/** Access stops with access times and costs, and departure times that are not whole seconds. */
	@Test
	void accessStopsAndFractionalTimes() {
		Fixture f = fixture();
		RaptorStaticConfig config = RaptorUtils.createStaticConfig(f.config);
		config.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		SwissRailRaptorData data = SwissRailRaptorData.create(f.scenario.getTransitSchedule(), null, config, f.scenario.getNetwork(), null);
		SwissRailRaptorCore core = new SwissRailRaptorCore(data, new DefaultRaptorInVehicleCostCalculator(), new DefaultRaptorTransferCostCalculator());
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		List<InitialStop> accessStops = List.of(
				new InitialStop(stop(f, 2), 0.25, 150.4, 100, "walk"),
				new InitialStop(stop(f, 15), 0.6, 361.7, 240, "walk"));
		double[] times = grid(6.5 * 3600 + 0.5, 9 * 3600, 120);
		DoubleFunction<Map<Id<TransitStopFacility>, TravelInfo>> tree = t -> core.calcLeastCostTree(data.scheduleTimetable, t, accessStops, parameters, null);

		double[] single = {times[10]};
		Comparison one = compare(tree, core.calcLeastCostTreeRange(data.scheduleTimetable, single, accessStops, parameters, null), "access stops", single);
		Assertions.assertEquals(one.cells, one.identical, one.toString());

		Comparison all = compare(tree, core.calcLeastCostTreeRange(data.scheduleTimetable, times, accessStops, parameters, null), "access stops", times);
		assertValid(all, "access stops");
		Assertions.assertEquals(0, all.inherited + all.unexplained + all.onlyTree, all + " " + all.examples);
	}

	/**
	 * Start stops with very different access costs: a far start stop can be reached more cheaply by a ride from a near
	 * one, found for a later departure time. Its own start label must not replace that cheaper label.
	 */
	@Test
	void startLabelsDoNotReplaceCheaperArrivals() {
		Fixture f = fixture();
		RaptorStaticConfig config = RaptorUtils.createStaticConfig(f.config);
		config.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		SwissRailRaptorData data = SwissRailRaptorData.create(f.scenario.getTransitSchedule(), null, config, f.scenario.getNetwork(), null);
		SwissRailRaptorCore core = new SwissRailRaptorCore(data, new DefaultRaptorInVehicleCostCalculator(), new DefaultRaptorTransferCostCalculator());
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		double walkCostPerSecond = -parameters.getMarginalUtilityOfTravelTime_utl_s("walk");
		double[] times = grid(6.5 * 3600, 9 * 3600, 120);
		Comparison total = new Comparison();
		List<TransitStopFacility> stops = new ArrayList<>(f.schedule.getFacilities().values());
		for (TransitStopFacility near : stops) {
			for (TransitStopFacility far : stops) {
				if (near == far) {
					continue;
				}
				// the far stop is a long walk away, the near one is close
				List<InitialStop> accessStops = List.of(new InitialStop(near, 60 * walkCostPerSecond, 60, 50, "walk"),
						new InitialStop(far, 3600 * walkCostPerSecond, 3600, 3000, "walk"));
				DoubleFunction<Map<Id<TransitStopFacility>, TravelInfo>> tree = t -> core.calcLeastCostTree(data.scheduleTimetable, t, accessStops, parameters, null);
				total.add(compare(tree, core.calcLeastCostTreeRange(data.scheduleTimetable, times, accessStops, parameters, null), near.getId() + "+" + far.getId(), times));
			}
		}
		assertValid(total, "near and far start stops");
		// with the start label replacing cheaper arrivals, about 0.7 % of the cells were more expensive than any separate tree
		Assertions.assertEquals(0, total.unexplained + total.onlyTree, total + " " + total.examples);
		Assertions.assertTrue(total.inherited <= 0.002 * total.cells, total.toString());
	}

	/** The same ride, reached for two departure times, is the same connection; a different one is not. */
	@Test
	void connectionIds() {
		Fixture f = fixture();
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		List<TransitStopFacility> from = List.of(stop(f, 23));
		double[] times = grid(7 * 3600, 8.5 * 3600, 60);
		RaptorRangeTree range = raptor.calcTreeRange(from, times, parameters, null);
		int same = 0;
		int different = 0;
		for (int k = 0; k + 1 < times.length; k++) {
			for (TransitStopFacility stop : f.schedule.getFacilities().values()) {
				TravelInfo a = range.getTravelInfo(stop, k);
				TravelInfo b = range.getTravelInfo(stop, k + 1);
				if (a == null || b == null || a.isWalkOnly || b.isWalkOnly) {
					continue;
				}
				boolean sameRide = a.departureStop.equals(b.departureStop) && a.ptDepartureTime == b.ptDepartureTime && a.ptArrivalTime == b.ptArrivalTime
						&& a.transferCount == b.transferCount;
				if (sameRide) {
					Assertions.assertEquals(range.getConnectionId(stop, k), range.getConnectionId(stop, k + 1), stop.getId() + " at " + times[k]);
					same++;
				} else {
					Assertions.assertNotEquals(range.getConnectionId(stop, k), range.getConnectionId(stop, k + 1), stop.getId() + " at " + times[k]);
					different++;
				}
			}
		}
		Assertions.assertTrue(same > 0 && different > 0, same + " same, " + different + " different");
	}

	/** Routes of arrivals found for a later departure time must be the routes of the separate tree for this time. */
	@Test
	void routesOfInheritedArrivals() {
		Fixture f = fixture();
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		List<TransitStopFacility> from = List.of(stop(f, 23));
		double[] times = grid(7 * 3600, 8.5 * 3600, 60);
		RaptorRangeTree range = raptor.calcTreeRange(from, times, parameters, null);
		int compared = 0;
		for (int k = 0; k < times.length; k++) {
			Map<Id<TransitStopFacility>, TravelInfo> tree = raptor.calcTree(from, times[k], parameters, null);
			for (Map.Entry<Id<TransitStopFacility>, TravelInfo> e : tree.entrySet()) {
				TravelInfo expected = e.getValue();
				TravelInfo actual = range.getTravelInfo(f.schedule.getFacilities().get(e.getKey()), k);
				if (!sameConnection(expected, actual)) {
					continue;
				}
				RaptorRoute expectedRoute = expected.getRaptorRoute();
				RaptorRoute actualRoute = actual.getRaptorRoute();
				String context = e.getKey() + " at " + times[k];
				Assertions.assertEquals(expectedRoute.getTotalCosts(), actualRoute.getTotalCosts(), COST_TOLERANCE, context);
				Assertions.assertEquals(expectedRoute.getDepartureTime(), actualRoute.getDepartureTime(), context);
				Assertions.assertEquals(expectedRoute.getTravelTime(), actualRoute.getTravelTime(), context);
				Iterator<RaptorRoute.RoutePart> expectedParts = expectedRoute.getParts().iterator();
				Iterator<RaptorRoute.RoutePart> actualParts = actualRoute.getParts().iterator();
				while (expectedParts.hasNext()) {
					Assertions.assertTrue(actualParts.hasNext(), context);
					RaptorRoute.RoutePart ep = expectedParts.next();
					RaptorRoute.RoutePart ap = actualParts.next();
					Assertions.assertEquals(ep.mode, ap.mode, context);
					Assertions.assertEquals(ep.depTime, ap.depTime, context);
					Assertions.assertEquals(ep.arrivalTime, ap.arrivalTime, context);
				}
				Assertions.assertFalse(actualParts.hasNext(), context);
				compared++;
			}
		}
		Assertions.assertTrue(compared > 1000, compared + " routes compared");
	}

	@Test
	void startStopWithoutRoutesIsIgnored() {
		Fixture f = fixture();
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
	void noDepartureTimes() {
		Fixture f = fixture();
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorRangeTree range = raptor.calcTreeRange(List.of(stop(f, 2)), new double[0], RaptorUtils.createParameters(f.config), null);
		Assertions.assertEquals(0, range.getDepartureTimes().length);
		Assertions.assertEquals(-1, range.getConnectionId(stop(f, 2), 0));
	}

	@Test
	void invalidInputIsRejected() {
		Fixture f = fixture();
		SwissRailRaptor raptor = createRaptor(f, RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		RaptorParameters parameters = RaptorUtils.createParameters(f.config);
		List<TransitStopFacility> from = List.of(stop(f, 2));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{7 * 3600, 7 * 3600}, parameters, null));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{8 * 3600, 7 * 3600}, parameters, null));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{7 * 3600, Double.NaN}, parameters, null));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{Double.NaN}, parameters, null));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{Double.NaN, 7 * 3600}, parameters, null));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{7 * 3600, Double.POSITIVE_INFINITY}, parameters, null));
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{Double.NEGATIVE_INFINITY}, parameters, null));
		parameters.setExactDeparturesOnly(true);
		Assertions.assertThrows(IllegalArgumentException.class, () -> raptor.calcTreeRange(from, new double[]{7 * 3600}, parameters, null));
	}

	@Test
	void timetableUpdatesAndCapacityConstraintsAreRejected() {
		for (boolean timetableUpdates : new boolean[]{true, false}) {
			Fixture f = fixture();
			RaptorStaticConfig config = RaptorUtils.createStaticConfig(f.config);
			config.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
			config.setUseTimetableUpdates(timetableUpdates);
			config.setUseCapacityConstraints(!timetableUpdates);
			SwissRailRaptorData data = SwissRailRaptorData.create(f.scenario.getTransitSchedule(), null, config, f.scenario.getNetwork(), null);
			SwissRailRaptor raptor = new SwissRailRaptor.Builder(data, f.scenario.getConfig()).build();
			Assertions.assertThrows(IllegalStateException.class,
					() -> raptor.calcTreeRange(List.of(stop(f, 2)), new double[]{7 * 3600}, RaptorUtils.createParameters(f.config), null));
		}
	}

	private static void assertValid(Comparison c, String context) {
		Assertions.assertEquals(0, c.invalid, context + ": connections departing before the departure time: " + c);
		Assertions.assertTrue(c.cells > 0, context);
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
		String context = "from " + fromStops.stream().map(s -> s.getId().toString()).toList();
		return compare(t -> raptor.calcTree(fromStops, t, parameters, null), raptor.calcTreeRange(fromStops, times, parameters, null), context, times);
	}

	private static Comparison compare(DoubleFunction<Map<Id<TransitStopFacility>, TravelInfo>> treeAt, RaptorRangeTree range, String context, double[] times) {
		List<Map<Id<TransitStopFacility>, TravelInfo>> trees = new ArrayList<>();
		for (double time : times) {
			trees.add(treeAt.apply(time));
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
				} else if (act.ptDepartureTime < times[k] || act.ptArrivalTime < act.ptDepartureTime) {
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
						c.examples.add(context + " at " + times[k] + " to " + e.getKey() + ": tree " + describe(exp) + " range " + describe(act));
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
		return a != null && b != null && a.departureStop.equals(b.departureStop) && a.ptDepartureTime == b.ptDepartureTime && a.ptArrivalTime == b.ptArrivalTime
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

	private static List<TransitStopFacility> randomStops(List<TransitStopFacility> stops, Random random) {
		List<TransitStopFacility> from = new ArrayList<>();
		int n = 1 + random.nextInt(3);
		while (from.size() < n) {
			TransitStopFacility stop = stops.get(random.nextInt(stops.size()));
			if (!from.contains(stop)) {
				from.add(stop);
			}
		}
		return from;
	}

	private static Fixture fixture() {
		Fixture f = new Fixture();
		f.init();
		return f;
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

	private static Scenario createRandomScenario(Random random) {
		Config config = ConfigUtils.createConfig();
		config.transit().setUseTransit(true);
		Scenario scenario = ScenarioUtils.createScenario(config);
		Network network = scenario.getNetwork();
		Node n0 = network.getFactory().createNode(Id.createNodeId(0), new Coord(0, 0));
		Node n1 = network.getFactory().createNode(Id.createNodeId(1), new Coord(1, 0));
		network.addNode(n0);
		network.addNode(n1);
		Link link = network.getFactory().createLink(Id.createLinkId(0), n0, n1);
		network.addLink(link);

		TransitSchedule schedule = scenario.getTransitSchedule();
		TransitScheduleFactory sf = schedule.getFactory();
		List<TransitStopFacility> stops = new ArrayList<>();
		for (int i = 0; i < 30; i++) {
			TransitStopFacility stop = sf.createTransitStopFacility(Id.create(i, TransitStopFacility.class),
					new Coord(random.nextDouble() * 4000, random.nextDouble() * 4000), false);
			// the stops need a link, but distances along the routes are not needed here
			stop.setLinkId(link.getId());
			schedule.addStopFacility(stop);
			stops.add(stop);
		}
		for (int l = 0; l < 10; l++) {
			List<TransitStopFacility> lineStops = new ArrayList<>();
			int n = 3 + random.nextInt(6);
			while (lineStops.size() < n) {
				TransitStopFacility stop = stops.get(random.nextInt(stops.size()));
				if (!lineStops.contains(stop)) {
					lineStops.add(stop);
				}
			}
			List<TransitRouteStop> routeStops = new ArrayList<>();
			double offset = 0;
			for (int i = 0; i < lineStops.size(); i++) {
				if (i > 0) {
					offset += 60 + CoordUtils.calcEuclideanDistance(lineStops.get(i - 1).getCoord(), lineStops.get(i).getCoord()) / (5 + random.nextDouble() * 10);
				}
				routeStops.add(sf.createTransitRouteStop(lineStops.get(i), Math.floor(offset), Math.floor(offset) + 30));
			}
			NetworkRoute networkRoute = RouteUtils.createLinkNetworkRouteImpl(link.getId(), List.of(), link.getId());
			TransitRoute route = sf.createTransitRoute(Id.create("r" + l, TransitRoute.class), networkRoute, routeStops, random.nextBoolean() ? "bus" : "rail");
			double headway = 300 + 60 * random.nextInt(40);
			double first = 5 * 3600 + random.nextInt(3600);
			double last = first + 3600 + random.nextInt(4 * 3600);
			int d = 0;
			for (double t = first; t <= last; t += headway) {
				route.addDeparture(sf.createDeparture(Id.create("r" + l + "_" + d++, Departure.class), t));
			}
			TransitLine line = sf.createTransitLine(Id.create("l" + l, TransitLine.class));
			line.addRoute(route);
			schedule.addTransitLine(line);
		}
		return scenario;
	}
}
