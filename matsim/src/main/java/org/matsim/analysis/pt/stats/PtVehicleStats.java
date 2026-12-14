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
 * The columns of {@code pt_vehicle_stats.csv}, in file order. Columns named as in {@code drt_vehicle_stats} mean the same,
 * but note: with schedules imported from GTFS there is usually one vehicle per departure. Then {@code vehicles} ~
 * {@code departures}, {@code totalServiceDuration} ~ {@code totalRevenueDuration}, and per-vehicle averages reflect the
 * schedule import, not operations (OpenBerlin v6.4 10%: vehicles = departures = 78,106).
 */
public enum PtVehicleStats implements StatsColumn {
	/** Transit vehicles that served at least one departure (started by a TransitDriverStartsEvent). */
	VEHICLES("vehicles"),
	/** Scheduled departures served; turn-arounds ("Wenden") excluded. */
	DEPARTURES("departures"),
	/** Scheduled departures that had not arrived when the iteration ended (e.g. at {@code qsim.endTime}); part of departures. */
	UNFINISHED_DEPARTURES("unfinishedDepartures"),
	/**
	 * Σ over vehicles (last driver arrival − first driver start) [s], layovers included, as in DRT. A departure still running
	 * at the end of the iteration ends at the last time its vehicle was observed.
	 */
	TOTAL_SERVICE_DURATION("totalServiceDuration"),
	/**
	 * Σ over scheduled departures (driver arrival − driver start) [s]; layovers and turn-arounds excluded. An unfinished
	 * departure counts up to the last time its vehicle was observed.
	 */
	TOTAL_REVENUE_DURATION("totalRevenueDuration"),
	/** Σ length of links entered by transit vehicles [m]. */
	TOTAL_DISTANCE("totalDistance"),
	/** Σ length of links entered without passengers [m]. */
	TOTAL_EMPTY_DISTANCE("totalEmptyDistance"),
	/** totalEmptyDistance / totalDistance. */
	EMPTY_RATIO("emptyRatio"),
	/** Σ over entered links of length × passengers aboard [m]. */
	TOTAL_PASSENGER_DISTANCE_TRAVELED("totalPassengerDistanceTraveled"),
	/** totalDistance / vehicles [m]. */
	AVERAGE_DRIVEN_DISTANCE("averageDrivenDistance"),
	/** totalEmptyDistance / vehicles [m]. */
	AVERAGE_EMPTY_DISTANCE("averageEmptyDistance"),
	/** totalPassengerDistanceTraveled / vehicles [m]. */
	AVERAGE_PASSENGER_DISTANCE_TRAVELED("averagePassengerDistanceTraveled"),
	/** totalPassengerDistanceTraveled / totalDistance: mean occupancy per vehicle-km. */
	D_P_D_T("d_p/d_t"),
	/**
	 * totalDistance / (rides × directDistance_m_mean): vehicle-km per direct passenger-km, as in DRT. NaN when
	 * directDistance_m_mean is, e.g. while {@code transit.ptStatsDirectDistance} is off (default).
	 * <p>
	 * Means little for a fixed line: vehicles run regardless of demand, so it is essentially the inverse of demand. Kept for
	 * symmetry with DRT.
	 */
	L_DET("l_det"),
	/** Σ over entered links of length × capacity (seats + standing room) [m]. */
	TOTAL_SEAT_DISTANCE("totalSeatDistance"),
	/**
	 * totalPassengerDistanceTraveled / totalSeatDistance. The capacity counts seats plus standing room. Transit vehicle
	 * capacities are usually not scaled to the population sample, so in a 10 % sample this (and seat distance relative to
	 * passenger distance) reads about 1/sample of the real value; OpenBerlin 10 %: 0.01.
	 */
	LOAD_FACTOR("loadFactor"),
	/**
	 * Mean delay [s] of VehicleArrivesAtFacilityEvents against the schedule; undefined delays skipped. Signed: early and late
	 * arrivals cancel out, so it is no punctuality measure; see the next three columns.
	 * <pre>arrivalDelay_mean = Σ delay / n</pre>
	 */
	ARRIVAL_DELAY_MEAN("arrivalDelay_mean"),
	/**
	 * Share of stop arrivals more than 60 s late, same arrivals as {@link #ARRIVAL_DELAY_MEAN}.
	 * <pre>arrivalDelay_shareAbove60s = #(delay &gt; 60 s) / n</pre>
	 */
	ARRIVAL_DELAY_SHARE_ABOVE_60S("arrivalDelay_shareAbove60s"),
	/**
	 * Share of stop arrivals more than 180 s late.
	 * <pre>arrivalDelay_shareAbove180s = #(delay &gt; 180 s) / n</pre>
	 */
	ARRIVAL_DELAY_SHARE_ABOVE_180S("arrivalDelay_shareAbove180s"),
	/**
	 * Mean lateness [s] of stop arrivals, earliness counted as 0.
	 * <pre>arrivalDelay_positiveMean = Σ max(0, delay) / n</pre>
	 */
	ARRIVAL_DELAY_POSITIVE_MEAN("arrivalDelay_positiveMean"),
	/**
	 * Mean delay [s] of VehicleDepartsAtFacilityEvents against the schedule; undefined delays skipped. Signed, as
	 * {@link #ARRIVAL_DELAY_MEAN}. There are no share or positive-mean variants: vehicles are held at the stop until the
	 * scheduled departure, so the departure delay is mostly &ge; 0 and the signed mean is already close to the positive
	 * mean; lateness is read at the arrival.
	 * <pre>departureDelay_mean = Σ delay / n</pre>
	 */
	DEPARTURE_DELAY_MEAN("departureDelay_mean");

	private final String header;

	PtVehicleStats(String header) {
		this.header = header;
	}

	@Override
	public String header() {
		return header;
	}
}
