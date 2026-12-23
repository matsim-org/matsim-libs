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

import org.matsim.api.core.v01.Id;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * Scheduled headways per (transit line, stop facility), computed once from the {@link TransitSchedule}. Basis of the
 * {@link PtCustomerStats#SCHEDULE_DELAY_MEAN schedule delay}.
 * <p>
 * The headway of a departure at a stop is its scheduled time at that stop minus the previous scheduled departure of the
 * same line at the same stop facility, over all routes of the line. Without a previous one it is the gap to the next one.
 * It is NaN if the line serves the stop at one time only.
 * <p>
 * Keyed by stop facility, not stop area: the two directions of a line usually use different facilities, and merging them
 * would halve the headway of a passenger who can only use one direction.
 */
final class ScheduleHeadways {

	private record LineStop(Id<TransitLine> line, Id<TransitStopFacility> facility) {
	}

	private final TransitSchedule schedule;
	/** Distinct scheduled times [s], ascending. */
	private final Map<LineStop, double[]> timesByLineStop = new HashMap<>();

	ScheduleHeadways(TransitSchedule schedule) {
		this.schedule = schedule;
		Map<LineStop, TreeSet<Double>> times = new HashMap<>();
		for (TransitLine line : schedule.getTransitLines().values()) {
			for (TransitRoute route : line.getRoutes().values()) {
				for (Departure departure : route.getDepartures().values()) {
					for (TransitRouteStop stop : route.getStops()) {
						double time = scheduledTime(departure, stop);
						if (Double.isFinite(time)) {
							times.computeIfAbsent(new LineStop(line.getId(), stop.getStopFacility().getId()), k -> new TreeSet<>()).add(time);
						}
					}
				}
			}
		}
		times.forEach((key, set) -> timesByLineStop.put(key, set.stream().mapToDouble(Double::doubleValue).toArray()));
	}

	/**
	 * Half the scheduled headway [s] of the departure the passenger boarded at the stop facility, NaN if unknown or if the
	 * line serves the stop at one time only. If the route visits the facility more than once (loops), the visit whose
	 * scheduled time is closest to the boarding time counts.
	 */
	double scheduleDelay(Id<TransitLine> lineId, Id<TransitRoute> routeId, Id<Departure> departureId,
						 Id<TransitStopFacility> facilityId, double boardingTime) {
		TransitLine line = schedule.getTransitLines().get(lineId);
		double[] times = timesByLineStop.get(new LineStop(lineId, facilityId));
		if (line == null || times == null) {
			return Double.NaN;
		}
		TransitRoute route = line.getRoutes().get(routeId);
		Departure departure = route == null ? null : route.getDepartures().get(departureId);
		if (departure == null) {
			return Double.NaN;
		}
		double scheduled = Double.NaN;
		for (TransitRouteStop stop : route.getStops()) {
			double time = scheduledTime(departure, stop);
			if (stop.getStopFacility().getId().equals(facilityId) && Double.isFinite(time)
				&& (Double.isNaN(scheduled) || Math.abs(time - boardingTime) < Math.abs(scheduled - boardingTime))) {
				scheduled = time;
			}
		}
		return 0.5 * headway(times, scheduled);
	}

	/** Scheduled departure of the departure at the stop (arrival if the stop has no departure offset), NaN if it has neither. */
	private static double scheduledTime(Departure departure, TransitRouteStop stop) {
		OptionalTime offset = stop.getDepartureOffset().or(stop.getArrivalOffset());
		return offset.isDefined() ? departure.getDepartureTime() + offset.seconds() : Double.NaN;
	}

	/**
	 * Gap [s] from the latest time before {@code time} to {@code time}; if there is none, from {@code time} to the next one;
	 * NaN if {@code time} is the only one or not in the list.
	 *
	 * @param sortedTimes distinct times, ascending
	 */
	static double headway(double[] sortedTimes, double time) {
		int index = Arrays.binarySearch(sortedTimes, time);
		if (index < 0) {
			return Double.NaN;
		}
		if (index > 0) {
			return time - sortedTimes[index - 1];
		}
		return sortedTimes.length > 1 ? sortedTimes[1] - time : Double.NaN;
	}
}
