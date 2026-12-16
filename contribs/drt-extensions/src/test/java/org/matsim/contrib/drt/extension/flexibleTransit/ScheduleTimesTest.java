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
package org.matsim.contrib.drt.extension.flexibleTransit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * Time windows of a mandatory stop: latest arrival = arrival offset (first stop: latest departure, last stop: latest
 * departure offset), earliest departure = departure offset if the stop awaits it, latest departure = latest departure offset.
 */
class ScheduleTimesTest {

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final TransitStopFacility s1 = facility("s1", "0_1");
	private final TransitStopFacility s2 = facility("s2", "1_2");

	/** Each field has one role; without awaitDeparture the timetable time is no lower bound. */
	@Test
	void eachFieldHasOneRole() {
		TransitRouteStop mid = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(480).latestDepartureOffset(510).build();
		TransitRoute route = route(first(), mid, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).latestDepartureOffset(900).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, mid)).isEqualTo(420);
		assertThat(ScheduleTimes.earliestDepartureOffset(mid).isDefined()).isFalse();
		assertThat(ScheduleTimes.latestDepartureOffset(mid)).isEqualTo(510);
	}

	@Test
	void latestDepartureOffsetIsTheLatestDepartureAndAtTheLastStopTheLatestArrival() {
		TransitRouteStop mid = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(510)
				.latestDepartureOffset(600).build();
		TransitRouteStop last = f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900)
				.latestDepartureOffset(1000).build();
		TransitRoute route = route(first(), mid, last);

		assertThat(ScheduleTimes.latestDepartureOffset(mid)).isEqualTo(600);
		assertThat(ScheduleTimes.latestArrivalOffset(route, mid)).isEqualTo(420); // variant A: unchanged
		assertThat(ScheduleTimes.latestArrivalOffset(route, last)).isEqualTo(1000);
	}

	/** Counter-check: before, the earliest departure with awaitDeparture was the arrival offset (420). */
	@Test
	void awaitDepartureHoldsTheVehicleUntilTheDepartureOffset() {
		TransitRouteStop mid = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(510)
				.awaitDepartureTime(true).latestDepartureOffset(510).build();

		assertThat(ScheduleTimes.earliestDepartureOffset(mid).seconds()).isEqualTo(510);
	}

	/**
	 * At the first mandatory stop the vehicle may arrive until the latest departure: no passenger of the service arrives there,
	 * and the vehicle selection and the line service manager let the service start there until its latest departure.
	 */
	@Test
	void latestArrivalAtTheFirstStopIsItsLatestDeparture() {
		TransitRouteStop first = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0)
				.latestDepartureOffset(300).build();
		TransitRoute route = route(first, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).latestDepartureOffset(900).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, first)).isEqualTo(300);
	}

	/** The departure offset is no longer read as the latest departure: a mandatory stop must have its latest departure. */
	@Test
	void withoutLatestDepartureOffset_isRejected() {
		TransitRouteStop stop = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(120).build();

		assertThatThrownBy(() -> ScheduleTimes.latestDepartureOffset(stop)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("s1").hasMessageContaining("latestDepartureOffset");
	}

	/** Missing offsets as usual in transit schedules: the arrival falls back to the departure and vice versa. */
	@Test
	void missingArrivalOrDepartureOffsetFallsBackToTheOther() {
		TransitRouteStop first = f.createTransitRouteStopBuilder(s1).departureOffset(60).awaitDepartureTime(true).latestDepartureOffset(60).build();
		TransitRouteStop last = f.createTransitRouteStopBuilder(s2).arrivalOffset(900).latestDepartureOffset(900).build();
		TransitRoute route = route(first, last);

		assertThat(ScheduleTimes.arrivalOffset(first)).isEqualTo(60);
		assertThat(ScheduleTimes.departureOffset(last)).isEqualTo(900);
		assertThat(ScheduleTimes.earliestDepartureOffset(first).seconds()).isEqualTo(60);
		assertThat(ScheduleTimes.latestArrivalOffset(route, last)).isEqualTo(900);
		assertThat(ScheduleTimes.latestDepartureOffset(last)).isEqualTo(900);
	}

	/**
	 * A last mandatory stop followed by on-demand stops (open segment) is an ordinary stop: arrival offset = latest arrival,
	 * latest departure offset = latest departure. Only at the last stop of the route is the latest departure offset the latest
	 * arrival, as in the transit schedule format.
	 */
	@Test
	void lastMandatoryStopBeforeTheOpenSegment_isAnOrdinaryStop() {
		TransitRouteStop last = f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(960)
				.latestDepartureOffset(1000).build();
		TransitRoute route = route(f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build(), last,
				f.createTransitRouteStopBuilder(s1).onDemand(true).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, last)).isEqualTo(900);
		assertThat(ScheduleTimes.latestDepartureOffset(last)).isEqualTo(1000);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private TransitRouteStop first() {
		return f.createTransitRouteStopBuilder(s2).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
	}

	private TransitRoute route(TransitRouteStop... stops) {
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, List.of(stops), "flex");
		route.addDeparture(f.createDeparture(Id.create("d", Departure.class), 3600));
		return route;
	}

	private TransitStopFacility facility(String id, String linkId) {
		TransitStopFacility s = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), new Coord(0, 0),
				false);
		s.setLinkId(Id.createLinkId(linkId));
		return s;
	}
}
