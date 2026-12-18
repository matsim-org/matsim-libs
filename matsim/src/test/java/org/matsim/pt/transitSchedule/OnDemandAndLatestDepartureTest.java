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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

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
 * Tests the optional route stop fields {@code onDemand} and {@code latestDepartureOffset}.
 */
public class OnDemandAndLatestDepartureTest {

	private static final Id<TransitLine> LINE = Id.create("line", TransitLine.class);
	private static final Id<TransitRoute> ROUTE = Id.create("route", TransitRoute.class);

	@Test
	void defaultsAreRegularStopWithoutLatestDeparture() {
		TransitRouteStop stop = new TransitRouteStopImpl.Builder()
				.stop(facility("a"))
				.arrivalOffset(0)
				.departureOffset(60)
				.build();

		assertFalse(stop.isOnDemand());
		assertTrue(stop.getLatestDepartureOffset().isUndefined());
	}

	@Test
	void equalsAndCopyBuilderConsiderNewFields() {
		TransitStopFacility facility = facility("a");
		TransitRouteStopImpl regular = new TransitRouteStopImpl.Builder().stop(facility).departureOffset(60).build();
		TransitRouteStopImpl onDemand = new TransitRouteStopImpl.Builder().stop(facility).departureOffset(60)
				.onDemand(true).build();
		TransitRouteStopImpl window = new TransitRouteStopImpl.Builder().stop(facility).departureOffset(60)
				.latestDepartureOffset(90).build();

		assertNotEquals(regular, onDemand);
		assertNotEquals(regular, window);
		assertEquals(onDemand, new TransitRouteStopImpl.Builder(onDemand).build());
		assertEquals(window, new TransitRouteStopImpl.Builder(window).build());
	}

	@Test
	void writeAndReadKeepsNewFields(@TempDir Path tempDir) {
		TransitSchedule schedule = scheduleWithStops(
				builder -> builder.stop(facility("a")).arrivalOffset(0).departureOffset(60),
				builder -> builder.stop(facility("b")).arrivalOffset(120).departureOffset(180)
						.onDemand(true).latestDepartureOffset(240));
		Path file = tempDir.resolve("transitSchedule.xml");
		new TransitScheduleWriterV2(schedule).write(file.toString());

		List<TransitRouteStop> stops = readStops(file);

		assertFalse(stops.get(0).isOnDemand());
		assertTrue(stops.get(0).getLatestDepartureOffset().isUndefined());
		assertTrue(stops.get(1).isOnDemand());
		assertEquals(240.0, stops.get(1).getLatestDepartureOffset().seconds(), MatsimTestUtils.EPSILON);
	}

	@Test
	void unsetFieldsAreNotWritten(@TempDir Path tempDir) throws IOException {
		TransitSchedule schedule = scheduleWithStops(
				builder -> builder.stop(facility("a")).arrivalOffset(0).departureOffset(60),
				builder -> builder.stop(facility("b")).arrivalOffset(120).departureOffset(180));
		Path file = tempDir.resolve("transitSchedule.xml");
		new TransitScheduleWriterV2(schedule).write(file.toString());

		String content = Files.readString(file, StandardCharsets.UTF_8);

		assertFalse(content.contains(Constants.ON_DEMAND));
		assertFalse(content.contains(Constants.LATEST_DEPARTURE_OFFSET));
	}

	@Test
	void readerHandlesHandWrittenAttributesPresentAndAbsent(@TempDir Path tempDir) throws IOException {
		String xml = """
				<?xml version="1.0" encoding="UTF-8"?>
				<!DOCTYPE transitSchedule SYSTEM "http://www.matsim.org/files/dtd/transitSchedule_v2.dtd">
				<transitSchedule>
					<transitStops>
						<stopFacility id="a" x="0" y="0" linkRefId="link"/>
						<stopFacility id="b" x="0" y="0" linkRefId="link"/>
						<stopFacility id="c" x="0" y="0" linkRefId="link"/>
					</transitStops>
					<transitLine id="line">
						<transitRoute id="route">
							<transportMode>bus</transportMode>
							<routeProfile>
								<stop refId="a" departureOffset="00:01:00"/>
								<stop refId="b" arrivalOffset="00:02:00" departureOffset="00:03:00" awaitDeparture="true"
									onDemand="true" latestDepartureOffset="00:04:00"/>
								<stop refId="c" arrivalOffset="00:05:00" onDemand="false" latestDepartureOffset="00:07:00"/>
							</routeProfile>
							<departures>
								<departure id="d1" departureTime="08:00:00"/>
							</departures>
						</transitRoute>
					</transitLine>
				</transitSchedule>
				""";
		Path file = tempDir.resolve("handWritten.xml");
		Files.writeString(file, xml, StandardCharsets.UTF_8);

		List<TransitRouteStop> stops = readStops(file);

		assertFalse(stops.get(0).isOnDemand());
		assertTrue(stops.get(0).getLatestDepartureOffset().isUndefined());
		assertTrue(stops.get(1).isOnDemand());
		assertTrue(stops.get(1).isAwaitDepartureTime());
		assertEquals(240.0, stops.get(1).getLatestDepartureOffset().seconds(), MatsimTestUtils.EPSILON);
		assertFalse(stops.get(2).isOnDemand());
		assertEquals(420.0, stops.get(2).getLatestDepartureOffset().seconds(), MatsimTestUtils.EPSILON);
	}

	@Test
	void latestDepartureMustNotBeEarlierThanPlannedDeparture() {
		TransitStopFacility facility = facility("a");

		assertThrows(IllegalArgumentException.class, () -> new TransitRouteStopImpl.Builder().stop(facility)
				.arrivalOffset(0).departureOffset(60).latestDepartureOffset(59).build());
		// at the last stop there is no departure, so the latest departure is compared with the arrival
		assertThrows(IllegalArgumentException.class, () -> new TransitRouteStopImpl.Builder().stop(facility)
				.arrivalOffset(120).latestDepartureOffset(119).build());

		TransitRouteStop sameTime = new TransitRouteStopImpl.Builder().stop(facility).arrivalOffset(0)
				.departureOffset(60).latestDepartureOffset(60).build();
		assertEquals(60.0, sameTime.getLatestDepartureOffset().seconds(), MatsimTestUtils.EPSILON);
	}

	private static TransitStopFacility facility(String id) {
		TransitStopFacility facility = new TransitStopFacilityImpl(Id.create(id, TransitStopFacility.class),
				new Coord(0, 0), false);
		facility.setLinkId(Id.createLinkId("link"));
		return facility;
	}

	@SafeVarargs
	private static TransitSchedule scheduleWithStops(
			UnaryOperator<TransitRouteStopImpl.Builder>... stopDefinitions) {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		TransitSchedule schedule = scenario.getTransitSchedule();
		List<TransitRouteStop> stops = new ArrayList<>();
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
