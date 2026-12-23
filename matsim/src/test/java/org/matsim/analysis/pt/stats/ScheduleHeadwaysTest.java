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

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleHeadwaysTest {

	private static final Id<TransitLine> LINE = Id.create("line", TransitLine.class);
	private static final Id<TransitLine> RARE_LINE = Id.create("rare", TransitLine.class);
	private static final Id<TransitRoute> ROUTE = Id.create("route", TransitRoute.class);
	private static final Id<TransitRoute> SECOND_ROUTE = Id.create("second route", TransitRoute.class);
	private static final Id<TransitStopFacility> A = Id.create("A", TransitStopFacility.class);
	private static final Id<TransitStopFacility> B = Id.create("B", TransitStopFacility.class);

	@Test
	void headway_isGapToPreviousTime() {
		assertThat(ScheduleHeadways.headway(new double[]{1000, 1300, 1900}, 1900)).isEqualTo(600);
	}

	@Test
	void headway_withoutPreviousTime_isGapToNext() {
		assertThat(ScheduleHeadways.headway(new double[]{1000, 1300, 1900}, 1000)).isEqualTo(300);
	}

	@Test
	void headway_singleTime_isNaN() {
		assertThat(ScheduleHeadways.headway(new double[]{1000}, 1000)).isNaN();
	}

	@Test
	void headway_timeNotInList_isNaN() {
		assertThat(ScheduleHeadways.headway(new double[]{1000, 1300}, 1100)).isNaN();
	}

	@Test
	void scheduleDelay_isHalfTheHeadwayOverAllRoutesOfTheLine() {
		ScheduleHeadways headways = schedule();

		assertThat(delay(headways, ROUTE, "d2", A, 1600)).as("1600 - 1300 (other route) over 2").isEqualTo(150);
		assertThat(delay(headways, ROUTE, "d3", A, 1900)).isEqualTo(150);
		assertThat(delay(headways, SECOND_ROUTE, "e1", A, 1300)).isEqualTo(150);
	}

	@Test
	void scheduleDelay_firstDeparture_usesGapToTheNext() {
		assertThat(delay(schedule(), ROUTE, "d1", A, 1000)).as("(1300 - 1000) / 2").isEqualTo(150);
	}

	@Test
	void scheduleDelay_perStopFacility() {
		assertThat(delay(schedule(), ROUTE, "d3", B, 2200)).as("B is served by the first route only: (2200 - 1900) / 2").isEqualTo(150);
		assertThat(delay(schedule(), ROUTE, "d2", B, 1900)).as("(1900 - 1300) / 2").isEqualTo(300);
	}

	@Test
	void scheduleDelay_lineServingTheStopOnce_isNaN() {
		assertThat(scheduleDelay(schedule(), RARE_LINE, ROUTE, "r1", A, 1000)).isNaN();
	}

	@Test
	void scheduleDelay_unknownDeparture_isNaN() {
		assertThat(delay(schedule(), ROUTE, "unknown", A, 1000)).isNaN();
	}

	@Test
	void scheduleDelay_facilityNotOnTheRoute_isNaN() {
		assertThat(delay(schedule(), SECOND_ROUTE, "e1", B, 1300)).isNaN();
	}

	private static double delay(ScheduleHeadways headways, Id<TransitRoute> route, String departure, Id<TransitStopFacility> facility,
								double boardingTime) {
		return scheduleDelay(headways, LINE, route, departure, facility, boardingTime);
	}

	private static double scheduleDelay(ScheduleHeadways headways, Id<TransitLine> line, Id<TransitRoute> route, String departure,
										Id<TransitStopFacility> facility, double boardingTime) {
		return headways.scheduleDelay(line, route, Id.create(departure, Departure.class), facility, boardingTime);
	}

	/**
	 * LINE at A: route 1 at 1000, 1600, 1900 and the second route at 1300, so the line departs at 1000, 1300, 1600, 1900.
	 * At B (300 s after A, route 1 only): 1300, 1900, 2200. RARE_LINE serves A once, at 1000.
	 */
	private static ScheduleHeadways schedule() {
		TransitSchedule schedule = ScenarioUtils.createScenario(ConfigUtils.createConfig()).getTransitSchedule();
		TransitScheduleFactory factory = schedule.getFactory();
		TransitStopFacility a = factory.createTransitStopFacility(A, new Coord(0, 0), false);
		TransitStopFacility b = factory.createTransitStopFacility(B, new Coord(1000, 0), false);
		schedule.addStopFacility(a);
		schedule.addStopFacility(b);

		TransitLine line = factory.createTransitLine(LINE);
		line.addRoute(route(factory, ROUTE, List.of(stop(factory, a, 0), stop(factory, b, 300)), "d1", 1000, "d2", 1600, "d3", 1900));
		line.addRoute(route(factory, SECOND_ROUTE, List.of(stop(factory, a, 0)), "e1", 1300));
		schedule.addTransitLine(line);

		TransitLine rare = factory.createTransitLine(RARE_LINE);
		rare.addRoute(route(factory, ROUTE, List.of(stop(factory, a, 0)), "r1", 1000));
		schedule.addTransitLine(rare);
		return new ScheduleHeadways(schedule);
	}

	private static TransitRouteStop stop(TransitScheduleFactory factory, TransitStopFacility facility, double offset) {
		return factory.createTransitRouteStop(facility, offset, offset);
	}

	/** @param departures alternating departure id and time */
	private static TransitRoute route(TransitScheduleFactory factory, Id<TransitRoute> id, List<TransitRouteStop> stops, Object... departures) {
		TransitRoute route = factory.createTransitRoute(id, null, stops, "bus");
		for (int i = 0; i < departures.length; i += 2) {
			route.addDeparture(factory.createDeparture(Id.create((String) departures[i], Departure.class), ((Number) departures[i + 1]).doubleValue()));
		}
		return route;
	}
}
