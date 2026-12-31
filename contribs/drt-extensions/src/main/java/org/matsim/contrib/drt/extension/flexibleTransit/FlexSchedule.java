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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.ChainedDeparture;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/** The {@link FlexRouteSpec} of every route of a line schedule, built and validated once when the schedule is read. */
final class FlexSchedule {

	private static final Logger log = LogManager.getLogger(FlexSchedule.class);

	private final Map<TransitRoute, FlexRouteSpec> specs;

	private FlexSchedule(Map<TransitRoute, FlexRouteSpec> specs) {
		this.specs = specs;
	}

	/**
	 * @throws IllegalArgumentException if a route does not start with a mandatory stop, or a chain is not a simple sequence of
	 *                                  later departures of the same route: chained to another route, to a missing departure, to
	 *                                  more than one departure, from more than one departure, to a departure that is not later,
	 *                                  or if one vehicle cannot run the chain within its latest arrivals even without drive time,
	 *                                  as awaitDeparture holds it ({@link FlexRouteSpec#earliestEnd}; the drive times are not known
	 *                                  here)
	 */
	public static FlexSchedule of(TransitSchedule schedule) {
		Map<TransitRoute, FlexRouteSpec> specs = new IdentityHashMap<>();
		Set<Id<TransitStopFacility>> usedStops = new HashSet<>();
		for (TransitLine line : schedule.getTransitLines().values()) {
			for (TransitRoute route : line.getRoutes().values()) {
				FlexRouteSpec spec = FlexRouteSpec.of(route);
				specs.put(route, spec);
				if (!spec.mandatoryAndOnDemand().isEmpty()) {
					log.info("Route {} of line {}: stops {} are mandatory at one position and on-demand at another; they count as"
						+ " mandatory everywhere, so their on-demand positions add no stop", route.getId(), line.getId(),
						spec.mandatoryAndOnDemand());
				}
				route.getStops().forEach(stop -> usedStops.add(stop.getStopFacility().getId()));

				int withoutChain = 0;
				Set<Id<Departure>> chainedTo = new HashSet<>();
				Map<Departure, Departure> next = new IdentityHashMap<>();
				for (Departure departure : route.getDepartures().values()) {
					if (departure.getChainedDepartures().size() > 1) {
						throw new IllegalArgumentException("Departure " + departure.getId() + " of route " + route.getId() + " has "
							+ departure.getChainedDepartures().size() + " chained departures; a vehicle runs one departure after the other");
					}
					for (ChainedDeparture chained : departure.getChainedDepartures()) {
						if (!chained.getChainedRouteId().equals(route.getId()) || !chained.getChainedTransitLineId().equals(line.getId())) {
							throw new IllegalArgumentException("Departure " + departure.getId() + " of route " + route.getId() + " (line "
								+ line.getId() + ") is chained to route " + chained.getChainedRouteId() + " (line "
								+ chained.getChainedTransitLineId() + "); flexible lines chain departures of the same route only");
						}
						Departure following = route.getDepartures().get(chained.getChainedDepartureId());
						if (following == null) {
							throw new IllegalArgumentException("Departure " + departure.getId() + " is chained to "
								+ chained.getChainedDepartureId() + ", which is not a departure of route " + route.getId());
						}
						if (following.getDepartureTime() <= departure.getDepartureTime()) {
							throw new IllegalArgumentException("Departure " + following.getId() + " of route " + route.getId()
								+ " does not depart after " + departure.getId() + ", which it is chained to");
						}
						if (!chainedTo.add(following.getId())) {
							throw new IllegalArgumentException("Departure " + following.getId() + " of route " + route.getId()
								+ " is chained from more than one departure; it would be served twice");
						}
						next.put(departure, following);
					}
					if (departure.getChainedDepartures().isEmpty()) {
						withoutChain++;
					}
				}
				for (Departure start : route.getDepartures().values()) {
					if (!chainedTo.contains(start.getId())) {
						checkChainWithoutDriveTime(spec, start, next);
					}
				}
				if (spec.hasOpenSegment() && withoutChain > 0) {
					log.warn("Route {} of line {} has on-demand stops after its last mandatory stop, but {} of its departures have no"
							+ " chained departure; after these departures the open segment has no end", route.getId(), line.getId(),
						withoutChain);
				}
			}
		}
		long unused = schedule.getFacilities().keySet().stream().filter(id -> !usedStops.contains(id)).count();
		if (unused > 0) {
			log.warn("{} stops of the line schedule are on no route; with stopFlexibility=stopNetwork they may be used anywhere along"
				+ " the lines", unused);
		}
		return new FlexSchedule(specs);
	}

	/**
	 * Runs the chain from {@code start} without drive time ({@link FlexRouteSpec#earliestEnd}): each departure starts when the
	 * previous one may end at the earliest. Terminates, as chained departures depart later (checked before).
	 *
	 * @throws IllegalArgumentException if even so a departure of the chain misses a latest arrival
	 */
	private static void checkChainWithoutDriveTime(FlexRouteSpec spec, Departure start, Map<Departure, Departure> next) {
		OptionalTime ready = OptionalTime.undefined();
		Departure previous = null;
		for (Departure departure = start; departure != null; departure = next.get(departure)) {
			String service = "departure " + departure.getId() + " of route " + spec.route().getId()
				+ (previous == null ? "" : " (chained to " + previous.getId() + ")");
			ready = spec.earliestEnd(departure.getDepartureTime(), ready, service);
			previous = departure;
		}
	}

	/** @throws IllegalArgumentException if the route is not in the schedule */
	public FlexRouteSpec spec(TransitRoute route) {
		FlexRouteSpec spec = specs.get(route);
		if (spec == null) {
			throw new IllegalArgumentException("Route " + route.getId() + " is not in the flexible line schedule");
		}
		return spec;
	}
}
