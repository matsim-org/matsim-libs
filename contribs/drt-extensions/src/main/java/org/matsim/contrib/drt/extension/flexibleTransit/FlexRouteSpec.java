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

import org.matsim.api.core.v01.Id;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * How a flexible line runs one transit route. The route profile lists the mandatory stops ({@code onDemand=false}), which the
 * vehicle serves at their schedule times, and after each of them the on-demand stops ({@code onDemand=true}) of the segment it
 * opens. On-demand stops after the last mandatory stop form the open segment up to the first mandatory stop of the chained
 * departure. Offsets of on-demand stops are planning times only, not limits.
 */
public final class FlexRouteSpec {

	private final TransitRoute route;
	private final List<TransitRouteStop> mandatoryStops;
	private final Set<Id<TransitStopFacility>> mandatoryStopIds;
	/** segments.get(k) follows mandatory stop k; the last one is the open segment. */
	private final List<Segment> segments;
	/** Stops listed as on-demand at some position but mandatory at another; they are in no segment. */
	private final Set<Id<TransitStopFacility>> mandatoryAndOnDemand;

	private FlexRouteSpec(TransitRoute route, List<TransitRouteStop> mandatoryStops, Set<Id<TransitStopFacility>> mandatoryStopIds,
						  List<Segment> segments, Set<Id<TransitStopFacility>> mandatoryAndOnDemand) {
		this.route = route;
		this.mandatoryStops = List.copyOf(mandatoryStops);
		this.mandatoryStopIds = Set.copyOf(mandatoryStopIds);
		this.segments = List.copyOf(segments);
		this.mandatoryAndOnDemand = Collections.unmodifiableSet(new LinkedHashSet<>(mandatoryAndOnDemand));
	}

	/**
	 * A stop listed as on-demand at one position and as mandatory at another (e.g. the start of a loop, passed again on the way
	 * back) is mandatory only: it is left out of the segments ({@link #mandatoryAndOnDemand()}).
	 *
	 * @throws IllegalArgumentException if the route does not start with a mandatory stop; if a mandatory stop has neither an
	 *                                  arrival nor a departure offset, no latest departure offset, or a latest arrival (its arrival
	 *                                  offset) after its latest departure; or if along the mandatory stops a stop is reached before the previous one
	 *                                  is left or the latest departure decreases (all by the offsets); or if a mandatory stop
	 *                                  cannot be reached by its latest arrival even without drive time, as an awaitDeparture at
	 *                                  an earlier stop holds the vehicle ({@link #earliestEnd}). A latest departure before
	 *                                  the departure offset is already rejected by the transit schedule.
	 */
	public static FlexRouteSpec of(TransitRoute route) {
		List<TransitRouteStop> mandatory = new ArrayList<>();
		List<Set<Id<TransitStopFacility>>> onDemandByMandatory = new ArrayList<>();
		for (TransitRouteStop stop : route.getStops()) {
			if (stop.isOnDemand()) {
				if (mandatory.isEmpty()) {
					throw new IllegalArgumentException("Route " + route.getId() + " starts with on-demand stop "
						+ stop.getStopFacility().getId() + "; a flexible route must start with a mandatory stop");
				}
				onDemandByMandatory.getLast().add(stop.getStopFacility().getId());
			} else {
				if (stop.getArrivalOffset().isUndefined() && stop.getDepartureOffset().isUndefined()) {
					throw new IllegalArgumentException("Mandatory stop " + stop.getStopFacility().getId() + " of route " + route.getId()
						+ " has neither an arrival nor a departure offset");
				}
				if (stop.getLatestDepartureOffset().isUndefined()) {
					throw new IllegalArgumentException("Mandatory stop " + stop.getStopFacility().getId() + " of route " + route.getId()
						+ " has no latestDepartureOffset; flexible transit needs the latest departure at every mandatory stop"
						+ " (at the last stop of the route, the latest arrival)");
				}
				mandatory.add(stop);
				onDemandByMandatory.add(new LinkedHashSet<>());
			}
		}
		if (mandatory.isEmpty()) {
			throw new IllegalArgumentException("Route " + route.getId() + " has no mandatory stop");
		}
		for (int k = 0; k < mandatory.size(); k++) {
			TransitRouteStop stop = mandatory.get(k);
			// the arrival offset is the latest arrival (ScheduleTimes), so it may lie after the departure offset (the timetable
			// time), but not after the latest departure
			if (ScheduleTimes.latestArrivalOffset(route, stop) > ScheduleTimes.latestDepartureOffset(stop)) {
				throw new IllegalArgumentException("Mandatory stop " + stop.getStopFacility().getId() + " of route " + route.getId()
					+ " has its latest arrival (arrival offset) " + ScheduleTimes.latestArrivalOffset(route, stop)
					+ " s after its latest departure " + ScheduleTimes.latestDepartureOffset(stop) + " s");
			}
			if (k == 0) {
				continue;
			}
			TransitRouteStop previous = mandatory.get(k - 1);
			if (ScheduleTimes.arrivalOffset(stop) < ScheduleTimes.departureOffset(previous)) {
				throw new IllegalArgumentException("Mandatory stop " + stop.getStopFacility().getId() + " of route " + route.getId()
					+ " is reached at offset " + ScheduleTimes.arrivalOffset(stop) + " s, before the departure from "
					+ previous.getStopFacility().getId() + " at " + ScheduleTimes.departureOffset(previous)
					+ " s; offsets must not decrease along the mandatory stops");
			}
			if (ScheduleTimes.latestDepartureOffset(stop) < ScheduleTimes.latestDepartureOffset(previous)) {
				throw new IllegalArgumentException("Mandatory stop " + stop.getStopFacility().getId() + " of route " + route.getId()
					+ " has the latest departure offset " + ScheduleTimes.latestDepartureOffset(stop) + " s, before the one of "
					+ previous.getStopFacility().getId() + " (" + ScheduleTimes.latestDepartureOffset(previous)
					+ " s); latest departures must not decrease along the mandatory stops");
			}
		}
		earliestEnd(route, mandatory, 0, OptionalTime.undefined(), "route " + route.getId());

		Set<Id<TransitStopFacility>> mandatoryIds = new LinkedHashSet<>();
		mandatory.forEach(stop -> mandatoryIds.add(stop.getStopFacility().getId()));
		Set<Id<TransitStopFacility>> mandatoryAndOnDemand = new LinkedHashSet<>();
		for (Set<Id<TransitStopFacility>> onDemand : onDemandByMandatory) {
			onDemand.stream().filter(mandatoryIds::contains).forEach(mandatoryAndOnDemand::add);
			onDemand.removeAll(mandatoryIds);
		}

		List<Segment> segments = new ArrayList<>();
		for (int k = 0; k < mandatory.size(); k++) {
			segments.add(new StopSetSegment(k, k == mandatory.size() - 1, onDemandByMandatory.get(k)));
		}
		return new FlexRouteSpec(route, mandatory, mandatoryIds, segments, mandatoryAndOnDemand);
	}

	/**
	 * When the vehicle may leave the last mandatory stop at the earliest if it needs no time to drive: it is at each mandatory stop
	 * as soon as it left the previous one, and leaves at once or, with awaitDeparture, not before the departure offset. A wait
	 * imposed by an earlier stop thus carries on to the later ones.
	 *
	 * @param departureTime the departure of the service
	 * @param ready         when the vehicle may be at the first stop at the earliest (the end of the previous departure of its
	 *                      chain); undefined if at any time
	 * @param service       names the service in the error message
	 * @return undefined if no stop holds the vehicle
	 * @throws IllegalArgumentException if even so the vehicle misses a latest arrival
	 */
	OptionalTime earliestEnd(double departureTime, OptionalTime ready, String service) {
		return earliestEnd(route, mandatoryStops, departureTime, ready, service);
	}

	private static OptionalTime earliestEnd(TransitRoute route, List<TransitRouteStop> mandatory, double departureTime,
											OptionalTime ready, String service) {
		OptionalTime leave = ready;
		String heldBy = "the previous departure of the chain";
		for (TransitRouteStop stop : mandatory) {
			double latestArrival = departureTime + ScheduleTimes.latestArrivalOffset(route, stop);
			if (leave.isDefined() && leave.seconds() > latestArrival) {
				throw new IllegalArgumentException("Mandatory stop " + stop.getStopFacility().getId() + " of " + service
					+ " cannot be reached by its latest arrival " + latestArrival + " s, even without drive time: " + heldBy
					+ " holds the vehicle until " + leave.seconds() + " s");
			}
			OptionalTime earliest = ScheduleTimes.earliestDepartureOffset(stop);
			if (earliest.isDefined() && (leave.isUndefined() || departureTime + earliest.seconds() > leave.seconds())) {
				leave = OptionalTime.defined(departureTime + earliest.seconds());
				heldBy = "awaitDeparture at " + stop.getStopFacility().getId();
			}
		}
		return leave;
	}

	public TransitRoute route() {
		return route;
	}

	/** The mandatory stops in route order; the stops the vehicle serves as fixed stops. */
	public List<TransitRouteStop> mandatoryStops() {
		return mandatoryStops;
	}

	/**
	 * Position of a mandatory stop in {@link #mandatoryStops()}, or -1 if it is none of them. Compares the route stop itself, not
	 * its facility, so that a facility served twice on the route (e.g. a figure-eight) gives the right position.
	 */
	public int mandatoryIndexOf(TransitRouteStop stop) {
		for (int k = 0; k < mandatoryStops.size(); k++) {
			if (mandatoryStops.get(k) == stop) {
				return k;
			}
		}
		return -1;
	}

	/** Whether the stop is a mandatory stop of the route, at any position. */
	public boolean isMandatory(Id<TransitStopFacility> stopId) {
		return mandatoryStopIds.contains(stopId);
	}

	/**
	 * The stops listed as on-demand at one position and as mandatory at another. They are mandatory only and in no segment,
	 * so their on-demand positions add no stop.
	 */
	public Set<Id<TransitStopFacility>> mandatoryAndOnDemand() {
		return mandatoryAndOnDemand;
	}

	/** One segment after each mandatory stop, in route order; the last one is open. */
	public List<Segment> segments() {
		return segments;
	}

	public List<Segment> segmentsAllowing(Id<TransitStopFacility> stopId) {
		return segments.stream().filter(segment -> segment.allows(stopId)).toList();
	}

	/** The mandatory stop that opens the segment. */
	public TransitStopFacility start(Segment segment) {
		return mandatoryStops.get(segment.fromIndex()).getStopFacility();
	}

	/**
	 * The mandatory stop that closes the segment. For the open segment, the first mandatory stop of the chained departure, which
	 * runs the same route (chains do not change the route, see {@link FlexSchedule}).
	 */
	public TransitStopFacility end(Segment segment) {
		return segment.isOpenEnd() ? mandatoryStops.getFirst().getStopFacility()
			: mandatoryStops.get(segment.fromIndex() + 1).getStopFacility();
	}

	public boolean hasOnDemandStops() {
		return segments.stream().anyMatch(Segment::hasOnDemandStops);
	}

	boolean hasOpenSegment() {
		return segments.getLast().hasOnDemandStops();
	}
}
