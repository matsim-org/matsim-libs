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
 * Time windows of a mandatory stop after matsim-org#5331 (variant A): latest arrival = arrival offset (first stop: latest
 * departure, last stop: latest departure offset if set), earliest departure = departure offset if the stop awaits it, latest
 * departure = latest departure offset, else departure offset.
 */
class ScheduleTimesTest {

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final TransitStopFacility s1 = facility("s1", "0_1");
	private final TransitStopFacility s2 = facility("s2", "1_2");

	@Test
	void withoutNewFieldsTheOffsetsAreLatestTimes() {
		TransitRouteStop mid = f.createTransitRouteStopBuilder(s1).arrivalOffset(420).departureOffset(510).build();
		TransitRoute route = route(first(), mid, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build());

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
				.awaitDepartureTime(true).build();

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
		TransitRoute route = route(first, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, first)).isEqualTo(300);
	}

	/** Without a latest departure, the first stop's latest arrival is its departure offset (not an earlier arrival offset). */
	@Test
	void latestArrivalAtTheFirstStopWithoutLatestDepartureIsItsDeparture() {
		TransitRouteStop first = f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(120).build();
		TransitRoute route = route(first, f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, first)).isEqualTo(120);
	}

	/** Missing offsets as usual in transit schedules: the arrival falls back to the departure and vice versa. */
	@Test
	void missingArrivalOrDepartureOffsetFallsBackToTheOther() {
		TransitRouteStop first = f.createTransitRouteStopBuilder(s1).departureOffset(60).awaitDepartureTime(true).build();
		TransitRouteStop last = f.createTransitRouteStopBuilder(s2).arrivalOffset(900).build();
		TransitRoute route = route(first, last);

		assertThat(ScheduleTimes.arrivalOffset(first)).isEqualTo(60);
		assertThat(ScheduleTimes.departureOffset(last)).isEqualTo(900);
		assertThat(ScheduleTimes.earliestDepartureOffset(first).seconds()).isEqualTo(60);
		assertThat(ScheduleTimes.latestArrivalOffset(route, last)).isEqualTo(900);
		assertThat(ScheduleTimes.latestDepartureOffset(last)).isEqualTo(900);
	}

	/** On-demand stops after the last mandatory stop (open segment) do not change which stop is the last one. */
	@Test
	void lastMandatoryStopBeforeTheOpenSegmentIsTheLastStop() {
		TransitRouteStop last = f.createTransitRouteStopBuilder(s2).arrivalOffset(900).departureOffset(900)
				.latestDepartureOffset(1000).build();
		TransitRoute route = route(f.createTransitRouteStopBuilder(s1).arrivalOffset(0).departureOffset(0).build(), last,
				f.createTransitRouteStopBuilder(s1).onDemand(true).build());

		assertThat(ScheduleTimes.latestArrivalOffset(route, last)).isEqualTo(1000);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private TransitRouteStop first() {
		return f.createTransitRouteStopBuilder(s2).arrivalOffset(0).departureOffset(0).build();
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
