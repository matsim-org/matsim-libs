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

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.*;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Mandatory stops and segments of a flexible route, read from the on-demand flags of the route profile. */
class FlexRouteSpecTest {

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final TransitStopFacility m0 = facility("m0"), m1 = facility("m1"), m2 = facility("m2");
	private final TransitStopFacility o1 = facility("o1"), o2 = facility("o2"), o3 = facility("o3"), o4 = facility("o4");

	@Test
	void mandatoryStopsAndOneSegmentAfterEach_lastOneOpen() {
		FlexRouteSpec spec = FlexRouteSpec.of(route("r", mandatory(m0), onDemand(o1), mandatory(m1), onDemand(o2), onDemand(o3),
				mandatory(m2), onDemand(o4)));

		assertThat(spec.mandatoryStops()).extracting(TransitRouteStop::getStopFacility).containsExactly(m0, m1, m2);
		assertThat(spec.isMandatory(m1.getId())).isTrue();
		assertThat(spec.isMandatory(o1.getId())).isFalse();
		assertThat(spec.segments()).hasSize(3);
		assertThat(spec.segments()).extracting(Segment::isOpenEnd).containsExactly(false, false, true);
		assertThat(spec.segments()).extracting(Segment::hasOnDemandStops).containsExactly(true, true, true);
		assertThat(spec.hasOpenSegment()).isTrue();

		Segment second = spec.segmentsAllowing(o3.getId()).getFirst();
		assertThat(second.allows(o2.getId())).isTrue();
		assertThat(spec.start(second)).isEqualTo(m1);
		assertThat(spec.end(second)).isEqualTo(m2);

		// the open segment ends at the first mandatory stop of the chained departure (same route)
		Segment open = spec.segmentsAllowing(o4.getId()).getFirst();
		assertThat(spec.start(open)).isEqualTo(m2);
		assertThat(spec.end(open)).isEqualTo(m0);
	}

	@Test
	void stopOnTheRouteOnlyAsMandatoryIsInNoSegment() {
		FlexRouteSpec spec = FlexRouteSpec.of(route("r", mandatory(m0), mandatory(m1)));
		assertThat(spec.segmentsAllowing(m0.getId())).isEmpty();
		assertThat(spec.hasOnDemandStops()).isFalse();
		assertThat(spec.segments()).extracting(Segment::hasOnDemandStops).containsExactly(false, false);
		assertThat(spec.hasOpenSegment()).isFalse();
	}

	@Test
	void routeMustStartWithAMandatoryStop() {
		assertThatThrownBy(() -> FlexRouteSpec.of(route("r", onDemand(o1), mandatory(m0))))
				.hasMessageContaining("starts with on-demand stop o1");
	}

	@Test
	void routeNeedsAMandatoryStop() {
		assertThatThrownBy(() -> FlexRouteSpec.of(route("r"))).hasMessageContaining("no mandatory stop");
	}

	@Test
	void chainToAnotherRouteIsRejected() {
		TransitRoute r1 = route("r1", mandatory(m0), mandatory(m1));
		TransitRoute r2 = route("r2", mandatory(m1), mandatory(m0));
		Departure first = r1.getDepartures().values().iterator().next();
		first.setChainedDepartures(List.of(f.createChainedDeparture(Id.create("line", TransitLine.class),
				r2.getId(), r2.getDepartures().keySet().iterator().next())));
		TransitSchedule schedule = schedule(r1, r2);

		assertThatThrownBy(() -> FlexSchedule.of(schedule)).hasMessageContaining("is chained to route r2");
	}

	@Test
	void chainOnTheSameRouteIsAccepted() {
		TransitRoute r1 = route("r1", mandatory(m0), mandatory(m1), onDemand(o1));
		Departure second = f.createDeparture(Id.create("d2", Departure.class), 7200);
		r1.addDeparture(second);
		r1.getDepartures().get(Id.create("d", Departure.class)).setChainedDepartures(List.of(
				f.createChainedDeparture(Id.create("line", TransitLine.class), r1.getId(), second.getId())));
		FlexSchedule flexSchedule = FlexSchedule.of(schedule(r1));

		assertThat(flexSchedule.spec(r1).segments().getLast().allows(o1.getId())).isTrue();
	}

	@Test
	void mandatoryStopWithoutOffsetsIsRejected() {
		TransitRoute route = route("r1", mandatory(m0), f.createTransitRouteStopBuilder(m1).build());

		assertThatThrownBy(() -> FlexRouteSpec.of(route)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("m1").hasMessageContaining("neither an arrival nor a departure offset");
	}

	@Test
	void mandatoryStopWithoutLatestDepartureOffsetIsRejected() {
		TransitRoute route = route("r1", mandatory(m0), f.createTransitRouteStopBuilder(m1).arrivalOffset(900).departureOffset(900).build());

		assertThatThrownBy(() -> FlexRouteSpec.of(route)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("m1").hasMessageContaining("latestDepartureOffset");
	}

	/** As usual in transit schedules: no arrival offset at the first stop, no departure offset at the last one. */
	@Test
	void usualTransitOffsetsAreAccepted() {
		TransitRoute route = route("r1", f.createTransitRouteStopBuilder(m0).departureOffset(0).latestDepartureOffset(0).build(),
				f.createTransitRouteStopBuilder(m1).arrivalOffset(900).latestDepartureOffset(900).build());

		assertThat(FlexRouteSpec.of(route).mandatoryStops()).hasSize(2);
	}

	@Test
	void chainToAMissingDepartureIsRejected() {
		TransitRoute r1 = route("r1", mandatory(m0), mandatory(m1));
		chain(r1, "d", "nowhere");

		assertThatThrownBy(() -> FlexSchedule.of(schedule(r1))).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("nowhere").hasMessageContaining("not a departure of route r1");
	}

	/** A vehicle runs one departure after the other; a departure cannot continue as two. */
	@Test
	void departureWithTwoChainedDeparturesIsRejected() {
		TransitRoute r1 = route("r1", mandatory(m0), mandatory(m1));
		r1.addDeparture(f.createDeparture(Id.create("d2", Departure.class), 7200));
		r1.addDeparture(f.createDeparture(Id.create("d3", Departure.class), 10800));
		chain(r1, "d", "d2", "d3");

		assertThatThrownBy(() -> FlexSchedule.of(schedule(r1))).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("Departure d").hasMessageContaining("2 chained departures");
	}

	/** Otherwise the departure would be served twice, once in each chain. */
	@Test
	void departureChainedFromTwoDeparturesIsRejected() {
		TransitRoute r1 = route("r1", mandatory(m0), mandatory(m1));
		r1.addDeparture(f.createDeparture(Id.create("d2", Departure.class), 7200));
		r1.addDeparture(f.createDeparture(Id.create("d3", Departure.class), 10800));
		chain(r1, "d", "d3");
		chain(r1, "d2", "d3");

		assertThatThrownBy(() -> FlexSchedule.of(schedule(r1))).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("d3").hasMessageContaining("chained from more than one departure");
	}

	/** Also rules out cycles, which built endless chains. */
	@Test
	void chainedDepartureMustDepartLater() {
		TransitRoute r1 = route("r1", mandatory(m0), mandatory(m1));
		r1.addDeparture(f.createDeparture(Id.create("d2", Departure.class), 7200));
		chain(r1, "d", "d2");
		chain(r1, "d2", "d");

		assertThatThrownBy(() -> FlexSchedule.of(schedule(r1))).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("does not depart after");
	}

	/**
	 * A chained departure must not have to start before the previous one may leave its last mandatory stop: with awaitDeparture
	 * there the vehicle waits for that time. Here the last mandatory stop opens a segment.
	 */
	@Test
	void chainedDepartureBeforeTheAwaitedEndOfTheServiceIsRejected() {
		TransitRoute r1 = route("r1", stop(m0, 0, 0, 300), awaiting(m1, 900, 1200), onDemand(o1));
		r1.addDeparture(f.createDeparture(Id.create("d2", Departure.class), 3600 + 500));
		chain(r1, "d", "d2");

		assertThatThrownBy(() -> FlexSchedule.of(schedule(r1))).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("Mandatory stop m0 of departure d2").hasMessageContaining("holds the vehicle until 4500");
	}

	/** An awaitDeparture holds the vehicle at later stops too: here m2 cannot be reached by its latest arrival 0. */
	@Test
	void awaitDepartureAtAnEarlierStopThatMakesALaterOneUnreachableIsRejected() {
		TransitRoute route = route("r1", awaiting(m0, 1, 1), stop(m1, 1, 0, 1),
				f.createTransitRouteStopBuilder(m2).departureOffset(0).latestDepartureOffset(1).build(), onDemand(o1));

		assertThatThrownBy(() -> FlexRouteSpec.of(route)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("Mandatory stop m2").hasMessageContaining("awaitDeparture at m0 holds the vehicle until 1");
	}

	/** Not only the last mandatory stop: an awaitDeparture before it delays the end of the service, and so the chained one. */
	@Test
	void chainedDepartureAfterAnAwaitedStopBeforeTheLastIsRejected() {
		TransitRoute r1 = route("r1", stop(m0, 0, 0, 300), awaiting(m1, 900, 1200), stop(m2, 1000, 1000, 1300));
		r1.addDeparture(f.createDeparture(Id.create("d2", Departure.class), 3600 + 500));
		chain(r1, "d", "d2");

		assertThatThrownBy(() -> FlexSchedule.of(schedule(r1))).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("Mandatory stop m0 of departure d2").hasMessageContaining("holds the vehicle until 4500");
	}

	/** Starting at the latest departure of the next one right when the previous one may leave is fine. */
	@Test
	void chainedDepartureRightAtTheAwaitedEndOfTheServiceIsAccepted() {
		TransitRoute r1 = route("r1", stop(m0, 0, 0, 300), awaiting(m1, 900, 1200), onDemand(o1));
		r1.addDeparture(f.createDeparture(Id.create("d2", Departure.class), 3600 + 600));
		chain(r1, "d", "d2");

		assertThat(FlexSchedule.of(schedule(r1)).spec(r1).mandatoryStops()).hasSize(2);
	}

	/** Without awaitDeparture the vehicle may reach the last stop before its planned arrival: a tight chain is not rejected. */
	@Test
	void tightChainWithoutAwaitDepartureIsAccepted() {
		TransitRoute r1 = route("r1", mandatory(m0), stop(m1, 900, 900, 1200));
		r1.addDeparture(f.createDeparture(Id.create("d2", Departure.class), 3600 + 600));
		chain(r1, "d", "d2");

		assertThat(FlexSchedule.of(schedule(r1)).spec(r1).mandatoryStops()).hasSize(2);
	}

	/** Already rejected by the transit schedule (its route stop builder, also used by the reader), so not checked again here. */
	@Test
	void mandatoryStopWithLatestDepartureBeforeItsDepartureIsRejectedByTheTransitSchedule() {
		assertThatThrownBy(() -> stop(m1, 900, 900, 600)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("latestDepartureOffset");
	}

	@Test
	void mandatoryStopReachedBeforeThePreviousIsLeftIsRejected() {
		TransitRoute route = route("r1", mandatory(m0), stop(m1, 900, 900, 900), stop(m2, 600, 600, 900));

		assertThatThrownBy(() -> FlexRouteSpec.of(route)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("m2").hasMessageContaining("before the departure from m1");
	}

	@Test
	void decreasingLatestDeparturesAreRejected() {
		TransitRoute route = route("r1", mandatory(m0), stop(m1, 900, 900, 1200), stop(m2, 1000, 1000, 1100));

		assertThatThrownBy(() -> FlexRouteSpec.of(route)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("m2").hasMessageContaining("latest departures must not decrease");
	}

	/** The arrival offset is the latest arrival: it may follow the timetable departure, not the latest departure. */
	@Test
	void latestArrivalAfterTheLatestDepartureIsRejected() {
		assertThat(FlexRouteSpec.of(route("r1", mandatory(m0), stop(m1, 1000, 900, 1200), stop(m2, 1400, 1400, 1400)))
				.mandatoryStops()).hasSize(3);

		TransitRoute route = route("r2", mandatory(m0), stop(m1, 1300, 900, 1200), stop(m2, 1400, 1400, 1400));
		assertThatThrownBy(() -> FlexRouteSpec.of(route)).isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("m1").hasMessageContaining("after its latest departure");
	}

	/** A facility served twice as a mandatory stop (e.g. a figure-eight) is fine. */
	@Test
	void facilityTwiceAsMandatoryStopIsAccepted() {
		TransitRoute route = route("r1", mandatory(m0), stop(m1, 300, 300, 300), stop(m0, 600, 600, 600));

		assertThat(FlexRouteSpec.of(route).mandatoryStops()).hasSize(3);
	}

	/**
	 * Mandatory at one position and on-demand at another (the start of a loop, passed again on the way back): the stop is
	 * mandatory only and in no segment; an open segment made of such stops only is empty.
	 */
	@Test
	void facilityBothMandatoryAndOnDemandIsMandatoryOnly() {
		TransitRoute r1 = route("r1", mandatory(m0), onDemand(o1), stop(m1, 600, 600, 600), onDemand(m0));

		FlexRouteSpec spec = FlexSchedule.of(schedule(r1)).spec(r1);
		assertThat(spec.isMandatory(m0.getId())).isTrue();
		assertThat(spec.segmentsAllowing(m0.getId())).isEmpty();
		assertThat(spec.segmentsAllowing(o1.getId())).hasSize(1);
		assertThat(spec.mandatoryAndOnDemand()).containsExactly(m0.getId());
		assertThat(spec.hasOpenSegment()).isFalse();
	}

	@Test
	void stopsOnlyOnDemandOrOnlyMandatory_noneIsBoth() {
		FlexRouteSpec spec = FlexRouteSpec.of(route("r1", mandatory(m0), onDemand(o1), stop(m1, 600, 600, 600)));

		assertThat(spec.mandatoryAndOnDemand()).isEmpty();
		assertThat(spec.segmentsAllowing(o1.getId())).hasSize(1);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private TransitRouteStop awaiting(TransitStopFacility facility, double departure, double latestDeparture) {
		return f.createTransitRouteStopBuilder(facility).arrivalOffset(departure).departureOffset(departure)
				.latestDepartureOffset(latestDeparture).awaitDepartureTime(true).build();
	}

	private TransitRouteStop stop(TransitStopFacility facility, double arrival, double departure, double latestDeparture) {
		return f.createTransitRouteStopBuilder(facility).arrivalOffset(arrival).departureOffset(departure)
				.latestDepartureOffset(latestDeparture).build();
	}

	private TransitStopFacility facility(String id) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), null, false);
		facility.setLinkId(Id.create(id, Link.class));
		return facility;
	}

	private void chain(TransitRoute route, String from, String... to) {
		route.getDepartures().get(Id.create(from, Departure.class)).setChainedDepartures(java.util.Arrays.stream(to)
				.map(id -> f.createChainedDeparture(Id.create("line", TransitLine.class), route.getId(), Id.create(id, Departure.class)))
				.toList());
	}

	private TransitRouteStop mandatory(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
	}

	private TransitRouteStop onDemand(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).onDemand(true).build();
	}

	private TransitRoute route(String id, TransitRouteStop... stops) {
		TransitRoute route = f.createTransitRoute(Id.create(id, TransitRoute.class), null, List.of(stops), "flex");
		route.addDeparture(f.createDeparture(Id.create(id.equals("r2") ? "d_r2" : "d", Departure.class), 3600));
		return route;
	}

	private TransitSchedule schedule(TransitRoute... routes) {
		TransitSchedule schedule = f.createTransitSchedule();
		for (TransitStopFacility facility : List.of(m0, m1, m2, o1, o2, o3, o4)) {
			schedule.addStopFacility(facility);
		}
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		for (TransitRoute route : routes) {
			line.addRoute(route);
		}
		schedule.addTransitLine(line);
		return schedule;
	}
}
