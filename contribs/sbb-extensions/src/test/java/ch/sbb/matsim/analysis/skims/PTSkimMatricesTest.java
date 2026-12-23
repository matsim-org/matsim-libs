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
package ch.sbb.matsim.analysis.skims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.sbb.matsim.analysis.skims.PTSkimMatrices.PtIndicators;
import ch.sbb.matsim.analysis.skims.PTSkimMatrices.TimeWindow;
import ch.sbb.matsim.routing.pt.raptor.RaptorParameters;
import ch.sbb.matsim.routing.pt.raptor.RaptorStaticConfig;
import ch.sbb.matsim.routing.pt.raptor.RaptorUtils;
import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptorData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.NetworkFactory;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

public class PTSkimMatricesTest {

	private static final int STOPS = 5;
	private static final double STOP_SPACING = 1000;

	@Test
	void multipleTimeWindowsGiveSameResultsAsSeparateCalls() {
		Scenario scenario = createCorridor();
		Config config = scenario.getConfig();
		RaptorStaticConfig staticConfig = RaptorUtils.createStaticConfig(config);
		staticConfig.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		SwissRailRaptorData data = SwissRailRaptorData.create(scenario.getTransitSchedule(), scenario.getTransitVehicles(), staticConfig, scenario.getNetwork(), null);
		RaptorParameters parameters = RaptorUtils.createParameters(config);

		Map<String, Coord[]> coordsPerZone = new LinkedHashMap<>();
		for (int i = 0; i < STOPS; i++) {
			double x = i * STOP_SPACING;
			coordsPerZone.put("z" + i, new Coord[]{new Coord(x + 50, 80), new Coord(x - 120, -60)});
		}

		// consecutive windows (sharing trees), a window inside another one, and one off the step grid of the others
		List<TimeWindow> windows = List.of(
				new TimeWindow(6 * 3600, 9 * 3600),
				new TimeWindow(9 * 3600, 12 * 3600),
				new TimeWindow(7 * 3600, 8 * 3600),
				new TimeWindow(6 * 3600 + 1830, 7 * 3600 + 900));
		double stepSize = 120;

		List<PtIndicators<String>> combined = PTSkimMatrices.calculateSkimMatrices(data, coordsPerZone, windows, stepSize, parameters, 2,
				(line, route) -> "rail".equals(route.getTransportMode()), new PTSkimMatrices.CoordAggregator() {});

		assertEquals(windows.size(), combined.size());
		for (int w = 0; w < windows.size(); w++) {
			TimeWindow window = windows.get(w);
			PtIndicators<String> separate = PTSkimMatrices.calculateSkimMatrices(data, coordsPerZone, window.minDepartureTime(), window.maxDepartureTime(), stepSize,
					parameters, 1, (line, route) -> "rail".equals(route.getTransportMode()), new PTSkimMatrices.CoordAggregator() {});
			assertSameMatrices(separate, combined.get(w), coordsPerZone, "window " + w);
		}
		// the test only means something if connections were found
		assertTrue(combined.get(0).travelTimeMatrix.get("z0", "z4") < Float.POSITIVE_INFINITY);
	}

	@Test
	void originsWithTheSameStopsKeepTheirOwnAccessTimes() {
		Scenario scenario = createCorridor();
		Config config = scenario.getConfig();
		RaptorStaticConfig staticConfig = RaptorUtils.createStaticConfig(config);
		staticConfig.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		SwissRailRaptorData data = SwissRailRaptorData.create(scenario.getTransitSchedule(), scenario.getTransitVehicles(), staticConfig, scenario.getNetwork(), null);
		RaptorParameters parameters = RaptorUtils.createParameters(config);
		parameters.setSearchRadius(400);

		// two coordinates near stop 0 at different distances: same stop candidates, different access times
		Coord near = new Coord(30, 20);
		Coord far = new Coord(-250, 200);
		Map<String, Coord[]> coordsPerZone = new LinkedHashMap<>();
		coordsPerZone.put("both", new Coord[]{near, far});
		coordsPerZone.put("near", new Coord[]{near});
		coordsPerZone.put("far", new Coord[]{far});
		for (int i = 2; i < STOPS; i++) {
			coordsPerZone.put("z" + i, new Coord[]{new Coord(i * STOP_SPACING + 40, 30)});
		}

		PtIndicators<String> pti = PTSkimMatrices.calculateSkimMatrices(data, coordsPerZone, 7 * 3600, 8 * 3600, 120, parameters, 1,
				(line, route) -> "rail".equals(route.getTransportMode()), new PTSkimMatrices.CoordAggregator() {});

		for (int i = 2; i < STOPS; i++) {
			String to = "z" + i;
			float nearTime = pti.accessTimeMatrix.get("near", to);
			float farTime = pti.accessTimeMatrix.get("far", to);
			assertTrue(farTime > nearTime, "the far coordinate must have the longer access time");
			assertEquals((nearTime + farTime) / 2, pti.accessTimeMatrix.get("both", to), 1e-3, "access time to " + to);
			assertEquals((pti.travelTimeMatrix.get("near", to) + pti.travelTimeMatrix.get("far", to)) / 2, pti.travelTimeMatrix.get("both", to), 1e-3, "travel time to " + to);
		}
	}

	@Test
	void rangeTreeGivesTheSameMatricesOnACorridor() {
		Scenario scenario = createCorridor();
		Config config = scenario.getConfig();
		RaptorStaticConfig staticConfig = RaptorUtils.createStaticConfig(config);
		staticConfig.setOptimization(RaptorStaticConfig.RaptorOptimization.OneToAllRouting);
		SwissRailRaptorData data = SwissRailRaptorData.create(scenario.getTransitSchedule(), scenario.getTransitVehicles(), staticConfig, scenario.getNetwork(), null);
		RaptorParameters parameters = RaptorUtils.createParameters(config);
		// one stop per coordinate, so there are no ties between start stops
		parameters.setSearchRadius(400);

		Map<String, Coord[]> coordsPerZone = new LinkedHashMap<>();
		for (int i = 0; i < STOPS; i++) {
			double x = i * STOP_SPACING;
			coordsPerZone.put("z" + i, new Coord[]{new Coord(x + 50, 80), new Coord(x - 120, -60)});
		}
		List<TimeWindow> windows = List.of(
				new TimeWindow(6 * 3600, 9 * 3600),
				new TimeWindow(9 * 3600, 12 * 3600),
				new TimeWindow(6 * 3600 + 1830, 7 * 3600 + 900));

		List<PtIndicators<String>> separate = PTSkimMatrices.calculateSkimMatrices(data, coordsPerZone, windows, 120, parameters, 2,
				(line, route) -> "rail".equals(route.getTransportMode()), new PTSkimMatrices.CoordAggregator() {}, PTSkimMatrices.TreeCalculation.SEPARATE_TREES);
		List<PtIndicators<String>> range = PTSkimMatrices.calculateSkimMatrices(data, coordsPerZone, windows, 120, parameters, 2,
				(line, route) -> "rail".equals(route.getTransportMode()), new PTSkimMatrices.CoordAggregator() {}, PTSkimMatrices.TreeCalculation.RANGE_TREE);
		for (int w = 0; w < windows.size(); w++) {
			assertSameMatrices(separate.get(w), range.get(w), coordsPerZone, "window " + w);
		}
		assertTrue(range.get(0).travelTimeMatrix.get("z0", "z4") < Float.POSITIVE_INFINITY);
	}

	private static void assertSameMatrices(PtIndicators<String> expected, PtIndicators<String> actual, Map<String, Coord[]> coordsPerZone, String message) {
		Map<String, FloatMatrix<String>> expectedMatrices = expected.getMatrices();
		Map<String, FloatMatrix<String>> actualMatrices = actual.getMatrices();
		for (Map.Entry<String, FloatMatrix<String>> e : expectedMatrices.entrySet()) {
			FloatMatrix<String> actualMatrix = actualMatrices.get(e.getKey());
			for (String from : coordsPerZone.keySet()) {
				for (String to : coordsPerZone.keySet()) {
					float exp = e.getValue().get(from, to);
					float act = actualMatrix.get(from, to);
					// the summation order of connection shares is not deterministic, so allow for float rounding
					assertEquals(exp, act, Math.max(1e-4f, Math.abs(exp) * 1e-5f), message + " " + e.getKey() + " " + from + "->" + to);
				}
			}
		}
	}

	/**
	 * A straight corridor with a frequent line (every 10 minutes) and an infrequent express (every 75 minutes, only every
	 * second stop), so that the windows of the test see different numbers of connections.
	 */
	private static Scenario createCorridor() {
		Config config = ConfigUtils.createConfig();
		config.transit().setUseTransit(true);
		Scenario scenario = ScenarioUtils.createScenario(config);
		Network network = scenario.getNetwork();
		NetworkFactory nf = network.getFactory();
		List<Node> nodes = new ArrayList<>();
		for (int i = 0; i <= STOPS; i++) {
			Node node = nf.createNode(Id.createNodeId(i), new Coord(i * STOP_SPACING - STOP_SPACING / 2, 0));
			network.addNode(node);
			nodes.add(node);
		}
		List<Id<Link>> linkIds = new ArrayList<>();
		for (int i = 0; i < STOPS; i++) {
			Link link = nf.createLink(Id.createLinkId(i), nodes.get(i), nodes.get(i + 1));
			link.setLength(STOP_SPACING);
			network.addLink(link);
			linkIds.add(link.getId());
		}

		TransitSchedule schedule = scenario.getTransitSchedule();
		TransitScheduleFactory sf = schedule.getFactory();
		List<TransitStopFacility> stops = new ArrayList<>();
		for (int i = 0; i < STOPS; i++) {
			TransitStopFacility stop = sf.createTransitStopFacility(Id.create(i, TransitStopFacility.class), new Coord(i * STOP_SPACING, 0), false);
			stop.setLinkId(linkIds.get(i));
			schedule.addStopFacility(stop);
			stops.add(stop);
		}

		addLine(schedule, sf, "frequent", "bus", stops, linkIds, 1, 150, 5 * 3600, 23 * 3600, 600);
		addLine(schedule, sf, "express", "rail", stops, linkIds, 2, 100, 5 * 3600 + 420, 23 * 3600, 4500);
		return scenario;
	}

	private static void addLine(TransitSchedule schedule, TransitScheduleFactory sf, String name, String mode, List<TransitStopFacility> stops, List<Id<Link>> linkIds,
								int stopEvery, double secondsPerStop, double firstDeparture, double lastDeparture, double headway) {
		List<TransitRouteStop> routeStops = new ArrayList<>();
		for (int i = 0; i < stops.size(); i += stopEvery) {
			double offset = i * secondsPerStop;
			routeStops.add(sf.createTransitRouteStop(stops.get(i), offset, offset));
		}
		NetworkRoute networkRoute = RouteUtils.createLinkNetworkRouteImpl(linkIds.getFirst(), linkIds.subList(1, linkIds.size() - 1), linkIds.getLast());
		TransitRoute route = sf.createTransitRoute(Id.create(name, TransitRoute.class), networkRoute, routeStops, mode);
		int n = 0;
		for (double t = firstDeparture; t <= lastDeparture; t += headway) {
			Departure departure = sf.createDeparture(Id.create(name + n++, Departure.class), t);
			route.addDeparture(departure);
		}
		TransitLine line = sf.createTransitLine(Id.create(name, TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
	}
}
