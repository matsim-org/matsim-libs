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
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.ArrayList;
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

	private FlexRouteSpec(TransitRoute route, List<TransitRouteStop> mandatoryStops, List<Segment> segments) {
		this.route = route;
		this.mandatoryStops = List.copyOf(mandatoryStops);
		this.segments = List.copyOf(segments);
		Set<Id<TransitStopFacility>> ids = new LinkedHashSet<>();
		mandatoryStops.forEach(stop -> ids.add(stop.getStopFacility().getId()));
		this.mandatoryStopIds = Set.copyOf(ids);
	}

	/**
	 * @throws IllegalArgumentException if the route does not start with a mandatory stop, a mandatory stop has neither an
	 *                                  arrival nor a departure offset, or no latest departure offset, a mandatory stop is reached
	 *                                  before the previous one is left (by their offsets). A latest departure before the
	 *                                  departure offset is already rejected by the transit schedule.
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
		for (int k = 1; k < mandatory.size(); k++) {
			TransitRouteStop previous = mandatory.get(k - 1);
			TransitRouteStop stop = mandatory.get(k);
			if (ScheduleTimes.arrivalOffset(stop) < ScheduleTimes.departureOffset(previous)) {
				throw new IllegalArgumentException("Mandatory stop " + stop.getStopFacility().getId() + " of route " + route.getId()
					+ " is reached at offset " + ScheduleTimes.arrivalOffset(stop) + " s, before the departure from "
					+ previous.getStopFacility().getId() + " at " + ScheduleTimes.departureOffset(previous)
					+ " s; offsets must not decrease along the mandatory stops");
			}
		}

		List<Segment> segments = new ArrayList<>();
		for (int k = 0; k < mandatory.size(); k++) {
			segments.add(new StopSetSegment(k, k == mandatory.size() - 1, onDemandByMandatory.get(k)));
		}
		return new FlexRouteSpec(route, mandatory, segments);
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

	/**
	 * Whether the stop is a mandatory stop of the route, at any position. A stop that is mandatory at one position and on-demand
	 * at another (e.g. the start of a loop, passed again on the way back) counts as mandatory everywhere: passengers board and
	 * alight there only into a stop the vehicle makes anyway, its on-demand positions add no stop ({@link SegmentFilter}).
	 */
	public boolean isMandatory(Id<TransitStopFacility> stopId) {
		return mandatoryStopIds.contains(stopId);
	}

	/** The stops that are mandatory at one position and on-demand at another; they count as mandatory ({@link #isMandatory}). */
	public Set<Id<TransitStopFacility>> mandatoryAndOnDemand() {
		Set<Id<TransitStopFacility>> both = new LinkedHashSet<>();
		segments.forEach(segment -> mandatoryStopIds.stream().filter(segment::allows).forEach(both::add));
		return both;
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
