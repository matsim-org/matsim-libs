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

import jakarta.annotation.Nullable;
import org.apache.commons.math3.stat.descriptive.DescriptiveStatistics;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.misc.StatisticsUtils;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

import static org.matsim.analysis.pt.stats.PtCustomerStats.*;
import static org.matsim.analysis.pt.stats.PtVehicleStats.*;

/** Turns the records of one iteration into one row of each stats file. */
public final class PtStatsSummaries {

	private static final double TEN_MINUTES = 600;
	private static final double FIFTEEN_MINUTES = 900;

	private PtStatsSummaries() {
	}

	public record Rows(StatsRow<PtCustomerStats> customerStats, StatsRow<PtVehicleStats> vehicleStats) {
	}

	/**
	 * Both rows.
	 *
	 * @param directDistance built once per run; null in iterations that do not route the direct distance
	 *                       ({@code transit.ptStatsDirectDistance}), which leaves {@code directDistance_m_mean} and
	 *                       {@code l_det} NaN
	 * @param carTravelTime  the iteration's car travel times; null if the scenario has none, which leaves the direct distance NaN
	 * @param deniedBoardingEvents whether the run generated {@code BoardingDeniedEvent}s
	 *                       ({@code vspExperimental.isGeneratingBoardingDeniedEvent}); if not, {@code deniedBoardings} and
	 *                       {@code deniedBoardingRate} are NaN (unavailable) rather than a misleading zero
	 */
	public static Rows summarize(PtStatsData data, @Nullable CarDirectDistance directDistance, @Nullable TravelTime carTravelTime,
								 boolean deniedBoardingEvents) {
		ToDoubleFunction<PtTripRecord> tripDirectDistance = directDistance == null
			? trip -> Double.NaN
			: directDistance.forTrips(data.trips(), carTravelTime);
		StatsRow<PtCustomerStats> customerStats = customerStats(data, tripDirectDistance, deniedBoardingEvents);
		return new Rows(customerStats, vehicleStats(data, customerStats));
	}

	/**
	 * @param directDistance car shortest-path distance of a completed trip; NaN if switched off or not routable
	 */
	static StatsRow<PtCustomerStats> customerStats(PtStatsData data, ToDoubleFunction<PtTripRecord> directDistance) {
		return customerStats(data, directDistance, true);
	}

	/**
	 * @param deniedBoardingEvents false: the denied-boarding columns are NaN, as no events were generated to count
	 */
	static StatsRow<PtCustomerStats> customerStats(PtStatsData data, ToDoubleFunction<PtTripRecord> directDistance,
												   boolean deniedBoardingEvents) {
		List<PtTripRecord> completed = data.trips().stream().filter(PtTripRecord::completed).toList();

		DescriptiveStatistics waits = new DescriptiveStatistics();
		DescriptiveStatistics scheduleDelays = new DescriptiveStatistics();
		DescriptiveStatistics transferWaits = new DescriptiveStatistics();
		DescriptiveStatistics transfers = new DescriptiveStatistics();
		DescriptiveStatistics inVehicleTimes = new DescriptiveStatistics();
		DescriptiveStatistics distances = new DescriptiveStatistics();
		DescriptiveStatistics directDistances = new DescriptiveStatistics();
		DescriptiveStatistics travelTimes = new DescriptiveStatistics();
		int legs = 0;
		for (PtTripRecord trip : completed) {
			legs += trip.legs().size();
			for (int i = 0; i < trip.legs().size(); i++) {
				double wait = trip.legs().get(i).waitTime();
				if (Double.isFinite(wait)) {
					(i == 0 ? waits : transferWaits).addValue(wait);
				}
			}
			if (Double.isFinite(trip.scheduleDelay())) {
				scheduleDelays.addValue(trip.scheduleDelay());
			}
			transfers.addValue(trip.transfers());
			inVehicleTimes.addValue(trip.inVehicleTime());
			distances.addValue(trip.inVehicleDistance_m());
			directDistances.addValue(directDistance.applyAsDouble(trip));
			travelTimes.addValue(trip.travelTime());
		}

		int rides = completed.size();
		int boardings = data.trips().stream().mapToInt(PtTripRecord::boardings).sum();
		int denied = data.trips().stream().mapToInt(PtTripRecord::deniedBoardings).sum();
		int stuck = data.trips().size() - rides;

		Map<PtCustomerStats, Double> row = new EnumMap<>(PtCustomerStats.class);
		row.put(RIDES, (double) rides);
		row.put(LEGS, (double) legs);
		row.put(TRANSFERS_MEAN, transfers.getMean());
		row.put(WAIT_AVERAGE, waits.getMean());
		row.put(WAIT_MAX, waits.getMax());
		row.put(WAIT_P95, waits.getPercentile(95));
		row.put(WAIT_P75, waits.getPercentile(75));
		row.put(WAIT_MEDIAN, waits.getPercentile(50));
		row.put(PERCENTAGE_WT_BELOW_10, StatisticsUtils.percentageBelow(waits, TEN_MINUTES));
		row.put(PERCENTAGE_WT_BELOW_15, StatisticsUtils.percentageBelow(waits, FIFTEEN_MINUTES));
		row.put(SCHEDULE_DELAY_MEAN, scheduleDelays.getMean());
		row.put(SCHEDULE_DELAY_P95, scheduleDelays.getPercentile(95));
		row.put(TRANSFER_WAIT_AVERAGE,transferWaits.getMean());
		row.put(TRANSFER_WAIT_MAX, transferWaits.getMax());
		row.put(TRANSFER_WAIT_P95, transferWaits.getPercentile(95));
		row.put(TRANSFER_WAIT_MEDIAN, transferWaits.getPercentile(50));
		row.put(IN_VEHICLE_TRAVEL_TIME_MEAN, inVehicleTimes.getMean());
		row.put(DISTANCE_M_MEAN, distances.getMean());
		row.put(DIRECT_DISTANCE_M_MEAN, directDistances.getMean());
		row.put(TOTAL_TRAVEL_TIME_MEAN, travelTimes.getMean());
		// as in DRT: all fare income, divided by served rides (by 1 without rides)
		row.put(FARE_ALL_REFERENCES_MEAN, data.fareSum() / (rides == 0 ? 1 : rides));
		row.put(DENIED_BOARDINGS, deniedBoardingEvents ? denied : Double.NaN);
		row.put(DENIED_BOARDING_RATE, deniedBoardingEvents ? (double) denied / (boardings + denied) : Double.NaN);
		row.put(STUCK, (double) stuck);
		row.put(STUCK_RATE, (double) stuck / (rides + stuck));
		return StatsRow.of(PtCustomerStats.class, row);
	}

	static StatsRow<PtVehicleStats> vehicleStats(PtStatsData data, StatsRow<PtCustomerStats> customerStats) {
		DescriptiveStatistics driven = new DescriptiveStatistics();
		DescriptiveStatistics empty = new DescriptiveStatistics();
		DescriptiveStatistics passengerDistance = new DescriptiveStatistics();
		double serviceDuration = 0;
		double revenueDuration = 0;
		double seatDistance = 0;
		int departures = 0;
		int unfinishedDepartures = 0;
		for (PtVehicleRecord vehicle : data.vehicles()) {
			driven.addValue(vehicle.distance_m());
			empty.addValue(vehicle.emptyDistance_m());
			passengerDistance.addValue(vehicle.passengerDistance_m());
			serviceDuration += vehicle.serviceDuration();
			revenueDuration += vehicle.revenueDuration();
			seatDistance += vehicle.seatDistance_m();
			departures += vehicle.departures();
			unfinishedDepartures += vehicle.unfinishedDepartures();
		}

		Map<PtVehicleStats, Double> row = new EnumMap<>(PtVehicleStats.class);
		row.put(VEHICLES, (double) data.vehicles().size());
		row.put(DEPARTURES, (double) departures);
		row.put(UNFINISHED_DEPARTURES, (double) unfinishedDepartures);
		row.put(TOTAL_SERVICE_DURATION, serviceDuration);
		row.put(TOTAL_REVENUE_DURATION, revenueDuration);
		row.put(TOTAL_DISTANCE, driven.getSum());
		row.put(TOTAL_EMPTY_DISTANCE, empty.getSum());
		row.put(EMPTY_RATIO, empty.getSum() / driven.getSum());
		row.put(TOTAL_PASSENGER_DISTANCE_TRAVELED, passengerDistance.getSum());
		row.put(AVERAGE_DRIVEN_DISTANCE, driven.getMean());
		row.put(AVERAGE_EMPTY_DISTANCE, empty.getMean());
		row.put(AVERAGE_PASSENGER_DISTANCE_TRAVELED, passengerDistance.getMean());
		row.put(D_P_D_T, passengerDistance.getSum() / driven.getSum());
		// l_det = totalDistance / Σ directDistance, written as in DRT: driven / (rides * directDistance_m_mean)
		row.put(L_DET, driven.getSum() / (customerStats.get(RIDES) * customerStats.get(DIRECT_DISTANCE_M_MEAN)));
		row.put(TOTAL_SEAT_DISTANCE, seatDistance);
		row.put(LOAD_FACTOR, passengerDistance.getSum() / seatDistance);
		row.put(ARRIVAL_DELAY_MEAN, data.arrivalDelays().mean());
		row.put(ARRIVAL_DELAY_SHARE_ABOVE_60S, data.arrivalDelays().shareAbove60());
		row.put(ARRIVAL_DELAY_SHARE_ABOVE_180S, data.arrivalDelays().shareAbove180());
		row.put(ARRIVAL_DELAY_POSITIVE_MEAN, data.arrivalDelays().positiveMean());
		row.put(DEPARTURE_DELAY_MEAN,data.departureDelays().mean());
		return StatsRow.of(PtVehicleStats.class, row);
	}
}
