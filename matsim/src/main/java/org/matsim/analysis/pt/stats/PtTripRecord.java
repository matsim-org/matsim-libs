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
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;

import java.util.List;

/**
 * A trip, between two non-stage activities, whose analysis main mode is a transit mode.
 *
 * @param departureTime   departure of the first leg, access walk included
 * @param arrivalTime     arrival of the last leg, egress walk included; NaN if the agent got stuck
 * @param fromLinkId      departure link of the first leg
 * @param toLinkId        arrival link of the last leg; null if the agent got stuck
 * @param completed       false if the agent got stuck during the trip
 * @param legs            completed transit rides, in order
 * @param boardings       number of times the passenger entered a transit vehicle
 * @param deniedBoardings number of boardings the passenger was denied because the vehicle was full
 * @param scheduleDelay   half the scheduled headway [s] of the first boarded line at the first boarding stop; NaN if unknown
 *                        (see {@link PtCustomerStats#SCHEDULE_DELAY_MEAN})
 */
public record PtTripRecord(Id<Person> personId, double departureTime, double arrivalTime, Id<Link> fromLinkId, Id<Link> toLinkId,
						   boolean completed, List<PtLegRecord> legs, int boardings, int deniedBoardings, double scheduleDelay) {

	/** Door to door. */
	public double travelTime() {
		return arrivalTime - departureTime;
	}

	public double inVehicleTime() {
		return legs.stream().mapToDouble(PtLegRecord::inVehicleTime).sum();
	}

	public double inVehicleDistance_m() {
		return legs.stream().mapToDouble(PtLegRecord::inVehicleDistance_m).sum();
	}

	public int transfers() {
		return Math.max(legs.size() - 1, 0);
	}
}
