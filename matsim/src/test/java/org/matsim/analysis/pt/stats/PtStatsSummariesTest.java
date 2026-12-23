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

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

import java.util.EnumSet;
import java.util.List;
import java.util.OptionalDouble;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.matsim.analysis.pt.stats.PtCustomerStats.*;
import static org.matsim.analysis.pt.stats.PtVehicleStats.*;

class PtStatsSummariesTest {

	private static final Function<PtTripRecord, OptionalDouble> DIRECT_DISTANCE_1000 = trip -> OptionalDouble.of(1000);
	private static final PtStatsData.Delays NO_DELAYS = PtStatsData.Delays.NONE;

	@Test
	void transferTrip_splitsInitialAndTransferWait() {
		StatsRow<PtCustomerStats> stats = customerStats(completedTrip(0, 900,
			leg(100, 160, 400, 1000),
			leg(400, 520, 700, 2000)));

		assertThat(stats.get(RIDES)).isEqualTo(1);
		assertThat(stats.get(LEGS)).isEqualTo(2);
		assertThat(stats.get(TRANSFERS_MEAN)).isEqualTo(1);
		assertThat(stats.get(WAIT_AVERAGE)).isEqualTo(60);
		assertThat(stats.get(TRANSFER_WAIT_AVERAGE)).isEqualTo(120);
		assertThat(stats.get(IN_VEHICLE_TRAVEL_TIME_MEAN)).isEqualTo(240 + 180);
		assertThat(stats.get(DISTANCE_M_MEAN)).isEqualTo(3000);
		assertThat(stats.get(TOTAL_TRAVEL_TIME_MEAN)).isEqualTo(900);
	}

	@Test
	void waitDistribution_initialAndTransferSeparately() {
		// initial waits 100..500; transfer waits 10..50
		StatsRow<PtCustomerStats> stats = customerStats(
			completedTrip(0, 2000, leg(0, 100, 1000, 1), leg(1000, 1010, 1500, 1)),
			completedTrip(0, 2000, leg(0, 200, 1000, 1), leg(1000, 1020, 1500, 1)),
			completedTrip(0, 2000, leg(0, 300, 1000, 1), leg(1000, 1030, 1500, 1)),
			completedTrip(0, 2000, leg(0, 400, 1000, 1), leg(1000, 1040, 1500, 1)),
			completedTrip(0, 2000, leg(0, 500, 1000, 1), leg(1000, 1050, 1500, 1)));

		// commons-math default percentile: position p(n+1)/100, linear interpolation, capped at the extremes
		assertThat(stats.get(WAIT_AVERAGE)).isEqualTo(300);
		assertThat(stats.get(WAIT_MAX)).isEqualTo(500);
		assertThat(stats.get(WAIT_MEDIAN)).isEqualTo(300);
		assertThat(stats.get(WAIT_P75)).isEqualTo(450);
		assertThat(stats.get(WAIT_P95)).isEqualTo(500);
		assertThat(stats.get(TRANSFER_WAIT_AVERAGE)).isEqualTo(30);
		assertThat(stats.get(TRANSFER_WAIT_MAX)).isEqualTo(50);
		assertThat(stats.get(TRANSFER_WAIT_MEDIAN)).isEqualTo(30);
		assertThat(stats.get(TRANSFER_WAIT_P95)).isEqualTo(50);
	}

	@Test
	void legWithoutWaitingEvent_isLeftOutOfTheWaits() {
		StatsRow<PtCustomerStats> stats = customerStats(
			completedTrip(0, 900, leg(100, 160, 400, 1)),
			completedTrip(0, 900, leg(Double.NaN, 160, 400, 1)));

		assertThat(stats.get(WAIT_AVERAGE)).isEqualTo(60);
		assertThat(stats.get(LEGS)).isEqualTo(2);
	}

	@Test
	void waitPercentages_countWaitsStrictlyBelowThreshold() {
		StatsRow<PtCustomerStats> stats = customerStats(
			completedTrip(0, 2000, leg(0, 300, 1000, 1)),
			completedTrip(0, 2000, leg(0, 600, 1000, 1)),
			completedTrip(0, 2000, leg(0, 800, 1000, 1)),
			completedTrip(0, 2000, leg(0, 1000, 1500, 1)));

		assertThat(stats.get(PERCENTAGE_WT_BELOW_10)).isEqualTo(25);
		assertThat(stats.get(PERCENTAGE_WT_BELOW_15)).isEqualTo(75);
	}

	@Test
	void scheduleDelay_meanSkipsUnknownAndStuckTrips() {
		PtTripRecord stuck = new PtTripRecord(Id.createPersonId("stuck"), 0, Double.NaN, Id.createLinkId("a"), null, false,
			List.of(), 0, 0, 999);

		StatsRow<PtCustomerStats> stats = customerStats(
			completedTrip(0, 900, 100, leg(0, 60, 400, 1)),
			completedTrip(0, 900, 300, leg(0, 60, 400, 1)),
			completedTrip(0, 900, Double.NaN, leg(0, 60, 400, 1)),
			stuck);

		assertThat(stats.get(SCHEDULE_DELAY_MEAN)).isEqualTo(200);
		assertThat(stats.get(SCHEDULE_DELAY_P95)).isEqualTo(300);
	}

	@Test
	void scheduleDelay_noValues_isNaN() {
		StatsRow<PtCustomerStats> stats = customerStats(completedTrip(0, 900, leg(0, 60, 400, 1)));

		assertThat(stats.get(SCHEDULE_DELAY_MEAN)).isNaN();
	}

	@Test
	void deniedBoarding_ratePerBoardingAttempt() {
		PtTripRecord trip = new PtTripRecord(Id.createPersonId("p"), 0, 900, Id.createLinkId("a"), Id.createLinkId("b"), true,
			List.of(leg(100, 400, 800, 1)), 1, 1, Double.NaN);

		StatsRow<PtCustomerStats> stats = customerStats(trip);

		assertThat(stats.get(DENIED_BOARDINGS)).isEqualTo(1);
		assertThat(stats.get(DENIED_BOARDING_RATE)).isEqualTo(0.5);
		assertThat(stats.get(WAIT_AVERAGE)).as("the wait goes on after the denied boarding").isEqualTo(300);
	}

	@Test
	void deniedBoardingEventsNotGenerated_deniedColumnsAreNaNNotZero() {
		PtStatsData data = data(List.of(completedTrip(0, 900, leg(100, 160, 400, 1))), List.of(), 0);

		PtStatsSummaries.Rows rows = PtStatsSummaries.summarize(data, null, null, false);

		assertThat(rows.customerStats().get(DENIED_BOARDINGS)).isNaN();
		assertThat(rows.customerStats().get(DENIED_BOARDING_RATE)).isNaN();
		assertThat(rows.customerStats().get(RIDES)).isEqualTo(1);
	}

	@Test
	void stuckTrip_countsForStuckAndDeniedButNotForMeans() {
		PtTripRecord completed = completedTrip(0, 900, leg(100, 160, 400, 1000));
		PtTripRecord stuck = new PtTripRecord(Id.createPersonId("stuck"), 0, Double.NaN, Id.createLinkId("a"), null, false,
			List.of(), 0, 2, Double.NaN);

		StatsRow<PtCustomerStats> stats = customerStats(completed, stuck);

		assertThat(stats.get(RIDES)).isEqualTo(1);
		assertThat(stats.get(STUCK)).isEqualTo(1);
		assertThat(stats.get(STUCK_RATE)).isEqualTo(0.5);
		assertThat(stats.get(DENIED_BOARDING_RATE)).isEqualTo(2.0 / 3);
		assertThat(stats.get(TOTAL_TRAVEL_TIME_MEAN)).isEqualTo(900);
	}

	@Test
	void fare_perRide() {
		PtStatsData data = data(List.of(completedTrip(0, 900, leg(100, 160, 400, 1)), completedTrip(0, 900, leg(100, 160, 400, 1))),
			List.of(), 5);

		assertThat(customerStatsOf(data).get(FARE_ALL_REFERENCES_MEAN)).isEqualTo(2.5);
	}

	@Test
	void noTrips_meansAreNaNAndFareIsTheSum() {
		StatsRow<PtCustomerStats> stats = customerStatsOf(data(List.of(), List.of(), 3));

		assertThat(stats.get(RIDES)).isZero();
		assertThat(stats.get(WAIT_AVERAGE)).isNaN();
		assertThat(stats.get(DIRECT_DISTANCE_M_MEAN)).isNaN();
		assertThat(stats.get(FARE_ALL_REFERENCES_MEAN)).as("divided by 1 without rides, as in DRT").isEqualTo(3);
	}

	@Test
	void vehicleStats_distancesAndRatios() {
		PtStatsData data = data(List.of(completedTrip(0, 900, leg(100, 160, 400, 1)), completedTrip(0, 900, leg(100, 160, 400, 1))),
			List.of(
				vehicle(0, 3600, 3000, 2, 1000, 1000, 0),
				vehicle(0, 7200, 6000, 3, 2000, 500, 3000)),
			0);

		StatsRow<PtVehicleStats> stats = PtStatsSummaries.vehicleStats(data, customerStatsOf(data));

		assertThat(stats.get(VEHICLES)).isEqualTo(2);
		assertThat(stats.get(DEPARTURES)).isEqualTo(5);
		assertThat(stats.get(TOTAL_SERVICE_DURATION)).isEqualTo(3600 + 7200);
		assertThat(stats.get(TOTAL_REVENUE_DURATION)).isEqualTo(3000 + 6000);
		assertThat(stats.get(TOTAL_DISTANCE)).isEqualTo(3000);
		assertThat(stats.get(TOTAL_EMPTY_DISTANCE)).isEqualTo(1500);
		assertThat(stats.get(EMPTY_RATIO)).isEqualTo(0.5);
		assertThat(stats.get(TOTAL_PASSENGER_DISTANCE_TRAVELED)).isEqualTo(3000);
		assertThat(stats.get(AVERAGE_DRIVEN_DISTANCE)).isEqualTo(1500);
		assertThat(stats.get(AVERAGE_EMPTY_DISTANCE)).isEqualTo(750);
		assertThat(stats.get(AVERAGE_PASSENGER_DISTANCE_TRAVELED)).isEqualTo(1500);
		assertThat(stats.get(D_P_D_T)).isEqualTo(1);
		assertThat(stats.get(L_DET)).as("driven / (rides * direct mean) = 3000 / (2 * 1000)").isEqualTo(1.5);
	}

	@Test
	void summarize_directDistanceSwitchedOff_isNaNOnlyInItsColumns() {
		PtStatsData data = data(List.of(completedTrip(0, 900, leg(100, 160, 400, 1))),
			List.of(vehicle(0, 3600, 3000, 2, 1000, 1000, 0)), 0);
		StatsRow<PtCustomerStats> routed = customerStatsOf(data);
		StatsRow<PtVehicleStats> routedVehicles = PtStatsSummaries.vehicleStats(data, routed);

		PtStatsSummaries.Rows off = PtStatsSummaries.summarize(data, null, new FreeSpeedTravelTime(), true);

		assertThat(off.customerStats().get(DIRECT_DISTANCE_M_MEAN)).isNaN();
		assertThat(off.vehicleStats().get(L_DET)).isNaN();
		for (PtCustomerStats column : EnumSet.complementOf(EnumSet.of(DIRECT_DISTANCE_M_MEAN))) {
			// Double.compare: columns without values are NaN in both
			assertThat(off.customerStats().get(column)).as(column.header()).isEqualByComparingTo(routed.get(column));
		}
		for (PtVehicleStats column : EnumSet.complementOf(EnumSet.of(L_DET))) {
			assertThat(off.vehicleStats().get(column)).as(column.header()).isEqualByComparingTo(routedVehicles.get(column));
		}
	}

	@Test
	void customerStats_tripWithoutDirectDistance_isLeftOutOfItsMean() {
		PtStatsData data = data(List.of(completedTrip(0, 900, leg(0, 60, 400, 1)), completedTrip(100, 900, leg(100, 160, 400, 1))),
			List.of(), 0);

		// the trip departing at 100 has no car path
		StatsRow<PtCustomerStats> stats = PtStatsSummaries.customerStats(data,
			trip -> trip.departureTime() == 100 ? OptionalDouble.empty() : OptionalDouble.of(1000), true);

		assertThat(stats.get(RIDES)).isEqualTo(2);
		assertThat(stats.get(DIRECT_DISTANCE_M_MEAN)).isEqualTo(1000);
	}

	@Test
	void vehicleStats_delayMeans() {
		PtStatsData data = new PtStatsData(List.of(), List.of(), 0, delays(60, -30, 90), delays(-40, 10));

		StatsRow<PtVehicleStats> stats = PtStatsSummaries.vehicleStats(data, customerStatsOf(data));

		assertThat(stats.get(ARRIVAL_DELAY_MEAN)).isEqualTo(40);
		assertThat(stats.get(DEPARTURE_DELAY_MEAN)).isEqualTo(-15);
	}

	@Test
	void vehicleStats_punctuality() {
		// 60 is not above 60, 180 is not above 180; early arrivals count as 0 lateness
		PtStatsData data = new PtStatsData(List.of(), List.of(), 0, delays(-100, 0, 60, 61, 180, 181, 300, -20), delays(5));

		StatsRow<PtVehicleStats> stats = PtStatsSummaries.vehicleStats(data, customerStatsOf(data));

		assertThat(stats.get(ARRIVAL_DELAY_SHARE_ABOVE_60S)).as("61, 180, 181, 300 of 8").isEqualTo(0.5);
		assertThat(stats.get(ARRIVAL_DELAY_SHARE_ABOVE_180S)).as("181, 300 of 8").isEqualTo(0.25);
		assertThat(stats.get(ARRIVAL_DELAY_POSITIVE_MEAN)).as("(60+61+180+181+300) / 8").isEqualTo(97.75);
		assertThat(stats.get(ARRIVAL_DELAY_MEAN)).as("signed: (-100+0+60+61+180+181+300-20) / 8").isEqualTo(82.75);
	}

	@Test
	void vehicleStats_punctuality_isNaNWithoutArrivals() {
		PtStatsData data = data(List.of(), List.of(), 0);

		StatsRow<PtVehicleStats> stats = PtStatsSummaries.vehicleStats(data, customerStatsOf(data));

		assertThat(stats.get(ARRIVAL_DELAY_SHARE_ABOVE_60S)).isNaN();
		assertThat(stats.get(ARRIVAL_DELAY_POSITIVE_MEAN)).isNaN();
	}

	private static PtStatsData.Delays delays(double... delays) {
		PtStatsData.Delays.Tally tally = new PtStatsData.Delays.Tally();
		for (double delay : delays) {
			tally.add(delay);
		}
		return tally.toDelays();
	}

	private static StatsRow<PtCustomerStats> customerStats(PtTripRecord... trips) {
		return customerStatsOf(data(List.of(trips), List.of(), 0));
	}

	/** With a direct distance of 1000 m per trip and denied-boarding events generated. */
	private static StatsRow<PtCustomerStats> customerStatsOf(PtStatsData data) {
		return PtStatsSummaries.customerStats(data, DIRECT_DISTANCE_1000, true);
	}

	private static PtStatsData data(List<PtTripRecord> trips, List<PtVehicleRecord> vehicles, double fareSum) {
		return new PtStatsData(trips, vehicles, fareSum, NO_DELAYS, NO_DELAYS);
	}

	private static PtLegRecord leg(double waitStart, double boarding, double alighting, double distance) {
		return new PtLegRecord(waitStart, boarding, alighting, distance);
	}

	private static PtTripRecord completedTrip(double departure, double arrival, PtLegRecord... legs) {
		return completedTrip(departure, arrival, Double.NaN, legs);
	}

	private static PtTripRecord completedTrip(double departure, double arrival, double scheduleDelay, PtLegRecord... legs) {
		return new PtTripRecord(Id.createPersonId("p"), departure, arrival, Id.createLinkId("a"), Id.createLinkId("b"), true,
			List.of(legs), legs.length, 0, scheduleDelay);
	}

	private static PtVehicleRecord vehicle(double firstStart, double lastEnd, double revenue, int departures, double distance,
										   double empty, double passengerDistance) {
		return new PtVehicleRecord(Id.createVehicleId("v"), firstStart, lastEnd, revenue, departures, 0, distance, empty,
			passengerDistance);
	}

	@Test
	void vehicleStats_sumsUnfinishedDepartures() {
		PtStatsData data = data(List.of(), List.of(
			new PtVehicleRecord(Id.createVehicleId("a"), 0, 100, 100, 1, 1, 0, 0, 0),
			new PtVehicleRecord(Id.createVehicleId("b"), 0, 100, 100, 1, 0, 0, 0, 0),
			new PtVehicleRecord(Id.createVehicleId("c"), 0, 100, 100, 2, 1, 0, 0, 0)), 0);

		StatsRow<PtVehicleStats> stats = PtStatsSummaries.vehicleStats(data, customerStatsOf(data));

		assertThat(stats.get(UNFINISHED_DEPARTURES)).isEqualTo(2);
		assertThat(stats.get(TOTAL_SERVICE_DURATION)).isEqualTo(300);
	}
}
