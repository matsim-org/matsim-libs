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

/**
 * One ride in a transit vehicle, from waiting at the stop to alighting.
 *
 * @param waitStartTime       time of the {@link org.matsim.core.api.experimental.events.AgentWaitingForPtEvent}, NaN if the agent boarded
 *                            without one
 * @param boardingTime        time the passenger entered the vehicle
 * @param alightingTime       time the passenger left the vehicle
 * @param inVehicleDistance_m network length of the links the vehicle entered while the passenger was aboard
 */
public record PtLegRecord(double waitStartTime, double boardingTime, double alightingTime, double inVehicleDistance_m) {

	/** Includes the time after a denied boarding until the passenger actually boarded. */
	public double waitTime() {
		return boardingTime - waitStartTime;
	}

	public double inVehicleTime() {
		return alightingTime - boardingTime;
	}
}
