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
import org.matsim.vehicles.Vehicle;

/**
 * What one transit vehicle did over the day.
 *
 * @param firstStartTime      first {@link org.matsim.api.core.v01.events.TransitDriverStartsEvent} of the vehicle
 * @param lastEndTime         last arrival of one of its drivers; a departure still running when the iteration ends (e.g. at
 *                            {@code qsim.endTime}) ends at the last time the vehicle was observed (departure start, link
 *                            enter, or stop arrival/departure), so it is never NaN
 * @param revenueDuration     sum over its scheduled departures of driver start to driver arrival, an unfinished one up to the
 *                            last observed time; layovers and turn-arounds ("Wenden") excluded
 * @param departures          scheduled departures served; turn-arounds excluded
 * @param unfinishedDepartures scheduled departures (part of {@code departures}) that had not arrived when the iteration ended
 * @param distance_m          length of all links entered
 * @param emptyDistance_m     length of links entered without passengers
 * @param passengerDistance_m sum over entered links of length × passengers aboard
 * @param seatDistance_m      sum over entered links of length × capacity (seats + standing room)
 */
public record PtVehicleRecord(Id<Vehicle> vehicleId, double firstStartTime, double lastEndTime, double revenueDuration, int departures,
							  int unfinishedDepartures, double distance_m, double emptyDistance_m, double passengerDistance_m, double seatDistance_m) {

	/** Same meaning as DRT's service duration: the time the vehicle is in service, idle time included. */
	public double serviceDuration() {
		return lastEndTime - firstStartTime;
	}
}
