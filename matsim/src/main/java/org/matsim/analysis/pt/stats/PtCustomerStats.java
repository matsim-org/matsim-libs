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
 * The columns of {@code pt_customer_stats.csv}, in file order. Columns named as in {@code drt_customer_stats} mean the same,
 * with one transit trip in place of one DRT ride. Means are over completed trips.
 */
public enum PtCustomerStats implements StatsColumn {
	/** Completed trips whose analysis main mode is a transit mode. */
	RIDES("rides"),
	/** Transit rides (vehicle boardings) of completed trips; a chained departure stays one ride. */
	LEGS("legs"),
	/** Mean over completed trips of max(rides of the trip − 1, 0). */
	TRANSFERS_MEAN("transfers_mean"),
	/** Initial wait [s] = first boarding − AgentWaitingForPt at the first stop; mean. Denied boardings extend it. */
	WAIT_AVERAGE("wait_average"),
	/** Initial wait [s], maximum. */
	WAIT_MAX("wait_max"),
	/** Initial wait [s], 95th percentile (commons-math default estimation, as in DRT). */
	WAIT_P95("wait_p95"),
	/** Initial wait [s], 75th percentile. */
	WAIT_P75("wait_p75"),
	/** Initial wait [s], median. */
	WAIT_MEDIAN("wait_median"),
	/** Share of initial waits strictly below 600 s, in percent. */
	PERCENTAGE_WT_BELOW_10("percentage_WT_below_10"),
	/** Share of initial waits strictly below 900 s, in percent. */
	PERCENTAGE_WT_BELOW_15("percentage_WT_below_15"),
	/** Wait [s] before the 2nd and later rides of a trip, mean. */
	TRANSFER_WAIT_AVERAGE("transferWait_average"),
	/** Transfer wait [s], maximum. */
	TRANSFER_WAIT_MAX("transferWait_max"),
	/** Transfer wait [s], 95th percentile. */
	TRANSFER_WAIT_P95("transferWait_p95"),
	/** Transfer wait [s], median. */
	TRANSFER_WAIT_MEDIAN("transferWait_median"),
	/** Per trip Σ (alighting − boarding) over its rides [s]; mean over completed trips. */
	IN_VEHICLE_TRAVEL_TIME_MEAN("inVehicleTravelTime_mean"),
	/** Per trip Σ length of links entered by the vehicle while aboard [m]; mean over completed trips. */
	DISTANCE_M_MEAN("distance_m_mean"),
	/**
	 * Fastest car path from first departure link to last arrival link [m], path + destination link; mean. NaN unless
	 * {@code transit.ptStatsDirectDistance} is on (default off), or without car travel times or car network.
	 */
	DIRECT_DISTANCE_M_MEAN("directDistance_m_mean"),
	/** Door to door [s] = last arrival − first departure, walks and waits included; mean. */
	TOTAL_TRAVEL_TIME_MEAN("totalTravelTime_mean"),
	/**
	 * −Σ PersonMoneyEvent amounts with a transaction partner in {@code transit.farePartners} (transit modes if empty),
	 * refunds included / max(rides, 1), as in DRT. A fare module that charges under its own partner and refunds under
	 * {@code pt} needs both partners configured, else fares or refunds are missed.
	 */
	FARE_ALL_REFERENCES_MEAN("fareAllReferences_mean"),
	/** BoardingDeniedEvents in all transit trips, stuck ones included. */
	DENIED_BOARDINGS("deniedBoardings"),
	/** deniedBoardings / (boardings + deniedBoardings), all transit trips. */
	DENIED_BOARDING_RATE("deniedBoardingRate"),
	/** Transit trips ended by a PersonStuckEvent. */
	STUCK("stuck"),
	/** stuck / (rides + stuck). */
	STUCK_RATE("stuckRate");

	private final String header;

	PtCustomerStats(String header) {
		this.header = header;
	}

	@Override
	public String header() {
		return header;
	}
}
