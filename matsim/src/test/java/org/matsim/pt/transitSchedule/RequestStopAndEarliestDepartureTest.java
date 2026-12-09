/* *********************************************************************** *
 * project: org.matsim.*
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

package org.matsim.pt.transitSchedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.routes.RouteFactories;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.testcases.MatsimTestUtils;

/**
 * Tests the optional route stop fields {@code requestStop} and {@code earliestDepartureOffset}.
 */
public class RequestStopAndEarliestDepartureTest {

	private static final Id<TransitLine> LINE = Id.create("line", TransitLine.class);
	private static final Id<TransitRoute> ROUTE = Id.create("route", TransitRoute.class);

	@Test
	void defaultsAreRegularStopWithoutEarliestDeparture() {
		TransitRouteStop stop = new TransitRouteStopImpl.Builder()
				.stop(facility("a"))
				.arrivalOffset(0)
				.departureOffset(60)
				.build();

		assertFalse(stop.isRequestStop());
		assertTrue(stop.getEarliestDepartureOffset().isUndefined());
	}

	@Test
	void equalsAndCopyBuilderConsiderNewFields() {
		TransitStopFacility facility = facility("a");
		TransitRouteStopImpl regular = new TransitRouteStopImpl.Builder().stop(facility).departureOffset(60).build();
		TransitRouteStopImpl request = new TransitRouteStopImpl.Builder().stop(facility).departureOffset(60)
				.requestStop(true).build();
		TransitRouteStopImpl window = new TransitRouteStopImpl.Builder().stop(facility).departureOffset(60)
				.earliestDepartureOffset(30).build();

		assertNotEquals(regular, request);
		assertNotEquals(regular, window);
		assertEquals(request, new TransitRouteStopImpl.Builder(request).build());
		assertEquals(window, new TransitRouteStopImpl.Builder(window).build());
	}

	@Test
	void writeAndReadKeepsNewFields(@TempDir Path tempDir) {
		TransitSchedule schedule = scheduleWithStops(
				builder -> builder.stop(facility("a")).arrivalOffset(0).departureOffset(60),
				builder -> builder.stop(facility("b")).arrivalOffset(120).departureOffset(180)
						.requestStop(true).earliestDepartureOffset(150));
		Path file = tempDir.resolve("transitSchedule.xml");
		new TransitScheduleWriterV2(schedule).write(file.toString());

		List<TransitRouteStop> stops = readStops(file);

		assertFalse(stops.get(0).isRequestStop());
		assertTrue(stops.get(0).getEarliestDepartureOffset().isUndefined());
		assertTrue(stops.get(1).isRequestStop());
		assertEquals(150.0, stops.get(1).getEarliestDepartureOffset().seconds(), MatsimTestUtils.EPSILON);
	}

	@Test
	void unsetFieldsAreNotWritten(@TempDir Path tempDir) throws IOException {
		TransitSchedule schedule = scheduleWithStops(
				builder -> builder.stop(facility("a")).arrivalOffset(0).departureOffset(60),
				builder -> builder.stop(facility("b")).arrivalOffset(120).departureOffset(180));
		Path file = tempDir.resolve("transitSchedule.xml");
		new TransitScheduleWriterV2(schedule).write(file.toString());

		String content = Files.readString(file, StandardCharsets.UTF_8);

		assertFalse(content.contains(Constants.REQUEST_STOP));
		assertFalse(content.contains(Constants.EARLIEST_DEPARTURE_OFFSET));
	}

	private static TransitStopFacility facility(String id) {
		TransitStopFacility facility = new TransitStopFacilityImpl(Id.create(id, TransitStopFacility.class),
				new Coord(0, 0), false);
		facility.setLinkId(Id.createLinkId("link"));
		return facility;
	}

	@SafeVarargs
	private static TransitSchedule scheduleWithStops(
			java.util.function.UnaryOperator<TransitRouteStopImpl.Builder>... stopDefinitions) {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		TransitSchedule schedule = scenario.getTransitSchedule();
		List<TransitRouteStop> stops = new java.util.ArrayList<>();
		for (var definition : stopDefinitions) {
			TransitRouteStop stop = definition.apply(new TransitRouteStopImpl.Builder()).build();
			if (!schedule.getFacilities().containsKey(stop.getStopFacility().getId())) {
				schedule.addStopFacility(stop.getStopFacility());
			}
			stops.add(stop);
		}
		TransitRoute route = schedule.getFactory().createTransitRoute(ROUTE, null, stops, "bus");
		TransitLine line = schedule.getFactory().createTransitLine(LINE);
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	private static List<TransitRouteStop> readStops(Path file) {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new TransitScheduleReaderV2(scenario.getTransitSchedule(), new RouteFactories()).readFile(file.toString());
		return scenario.getTransitSchedule().getTransitLines().get(LINE).getRoutes().get(ROUTE).getStops();
	}
}
