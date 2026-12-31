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

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.TransitScheduleFactoryImpl;
import org.matsim.pt.transitSchedule.api.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Properties of {@link FlexRouteSpec} and {@link FlexSchedule} over a large input space: exhaustively over small routes, and over
 * seeded random chains. Each property is stated independently of the implementation; the field roles come from
 * {@link ScheduleTimes}. A failure names the input (exhaustive) or the seed (random), so it can be replayed.
 */
class FlexSchedulePropertiesTest {

	private static final double NEVER = Double.NEGATIVE_INFINITY;

	private final TransitScheduleFactory f = new TransitScheduleFactoryImpl();
	private final List<TransitStopFacility> facilities = List.of(facility("a"), facility("b"), facility("c"));
	private final TransitStopFacility trailing = facility("o");

	// --- structure: every route profile over three facilities, each position mandatory or on-demand -----------------

	/**
	 * Mandatory stops, segments and the mandatory-over-on-demand precedence, against a direct reading of the profile: a route
	 * is accepted iff it starts with a mandatory stop; segment k allows exactly the facilities listed on-demand between mandatory
	 * stop k and the next one that are mandatory nowhere on the route.
	 */
	@ParameterizedTest(name = "{0} stops")
	@ValueSource(ints = {1, 2, 3, 4, 5, 6})
	void segmentsFollowTheRouteProfile(int length) {
		int choices = 2 * facilities.size();
		int combinations = (int) Math.pow(choices, length);
		int accepted = 0;
		for (int code = 0; code < combinations; code++) {
			List<TransitRouteStop> stops = new ArrayList<>();
			for (int i = 0, c = code; i < length; i++, c /= choices) {
				TransitStopFacility facility = facilities.get(c % choices / 2);
				stops.add(c % 2 == 0 ? fixed(facility) : onDemand(facility));
			}
			TransitRoute route = route(stops);
			String input = describe(stops);
			if (stops.getFirst().isOnDemand()) {
				assertRejected(() -> FlexRouteSpec.of(route), input);
				continue;
			}
			assertStructure(FlexRouteSpec.of(route), stops, input);
			accepted++;
		}
		assertThat(accepted).as("accepted routes (property not vacuous)").isPositive();
	}

	private void assertStructure(FlexRouteSpec spec, List<TransitRouteStop> stops, String input) {
		List<TransitRouteStop> mandatory = stops.stream().filter(stop -> !stop.isOnDemand()).toList();
		Set<Id<TransitStopFacility>> mandatoryIds = new HashSet<>();
		Set<Id<TransitStopFacility>> onDemandIds = new HashSet<>();
		stops.forEach(stop -> (stop.isOnDemand() ? onDemandIds : mandatoryIds).add(stop.getStopFacility().getId()));

		assertThat(spec.mandatoryStops()).as(input).containsExactlyElementsOf(mandatory);
		for (TransitRouteStop stop : stops) {
			assertThat(spec.mandatoryIndexOf(stop)).as(input).isEqualTo(stop.isOnDemand() ? -1 : indexOf(mandatory, stop));
		}
		assertThat(spec.segments()).as(input).hasSize(mandatory.size());

		for (int k = 0; k < mandatory.size(); k++) {
			Segment segment = spec.segments().get(k);
			assertThat(segment.fromIndex()).as(input).isEqualTo(k);
			assertThat(segment.isOpenEnd()).as(input).isEqualTo(k == mandatory.size() - 1);
			assertThat(spec.start(segment)).as(input).isEqualTo(mandatory.get(k).getStopFacility());
			assertThat(spec.end(segment)).as(input)
					.isEqualTo(mandatory.get(segment.isOpenEnd() ? 0 : k + 1).getStopFacility());

			Set<Id<TransitStopFacility>> expected = onDemandBetween(stops, mandatory, k);
			expected.removeAll(mandatoryIds);
			for (TransitStopFacility facility : facilities) {
				assertThat(segment.allows(facility.getId())).as(input + ", segment " + k + " allows " + facility.getId())
						.isEqualTo(expected.contains(facility.getId()));
			}
			assertThat(segment.hasOnDemandStops()).as(input).isEqualTo(!expected.isEmpty());
		}

		Set<Id<TransitStopFacility>> both = new HashSet<>(mandatoryIds);
		both.retainAll(onDemandIds);
		assertThat(spec.mandatoryAndOnDemand()).as(input).containsExactlyInAnyOrderElementsOf(both);
		for (TransitStopFacility facility : facilities) {
			assertThat(spec.isMandatory(facility.getId())).as(input).isEqualTo(mandatoryIds.contains(facility.getId()));
		}
		assertThat(spec.hasOpenSegment()).as(input).isEqualTo(spec.segments().getLast().hasOnDemandStops());
		assertThat(spec.hasOnDemandStops()).as(input).isEqualTo(spec.segments().stream().anyMatch(Segment::hasOnDemandStops));
	}

	// --- times: every timing of three mandatory stops on a small grid ------------------------------------------------

	/**
	 * An accepted route can be run by a vehicle that needs no time to drive: there are actual arrival and departure times at the
	 * mandatory stops within their windows. The read-time checks may be stricter than this (schedule rules), never weaker.
	 * {@code trailing}: the last mandatory stop is followed by an on-demand stop, so it is not the last stop of the route.
	 */
	@ParameterizedTest(name = "trailing on-demand stop: {0}")
	@ValueSource(booleans = {false, true})
	void acceptedRoutesAreFeasibleWithoutDriveTime(boolean trailingOnDemand) {
		List<List<TransitRouteStop>> variants = facilities.stream().map(this::timingVariants).toList();
		int accepted = 0;
		for (TransitRouteStop s0 : variants.get(0)) {
			for (TransitRouteStop s1 : variants.get(1)) {
				for (TransitRouteStop s2 : variants.get(2)) {
					List<TransitRouteStop> stops = new ArrayList<>(List.of(s0, s1, s2));
					if (trailingOnDemand) {
						stops.add(onDemand(trailing));
					}
					TransitRoute route = route(stops);
					FlexRouteSpec spec;
					try {
						spec = FlexRouteSpec.of(route);
					} catch (IllegalArgumentException rejected) {
						continue;
					}
					accepted++;
					if (finishWithoutDriveTime(route, spec, 0, NEVER).isEmpty()) {
						fail("Accepted, but infeasible even without drive time: " + describe(stops));
					}
				}
			}
		}
		assertThat(accepted).as("accepted routes (property not vacuous)").isPositive();
	}

	/** Arrival (or none), departure, latest departure on the grid {0, 1, 2}, with and without awaitDeparture. */
	private List<TransitRouteStop> timingVariants(TransitStopFacility facility) {
		List<TransitRouteStop> variants = new ArrayList<>();
		for (int arrival = -1; arrival <= 2; arrival++) {
			for (int departure = 0; departure <= 2; departure++) {
				for (int latest = departure; latest <= 2; latest++) {
					for (boolean await : new boolean[]{false, true}) {
						TransitRouteStop.Builder<?> builder = f.createTransitRouteStopBuilder(facility).departureOffset(departure)
								.latestDepartureOffset(latest).awaitDepartureTime(await);
						if (arrival >= 0) {
							builder.arrivalOffset(arrival);
						}
						variants.add(builder.build());
					}
				}
			}
		}
		return variants;
	}

	// --- chains: seeded random routes and departure chains ----------------------------------------------------------

	static IntStream seeds() {
		return IntStream.range(0, 500);
	}

	/**
	 * An accepted chain can be run by one vehicle that needs no time to drive: it finishes each departure within its windows and
	 * reaches the first stop of the next departure before that one's latest departure. Replay a failure with its seed.
	 */
	@ParameterizedTest(name = "seed {0}")
	@MethodSource("seeds")
	void acceptedChainsAreFeasibleWithoutDriveTime(int seed) {
		Random random = new Random(seed);
		List<TransitRouteStop> stops = new ArrayList<>();
		int mandatoryCount = 2 + random.nextInt(3);
		for (int k = 0; k < mandatoryCount; k++) {
			stops.add(randomTiming(random, facilities.get(k % facilities.size()), 60 * k));
			if (random.nextBoolean()) {
				stops.add(onDemand(trailing));
			}
		}
		TransitRoute route = route(stops);
		List<Departure> chain = new ArrayList<>(route.getDepartures().values());
		double time = chain.getFirst().getDepartureTime();
		int departureCount = 2 + random.nextInt(3);
		for (int d = 1; d < departureCount; d++) {
			time += 60 * (1 + random.nextInt(10));
			Departure next = f.createDeparture(Id.create("d" + d, Departure.class), time);
			route.addDeparture(next);
			chain.getLast().setChainedDepartures(List.of(f.createChainedDeparture(Id.create("line", TransitLine.class),
					route.getId(), next.getId())));
			chain.add(next);
		}

		FlexRouteSpec spec;
		try {
			spec = FlexSchedule.of(schedule(route)).spec(route);
		} catch (IllegalArgumentException rejected) {
			return;
		}
		double ready = NEVER;
		for (Departure departure : chain) {
			OptionalDouble finished = finishWithoutDriveTime(route, spec, departure.getDepartureTime(), ready);
			if (finished.isEmpty()) {
				fail("seed " + seed + ": accepted, but departure " + departure.getId() + " of the chain is infeasible even without"
						+ " drive time; route " + describe(stops) + ", departures "
						+ chain.stream().map(d -> d.getId() + "@" + d.getDepartureTime()).toList());
			}
			ready = finished.getAsDouble();
		}
	}

	/** Offsets around {@code base} in minutes; the latest departure is never before the planned one (the builder forbids it). */
	private TransitRouteStop randomTiming(Random random, TransitStopFacility facility, int base) {
		int departure = base + 60 * random.nextInt(5);
		TransitRouteStop.Builder<?> builder = f.createTransitRouteStopBuilder(facility).departureOffset(departure)
				.latestDepartureOffset(departure + 60 * random.nextInt(5)).awaitDepartureTime(random.nextBoolean());
		if (random.nextBoolean()) {
			builder.arrivalOffset(base + 60 * random.nextInt(8));
		}
		return builder.build();
	}

	// --- oracle -------------------------------------------------------------------------------------------------------

	/**
	 * Runs one departure with zero drive time, as early as allowed: the vehicle is at each mandatory stop as soon as it left the
	 * previous one (at the first stop, when it is {@code ready}), and leaves at once or, with awaitDeparture, at the departure
	 * offset. Earliest is optimal, as every window has an upper bound only. Returns when it leaves the last mandatory stop
	 * ({@link #NEVER} if no stop holds it), or empty if a latest arrival or latest departure is missed. Not {@link OptionalTime}:
	 * it uses negative infinity as its undefined marker, so it cannot hold {@link #NEVER}.
	 */
	private static OptionalDouble finishWithoutDriveTime(TransitRoute route, FlexRouteSpec spec, double departureTime,
														 double ready) {
		double at = ready;
		for (TransitRouteStop stop : spec.mandatoryStops()) {
			if (at > departureTime + ScheduleTimes.latestArrivalOffset(route, stop)) {
				return OptionalDouble.empty();
			}
			OptionalTime earliest = ScheduleTimes.earliestDepartureOffset(stop);
			double leave = earliest.isDefined() ? Math.max(at, departureTime + earliest.seconds()) : at;
			if (leave > departureTime + ScheduleTimes.latestDepartureOffset(stop)) {
				return OptionalDouble.empty();
			}
			at = leave;
		}
		return OptionalDouble.of(at);
	}

	// --- helpers ------------------------------------------------------------------------------------------------------

	private static Set<Id<TransitStopFacility>> onDemandBetween(List<TransitRouteStop> stops, List<TransitRouteStop> mandatory, int k) {
		int from = indexOf(stops, mandatory.get(k));
		int to = k + 1 < mandatory.size() ? indexOf(stops, mandatory.get(k + 1)) : stops.size();
		Set<Id<TransitStopFacility>> ids = new HashSet<>();
		stops.subList(from + 1, to).forEach(stop -> ids.add(stop.getStopFacility().getId()));
		return ids;
	}

	/** Position by identity: the same facility may appear at several positions. */
	private static int indexOf(List<TransitRouteStop> stops, TransitRouteStop stop) {
		for (int i = 0; i < stops.size(); i++) {
			if (stops.get(i) == stop) {
				return i;
			}
		}
		return -1;
	}

	private static void assertRejected(Runnable build, String input) {
		try {
			build.run();
		} catch (IllegalArgumentException expected) {
			return;
		}
		fail("Expected a rejection: " + input);
	}

	private static String describe(List<TransitRouteStop> stops) {
		return stops.stream().map(stop -> stop.isOnDemand() ? stop.getStopFacility().getId() + "(onDemand)"
				: stop.getStopFacility().getId() + "(arr " + time(stop.getArrivalOffset()) + ", dep " + time(stop.getDepartureOffset())
				+ ", latest " + time(stop.getLatestDepartureOffset()) + (stop.isAwaitDepartureTime() ? ", await" : "") + ")").toList()
				.toString();
	}

	private static String time(OptionalTime time) {
		return time.isDefined() ? String.valueOf((int) time.seconds()) : "-";
	}

	private TransitRouteStop fixed(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).arrivalOffset(0).departureOffset(0).latestDepartureOffset(0).build();
	}

	private TransitRouteStop onDemand(TransitStopFacility facility) {
		return f.createTransitRouteStopBuilder(facility).onDemand(true).build();
	}

	private TransitStopFacility facility(String id) {
		TransitStopFacility facility = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), null, false);
		facility.setLinkId(Id.create(id, Link.class));
		return facility;
	}

	private TransitRoute route(List<TransitRouteStop> stops) {
		TransitRoute route = f.createTransitRoute(Id.create("r", TransitRoute.class), null, stops, "flex");
		route.addDeparture(f.createDeparture(Id.create("d0", Departure.class), 3600));
		return route;
	}

	private TransitSchedule schedule(TransitRoute route) {
		TransitSchedule schedule = f.createTransitSchedule();
		facilities.forEach(schedule::addStopFacility);
		schedule.addStopFacility(trailing);
		TransitLine line = f.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}
}
