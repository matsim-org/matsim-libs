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
package org.matsim.contrib.drt.extension.insertion.objectives;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.optimizer.StopWaypoint;
import org.matsim.contrib.drt.optimizer.StopWaypointImpl;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.Waypoint;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DetourTimeInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DropoffDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.PickupDetourInfo;
import org.matsim.contrib.drt.optimizer.insertion.InsertionGenerator.Insertion;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.optimizer.Request;
import org.matsim.testcases.fakes.FakeLink;

import com.google.common.collect.ImmutableList;

public class PassengerDelayObjectiveTest {
	private final IntegerLoadType loadType = new IntegerLoadType("passengers");

	/**
	 * A stop before the dropoff of an onboard passenger waits 50 s for its departure. A pickup detour of 70 s therefore delays
	 * that passenger by only 20 s.
	 */
	@Test
	void compressibleStopAbsorbsDelayOfLaterPassengers() {
		DrtRequest newRequest = request("new", 0);
		DrtRequest onboard = request("onboard", 0);

		var waitingStop = new DefaultDrtStopTask(100, 200, new FakeLink(Id.createLinkId("l0")));
		var dropoffStop = new DefaultDrtStopTask(300, 330, new FakeLink(Id.createLinkId("l1")));
		dropoffStop.addDropoffRequest(AcceptedDrtRequest.createFromOriginalRequest(onboard, 0));

		var start = new Waypoint.Start(null, new FakeLink(Id.createLinkId("s")), 0, loadType.getEmptyLoad());
		ImmutableList<StopWaypoint> stops = ImmutableList.of(
				new StopWaypointImpl(waitingStop, loadType.getEmptyLoad(), loadType, false),
				new StopWaypointImpl(dropoffStop, loadType.getEmptyLoad(), loadType, false));

		var detour = new DetourTimeInfo(new PickupDetourInfo(0, 0, 70), new DropoffDetourInfo(0, 0, 0));
		var objective = new PassengerDelayObjective(0, 1);

		VehicleEntry withoutCompression = new VehicleEntry(null, start, stops, null, List.of(0.0, 0.0), 0);
		assertThat(objective.calculateObjective(newRequest, new Insertion(newRequest, withoutCompression, 0, 2), detour))
				.isEqualTo(70);

		VehicleEntry withCompression = new VehicleEntry(null, start, stops, null, List.of(0.0, 0.0), List.of(50.0, 0.0), 0);
		assertThat(objective.calculateObjective(newRequest, new Insertion(newRequest, withCompression, 0, 2), detour))
				.isEqualTo(20);
	}

	private static DrtRequest request(String id, double earliestDepartureTime) {
		return DrtRequest.newBuilder()
				.id(Id.create(id, Request.class))
				.earliestDepartureTime(earliestDepartureTime)
				.passengerIds(List.of(Id.createPersonId(id)))
				.build();
	}
}
