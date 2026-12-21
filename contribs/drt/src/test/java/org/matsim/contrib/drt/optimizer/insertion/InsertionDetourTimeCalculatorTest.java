/*
 * *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2020 by the members listed in the COPYING,        *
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
 * *********************************************************************** *
 */

package org.matsim.contrib.drt.optimizer.insertion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.StopWaypointImpl;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DetourTimeInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DropoffDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.PickupDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.optimizer.insertion.InsertionWithDetourData.InsertionDetourData;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.drt.stops.DefaultStopTimeCalculator;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.path.OneToManyPathSearch.PathData;
import org.matsim.contrib.dvrp.schedule.Task;
import org.matsim.core.router.util.LeastCostPathCalculator.Path;
import org.matsim.testcases.fakes.FakeLink;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableTable;

/**
 * @author Michal Maciejewski (michalm)
 */
public class InsertionDetourTimeCalculatorTest {
	private static final int STOP_DURATION = 10;

	private final Link fromLink = link("from");
	private final Link toLink = link("to");
	private final DrtRequest drtRequest = DrtRequest.newBuilder().fromLink(fromLink).toLink(toLink).build();
	private final IntegerLoadType loadType = new IntegerLoadType("passengers");

	@Test
	void detourTimeLoss_start_pickup_dropoff() {
		Waypoint.Start start = start(null, 10, link("start"));
		VehicleEntry entry = entry(start);
		var detour = detourData(100., 15., Double.NaN, 0.);
		var insertion = insertion(entry, 0, 0, detour);

		double departureTime = start.getDepartureTime() + detour.detourToPickup.getTravelTime() + STOP_DURATION;
		double pickupTimeLoss = detour.detourToPickup.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromPickup.getTravelTime();
		double arrivalTime = departureTime + detour.detourFromPickup.getTravelTime();
		double dropoffTimeLoss = STOP_DURATION;
		assertDetourTimeInfo(insertion, new DetourTimeInfo(new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
				new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}

	@Test
	void detourTimeLoss_ongoingStopAsStart_pickup_dropoff() {
		//similar to detourTmeLoss_start_pickup_dropoff(), but the pickup is appended to the ongoing STOP task
		// sh 03/08/23: Changed this test, according to VehicleDataEntryFactoryImpl the start time should be end time of stop task
		Waypoint.Start start = start(new DefaultDrtStopTask(20, 20 + STOP_DURATION, fromLink), 20 + STOP_DURATION, fromLink);
		VehicleEntry entry = entry(start);
		var detour = detourData(0., 15., Double.NaN, 0.);//toPickup/Dropoff unused
		var insertion = insertion(entry, 0, 0, detour);

		double departureTime = start.getDepartureTime();
		double pickupTimeLoss = detour.detourFromPickup.getTravelTime();
		double arrivalTime = departureTime + detour.detourFromPickup.getTravelTime();
		double dropoffTimeLoss = STOP_DURATION;
		assertDetourTimeInfo(insertion, new DetourTimeInfo(new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
				new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}

	@Test
	void detourTimeLoss_start_pickup_dropoff_stop() {
		Waypoint.Start start = start(null, 5, link("start"));
		StopWaypoint stop0 = stop(10, link("stop0"));
		VehicleEntry entry = entry(start, stop0);
		var detour = detourData(10., 30., Double.NaN, 300.);//toDropoff unused
		var insertion = insertion(entry, 0, 0, detour);

		double departureTime = start.getDepartureTime() + detour.detourToPickup.getTravelTime() + STOP_DURATION;
		double pickupTimeLoss = detour.detourToPickup.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromPickup.getTravelTime() - timeBetween(start, stop0);
		double arrivalTime = departureTime + detour.detourFromPickup.getTravelTime();
		double dropoffTimeLoss = STOP_DURATION + detour.detourFromDropoff.getTravelTime();
		assertDetourTimeInfo(insertion, new DetourTimeInfo(new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
				new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}

	@Test
	void calculatePickupDetourTimeLoss_start_pickup_stop_dropoff() {
		Waypoint.Start start = start(null, 5, link("start"));
		StopWaypoint stop0 = stop(10, link("stop0"));
		VehicleEntry entry = entry(start, stop0);
		var detour = detourData(10., 30., 100., 0.);
		var insertion = insertion(entry, 0, 1, detour);

		double departureTime = start.getDepartureTime() + detour.detourToPickup.getTravelTime() + STOP_DURATION;
		double pickupTimeLoss = detour.detourToPickup.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromPickup.getTravelTime() - timeBetween(start, stop0);
		double arrivalTime = stop0.getDepartureTime() + pickupTimeLoss + detour.detourToDropoff.getTravelTime();
		double dropoffTimeLoss = detour.detourToDropoff.getTravelTime() + STOP_DURATION;
		assertDetourTimeInfo(insertion, new DetourTimeInfo(new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
				new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}

	@Test
	void calculatePickupDetourTimeLoss_start_pickup_stop_dropoff_stop() {
		Waypoint.Start start = start(null, 5, link("start"));
		StopWaypoint stop0 = stop(10, link("stop0"));
		StopWaypoint stop1 = stop(200, link("stop1"));
		VehicleEntry entry = entry(start, stop0, stop1);
		var detour = detourData(10., 30., 100., 150.);
		var insertion = insertion(entry, 0, 1, detour);

		double departureTime = start.getDepartureTime() + detour.detourToPickup.getTravelTime() + STOP_DURATION;
		double pickupTimeLoss = detour.detourToPickup.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromPickup.getTravelTime() - timeBetween(start, stop0);
		double arrivalTime = stop0.getDepartureTime() + pickupTimeLoss + detour.detourToDropoff.getTravelTime();
		double dropoffTimeLoss = detour.detourToDropoff.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromDropoff.getTravelTime() - timeBetween(stop0, stop1);
		assertDetourTimeInfo(insertion, new DetourTimeInfo(new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
				new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}

	@Test
	void calculatePickupDetourTimeLoss_start_pickupNotAppended_stop_dropoffAppended_stop() {
		Waypoint.Start start = start(null, 5, fromLink);//not a STOP -> pickup cannot be appended
		StopWaypoint stop0 = stop(10, toLink);
		StopWaypoint stop1 = stop(200, link("stop1"));
		VehicleEntry entry = entry(start, stop0, stop1);
		var detour = detourData(0., 0., 0., 0.);//all unused
		var insertion = insertion(entry, 0, 1, detour);

		double departureTime = start.getDepartureTime() + STOP_DURATION;
		double pickupTimeLoss = STOP_DURATION;
		double arrivalTime = stop0.getArrivalTime() + pickupTimeLoss;
		double dropoffTimeLoss = 0;
		assertDetourTimeInfo(insertion, new DetourTimeInfo(new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
				new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}

	@Test
	void calculatePickupDetourTimeLoss_start_stop_pickupAppended_stop_dropoffAppended() {
		Waypoint.Start start = start(null, 5, link("start"));
		StopWaypoint stop0 = stop(10, fromLink);
		StopWaypoint stop1 = stop(200, toLink);
		VehicleEntry entry = entry(start, stop0, stop1);
		var detour = detourData(0., 0., 0., 0.);//all unused
		var insertion = insertion(entry, 1, 2, detour);

		double departureTime = stop0.getDepartureTime();
		double pickupTimeLoss = 0;
		double arrivalTime = stop1.getArrivalTime();
		double dropoffTimeLoss = 0;
		assertDetourTimeInfo(insertion, new DetourTimeInfo(new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
				new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}

	@Test
	void replacedDriveTimeEstimator() {
		Waypoint.Start start = start(null, 0, link("start"));
		StopWaypoint stop0 = stop(10, link("stop0"));
		StopWaypoint stop1 = stop(200, link("stop1"));
		VehicleEntry entry = entry(start, stop0, stop1);
		var detour = detourData(10., 30., 100., 150.);
		var insertion = insertion(entry, 0, 1, detour);

		double pickupDetourReplacedDriveEstimate = 33;
		double dropoffDetourReplacedDriveEstimate = 111;
		var replacedDriveTimeEstimates = ImmutableTable.<Link, Link, Double>builder()//
				.put(start.getLink(), stop0.getLink(), pickupDetourReplacedDriveEstimate)
				.put(stop0.getLink(), stop1.getLink(), dropoffDetourReplacedDriveEstimate)
				.build();

		var detourTimeCalculator = new InsertionDetourTimeCalculator(new DefaultStopTimeCalculator(STOP_DURATION),
				(from, to, departureTime) -> replacedDriveTimeEstimates.get(from, to));
		var actualDetourTimeInfo = detourTimeCalculator.calculateDetourTimeInfo(insertion.insertion,
				insertion.detourData, drtRequest);

		double departureTime = start.getDepartureTime() + detour.detourToPickup.getTravelTime() + STOP_DURATION;
		double pickupTimeLoss = detour.detourToPickup.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromPickup.getTravelTime() - pickupDetourReplacedDriveEstimate;
		double arrivalTime = stop0.getDepartureTime() + pickupTimeLoss + detour.detourToDropoff.getTravelTime();
		double dropoffTimeLoss = detour.detourToDropoff.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromDropoff.getTravelTime() - dropoffDetourReplacedDriveEstimate;
		assertThat(actualDetourTimeInfo).usingRecursiveComparison()
				.isEqualTo(new DetourTimeInfo(new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
						new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}

	private void assertDetourTimeInfo(InsertionWithDetourData insertion, DetourTimeInfo expected) {
		var detourTimeCalculator = new InsertionDetourTimeCalculator(new DefaultStopTimeCalculator(STOP_DURATION), null);
		var detourTimeInfo = detourTimeCalculator.calculateDetourTimeInfo(insertion.insertion, insertion.detourData, drtRequest);
		assertThat(detourTimeInfo).usingRecursiveComparison().isEqualTo(expected);
	}

	private Link link(String id) {
		return new FakeLink(Id.createLinkId(id));
	}

	private Waypoint.Start start(Task task, double time, Link link) {
		return new Waypoint.Start(task, link, time, loadType.getEmptyLoad());
	}

	private StopWaypoint stop(double beginTime, Link link) {
		return new StopWaypointImpl(new DefaultDrtStopTask(beginTime, beginTime + STOP_DURATION, link), loadType.getEmptyLoad(), loadType, false);
	}

	private VehicleEntry entry(Waypoint.Start start, StopWaypoint... stops) {
		List<Double> precedingStayTimes = Collections.nCopies(stops.length, 0.0);
		return new VehicleEntry(null, start, ImmutableList.copyOf(stops), null, precedingStayTimes, 0);
	}

	private InsertionDetourData detourData(double toPickupTT, double fromPickupTT, double toDropoffTT,
			double fromDropoffTT) {
		var toPickupDetour = new PathData(new Path(null, List.of(), toPickupTT, 0), 0);
		var fromPickupDetour = new PathData(new Path(null, List.of(), fromPickupTT, 0), 0);
		var toDropoffDetour = new PathData(new Path(null, List.of(), toDropoffTT, 0), 0);
		var fromDropoffDetour = new PathData(new Path(null, List.of(), fromDropoffTT, 0), 0);
		return new InsertionDetourData(toPickupDetour, fromPickupDetour, toDropoffDetour, fromDropoffDetour);
	}

	private InsertionWithDetourData insertion(VehicleEntry entry, int pickupIdx, int dropoffIdx,
			InsertionDetourData detour) {
		return new InsertionWithDetourData(new Insertion(drtRequest, entry, pickupIdx, dropoffIdx), detour, null);
	}

	private double timeBetween(Waypoint from, Waypoint to) {
		return to.getArrivalTime() - from.getDepartureTime();
	}

	/**
	 * A stop between pickup and dropoff that waits (here 50 s, e.g. for a prebooked passenger) absorbs that much of the delay
	 * of the pickup detour: it departs on time if it begins up to 50 s later.
	 */
	@Test
	void calculateRemainingPickupTimeLossAtDropoff_withCompressibleStop() {
		Waypoint.Start start = start(null, 5, link("start"));
		VehicleEntry entry = new VehicleEntry(null, start, ImmutableList.of(stop(50, link("stop0")), stop(150, link("stop1"))), null,
				List.of(0.0, 0.0), List.of(50.0, 0.0), 0);
		var pickupDetourInfo = new PickupDetourInfo(25, 25, 70);

		assertThat(InsertionDetourTimeCalculator.calculateRemainingPickupTimeLossAtDropoff(
				new Insertion(drtRequest, entry, 0, 1), pickupDetourInfo)).isEqualTo(20);
		// stays absorb before the arrival, the compression after it
		VehicleEntry withStay = new VehicleEntry(null, start, ImmutableList.of(stop(50, link("stop0")), stop(150, link("stop1"))),
				null, List.of(30.0, 0.0), List.of(50.0, 0.0), 0);
		assertThat(InsertionDetourTimeCalculator.calculateRemainingPickupTimeLossAtDropoff(
				new Insertion(drtRequest, withStay, 0, 1), pickupDetourInfo)).isEqualTo(0);
	}

	/**
	 * Alighting into the compressible stop itself (same link): the new passenger arrives with the vehicle, so the compression of
	 * that stop does not shorten the delay of the arrival, only of the departure.
	 */
	@Test
	void dropoffIntoACompressibleStop_arrivesWithTheFullDelay() {
		Waypoint.Start start = start(null, 5, link("start"));
		Link stopLink = toLink;
		StopWaypoint waiting = new StopWaypointImpl(new DefaultDrtStopTask(50, 150, stopLink), loadType.getEmptyLoad(), loadType,
				false); // begins at 50, waits until 150
		VehicleEntry entry = new VehicleEntry(null, start, ImmutableList.of(waiting), null, List.of(0.0), List.of(90.0), 0);
		var insertion = new Insertion(drtRequest, entry, 0, 1);
		var pickupDetourInfo = new PickupDetourInfo(25, 25, 70);

		var dropoff = new InsertionDetourTimeCalculator(new DefaultStopTimeCalculator(STOP_DURATION), null)
				.calcDropoffDetourInfo(insertion, 0, 0, pickupDetourInfo, drtRequest);

		assertThat(dropoff.vehicleArrivalTime).isEqualTo(50 + 70);
		// the stop still ends at 150: no delay on top of the remaining pickup loss (0)
		assertThat(InsertionDetourTimeCalculator.calculateRemainingPickupTimeLossAtDropoff(insertion, pickupDetourInfo)
				+ dropoff.dropoffTimeLoss).isEqualTo(0);

		// 150 s late: arrives at 200, compressed to its remaining 10 s, departs at 210, i.e. 60 s late
		var late = new PickupDetourInfo(25, 25, 150);
		var lateDropoff = new InsertionDetourTimeCalculator(new DefaultStopTimeCalculator(STOP_DURATION), null)
				.calcDropoffDetourInfo(insertion, 0, 0, late, drtRequest);
		assertThat(lateDropoff.vehicleArrivalTime).isEqualTo(200);
		assertThat(InsertionDetourTimeCalculator.calculateRemainingPickupTimeLossAtDropoff(insertion, late)
				+ lateDropoff.dropoffTimeLoss).isEqualTo(60);
	}

	/**
	 * Once a compressible stop absorbs the whole pickup loss, the stops after it cannot change the result (stays and
	 * compressible durations are not negative), so they are not read: schedules of a whole day hold about 1,000 stops,
	 * and the remaining loss is computed for every pickup and dropoff pair. The lists fail on any read past the absorbing
	 * stop.
	 */
	@Test
	void calculateRemainingPickupTimeLossAtDropoff_stopsReadingOnceTheLossIsAbsorbed() {
		Waypoint.Start start = start(null, 5, link("start"));
		int n = 1000;
		ImmutableList.Builder<StopWaypoint> stops = ImmutableList.builder();
		for (int i = 0; i < n; i++) {
			stops.add(stop(50 + 100 * i, link("stop" + i)));
		}
		// the first stop waits 80 s: its compression absorbs the 70 s loss
		List<Double> stays = readableUpTo(0, 0.0);
		List<Double> compressible = readableUpTo(0, 80.0);
		VehicleEntry entry = new VehicleEntry(null, start, stops.build(), null, stays, compressible, 0);
		var insertion = new Insertion(drtRequest, entry, 0, n);

		assertThat(InsertionDetourTimeCalculator.calculateRemainingPickupTimeLossAtDropoff(insertion,
				new PickupDetourInfo(25, 25, 70))).isEqualTo(0);
	}

	/** The given values at the first indices; any read past {@code lastReadable} fails. */
	private static List<Double> readableUpTo(int lastReadable, Double... values) {
		return new java.util.AbstractList<>() {
			@Override
			public Double get(int index) {
				if (index > lastReadable) {
					throw new AssertionError("read past the absorbing stop: " + index);
				}
				return values[index];
			}

			@Override
			public int size() {
				return 1000;
			}
		};
	}

	@Test
	void calculateRemainingPickupTimeLossAtDropoff_withPrecedingStayTimes() {
		// Test that preceding stay times between pickup and dropoff correctly reduce the pickup time loss
		// This is a regression test for the bug where the loop started at pickup.index + 1 instead of pickup.index
		Waypoint.Start start = start(null, 5, link("start"));
		StopWaypoint stop0 = stop(50, link("stop0")); // Prebooked stop with stay time before it
		StopWaypoint stop1 = stop(150, link("stop1")); // Another prebooked stop

		// Create entry with non-zero preceding stay times
		// 30s stay before stop0, 20s stay before stop1
		List<Double> precedingStayTimes = List.of(30.0, 20.0);
		VehicleEntry entry = new VehicleEntry(null, start, ImmutableList.of(stop0, stop1), null, precedingStayTimes, 0);

		var detour = detourData(10., 30., 40., 50.);
		var insertion = insertion(entry, 0, 1, detour);

		var detourTimeCalculator = new InsertionDetourTimeCalculator(new DefaultStopTimeCalculator(STOP_DURATION), null);
		var detourTimeInfo = detourTimeCalculator.calculateDetourTimeInfo(insertion.insertion, insertion.detourData, drtRequest);

		// Calculate expected values
		// IMPORTANT: replacedDriveTT already accounts for preceding stay time in its calculation!
		// replacedDriveTT = (stop0.beginTime - start.departureTime) - precedingStayTime(0) = (50 - 5) - 30 = 15
		double departureTime = start.getDepartureTime() + detour.detourToPickup.getTravelTime() + STOP_DURATION;
		// departureTime = 5 + 10 + 10 = 25

		double replacedDriveAtPickup = (stop0.getArrivalTime() - start.getDepartureTime()) - precedingStayTimes.getFirst();
		// replacedDriveAtPickup = (50 - 5) - 30 = 15
		double pickupTimeLoss = detour.detourToPickup.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromPickup.getTravelTime() - replacedDriveAtPickup;
		// pickupTimeLoss = 10 + 10 + 30 - 15 = 35

		// The key part: remaining pickup time loss should be reduced by the stay time at index 0 (30.0)
		double remainingPickupTimeLoss = Math.max(pickupTimeLoss - precedingStayTimes.get(0), 0.0);
		// remainingPickupTimeLoss = max(35 - 30, 0) = 5
		double arrivalTime = stop0.getDepartureTime() + remainingPickupTimeLoss + detour.detourToDropoff.getTravelTime();
		// arrivalTime = 60 + 5 + 40 = 105

		double replacedDriveAtDropoff = (stop1.getArrivalTime() - stop0.getDepartureTime()) - precedingStayTimes.get(1);
		// replacedDriveAtDropoff = (150 - 60) - 20 = 70
		double dropoffTimeLoss = detour.detourToDropoff.getTravelTime()
				+ STOP_DURATION
				+ detour.detourFromDropoff.getTravelTime() - replacedDriveAtDropoff;
		// dropoffTimeLoss = 40 + 10 + 50 - 70 = 30

		assertThat(detourTimeInfo).usingRecursiveComparison()
				.isEqualTo(new DetourTimeInfo(
						new PickupDetourInfo(departureTime, departureTime, pickupTimeLoss),
						new DropoffDetourInfo(arrivalTime, arrivalTime, dropoffTimeLoss)));
	}
}
