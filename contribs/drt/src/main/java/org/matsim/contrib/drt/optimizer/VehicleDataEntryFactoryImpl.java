/* *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2018 by the members listed in the COPYING,        *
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

package org.matsim.contrib.drt.optimizer;

import com.google.common.collect.ImmutableList;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.schedule.DrtCapacityChangeTask;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.contrib.dvrp.optimizer.Request;
import org.matsim.contrib.dvrp.schedule.*;
import org.matsim.contrib.dvrp.schedule.Schedule.ScheduleStatus;
import org.matsim.contrib.dvrp.tracker.OnlineDriveTaskTracker;
import org.matsim.contrib.dvrp.util.LinkTimePair;

import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.matsim.contrib.drt.schedule.DrtTaskBaseType.*;

/**
 * @author michalm
 */
public class VehicleDataEntryFactoryImpl implements VehicleEntry.EntryFactory {

	private final DvrpLoadType loadType;
	private final StopWaypointFactory stopWaypointFactory;
	@Nullable
	private final ScheduleTimingUpdater.StayTaskEndTimeCalculator stopEndTimeCalculator;

	/** No stop is considered compressible (see {@link VehicleEntry#getCompressibleStopDuration}). */
	public VehicleDataEntryFactoryImpl(DvrpLoadType loadType, StopWaypointFactory stopWaypointFactory) {
		this(loadType, stopWaypointFactory, null);
	}

	/**
	 * @param stopEndTimeCalculator the end time calculator of the schedule timing updater; it tells by how much a stop ends
	 *                              earlier relative to its begin when it begins later (a stop that waits, e.g. for a prebooked
	 *                              passenger), which is slack for the insertion. Null: no stop is compressible.
	 */
	public VehicleDataEntryFactoryImpl(DvrpLoadType loadType, StopWaypointFactory stopWaypointFactory,
			@Nullable ScheduleTimingUpdater.StayTaskEndTimeCalculator stopEndTimeCalculator) {
		this.loadType = loadType;
		this.stopWaypointFactory = stopWaypointFactory;
		this.stopEndTimeCalculator = stopEndTimeCalculator;
	}

	public VehicleEntry create(DvrpVehicle vehicle, double currentTime) {
		Schedule schedule = vehicle.getSchedule();
		final LinkTimePair start;
		final Task startTask;
		int nextTaskIdx;
		if (schedule.getStatus() == ScheduleStatus.STARTED) {
			startTask = schedule.getCurrentTask();
			start = switch (getBaseTypeOrElseThrow(startTask)) {
				case DRIVE -> {
					var driveTask = (DriveTask)startTask;
					var diversionPoint = ((OnlineDriveTaskTracker)driveTask.getTaskTracker()).getDiversionPoint();
					yield diversionPoint != null ? diversionPoint : //diversion possible
							new LinkTimePair(driveTask.getPath().getToLink(),
									driveTask.getEndTime());// too late for diversion
				}
				case STOP -> new LinkTimePair(((DrtStopTask)startTask).getLink(), startTask.getEndTime());
				case STAY -> new LinkTimePair(((StayTask)startTask).getLink(), currentTime);
			};

			nextTaskIdx = startTask.getTaskIdx() + 1;
		} else if (schedule.getStatus() == ScheduleStatus.COMPLETED) { 
			return null; // not available for dispatching anymore
		} else { // PLANNED
			start = new LinkTimePair(vehicle.getStartLink(), vehicle.getServiceBeginTime());
			startTask = null;
			nextTaskIdx = 0;
		}

		List<? extends Task> tasks = schedule.getTasks();
		List<DrtStopTask> stopTasks = new ArrayList<>();

		// find stop tasks and note down stay time before each task
		double accumulatedStayTime = 0.0;
		if (startTask != null && STAY.isBaseTypeOf(startTask)) {
			accumulatedStayTime = Math.max(0.0, startTask.getEndTime() - currentTime);
		}

		List<Double> precedingStayTimes = new ArrayList<>();

		for (Task task : tasks.subList(nextTaskIdx, tasks.size())) {
			if (STAY.isBaseTypeOf(task)) {
				accumulatedStayTime += task.getEndTime() - task.getBeginTime();
			} else if (STOP.isBaseTypeOf(task)) {
				stopTasks.add((DrtStopTask)task);
				precedingStayTimes.add(accumulatedStayTime);
				accumulatedStayTime = 0.0;
			}
		}

		StopWaypoint[] stops = new StopWaypoint[stopTasks.size()];
		DvrpLoad outgoingOccupancy = loadType.getEmptyLoad();

		for (int i = stops.length - 1; i >= 0; i--) {
				StopWaypoint s = stops[i] = stopWaypointFactory.createStopWaypoint(stopTasks.get(i), outgoingOccupancy);
				outgoingOccupancy = s.getOutgoingOccupancy().subtract(s.getOccupancyChange());
		}

		StopWaypoint startStop = null;
		if(startTask != null && STOP.isBaseTypeOf(startTask)) {
			if(startTask instanceof DrtCapacityChangeTask capacityChangeTask) {
				startStop = stopWaypointFactory.createStopWaypoint(capacityChangeTask, loadType.getEmptyLoad());
			} else {
				startStop = stopWaypointFactory.createStopWaypoint((DrtStopTask) startTask, outgoingOccupancy);
			}
		}

		List<Double> compressibleStopDurations = compressibleStopDurations(vehicle, stopTasks);
		var slackTimes = computeSlackTimes(vehicle, currentTime, stops, startStop, precedingStayTimes, compressibleStopDurations);

		return new VehicleEntry(vehicle, new Waypoint.Start(startTask, start.link, start.time, outgoingOccupancy),
				ImmutableList.copyOf(stops), slackTimes, precedingStayTimes, compressibleStopDurations, currentTime);
	}

	/**
	 * For each stop, how long it takes if it began at its planned end (as the schedule timing updater would shift it), subtracted
	 * from its planned duration: the part of the stop that is waiting. Null if compression is not considered.
	 */
	@Nullable
	private List<Double> compressibleStopDurations(DvrpVehicle vehicle, List<DrtStopTask> stopTasks) {
		if (stopEndTimeCalculator == null) {
			return null;
		}
		List<Double> compressible = new ArrayList<>(stopTasks.size());
		for (DrtStopTask task : stopTasks) {
			if (task instanceof DrtCapacityChangeTask) {
				compressible.add(0.0);
				continue;
			}
			double plannedDuration = task.getEndTime() - task.getBeginTime();
			double durationIfLate = stopEndTimeCalculator.calcNewEndTime(vehicle, task, task.getEndTime()) - task.getEndTime();
			compressible.add(Math.max(0, plannedDuration - durationIfLate));
		}
		return compressible;
	}

	/**
	 * Computes the slack time for each insertion point: the maximum delay that can be introduced there without
	 * violating any constraint of the stops downstream or the vehicle's service end time.
	 * <p>
	 * Two kinds of constraints are treated differently:
	 * <ul>
	 *     <li>Time windows (latest arrival/departure) and the service end time bind any delay introduced upstream of
	 *     the stop, so they propagate backwards as a running minimum.</li>
	 *     <li>The max ride duration of a request binds only delays introduced <em>after</em> its pickup. A delay
	 *     introduced before the pickup shifts pickup and dropoff alike and does not prolong the ride. Requests that
	 *     are already on board (or are being picked up at the ongoing start stop) bind all insertion points up to
	 *     their dropoff, including the start.</li>
	 * </ul>
	 * Stay times before a stop absorb delays for both kinds of constraints.
	 * <p>
	 * A vehicle running late (e.g. due to congestion, or a request accepted with a soft constraint violation) has a
	 * negative slack. The reported slack per insertion point is capped at 0, so insertions without time loss stay
	 * feasible. The running value itself stays uncapped, so that an upstream stay time first absorbs the existing
	 * delay before it creates new slack.
	 */
	static double[] computeSlackTimes(DvrpVehicle vehicle, double now, StopWaypoint[] stops, StopWaypoint start,
									  List<Double> precedingStayTimes) {
		return computeSlackTimes(vehicle, now, stops, start, precedingStayTimes, null);
	}

	/**
	 * Slack for each insertion point: how much later the vehicle may get there without violating a constraint further on. A
	 * stay before a stop absorbs delay before its arrival; a compressible stop (it waits) absorbs delay between its arrival and
	 * its departure, so it relaxes the departure constraints of this stop and of the later ones, and the ride duration of
	 * passengers alighting later, but not its own latest arrival nor the ride of passengers alighting at it.
	 */
	static double[] computeSlackTimes(DvrpVehicle vehicle, double now, StopWaypoint[] stops, StopWaypoint start,
									  List<Double> precedingStayTimes, @Nullable List<Double> compressibleStopDurations) {
		double[] slackTimes = new double[stops.length + 2];

		//vehicle
		double timeWindowSlack = calcVehicleSlackTime(vehicle, now);
		slackTimes[stops.length + 1] = timeWindowSlack;

		// Ride slack of the requests whose ride spans the current insertion point. Each entry stores the remaining
		// ride slack minus the stay time accumulated (backwards) up to its dropoff, so that its slack at the current
		// insertion point is entry + accumulatedStayTime.
		Map<Id<Request>, Double> rideSlackOffsets = new HashMap<>();
		double accumulatedStayTime = 0.0;

		//stops
		for (int i = stops.length - 1; i >= 0; i--) {
			StopWaypoint stop = stops[i];

			// Check time window constraints at this stop; a delay of the arrival reaches the departure reduced by the
			// compressible duration
			double compressible = compressibleStopDurations == null ? 0 : compressibleStopDurations.get(i);
			timeWindowSlack = Math.min(stop.getLatestDepartureTime() - stop.getTask().getEndTime(), timeWindowSlack) + compressible;
			timeWindowSlack = Math.min(stop.getLatestArrivalTime() - stop.getTask().getBeginTime(), timeWindowSlack);

			// the compression absorbs delay for passengers alighting later, not for those alighting here (on arrival)
			accumulatedStayTime += compressible;

			// Ride duration constraints of passengers dropping off at this stop start to bind here ...
			for (AcceptedDrtRequest req : stop.getTask().getDropoffRequests().values()) {
				if (req.getMaxRideDuration() == Double.POSITIVE_INFINITY) {
					continue; // ride duration not constrained (default)
				}
				double plannedPickupTime = req.getRequestTiming().getPlannedPickupTime().orElseThrow(()
						-> new IllegalStateException("Accepted request should have a (planned) pickup time at this point."));
				double plannedDropoffTime = req.getRequestTiming().getPlannedDropoffTime().orElseThrow(()
						-> new IllegalStateException("Accepted request should have a (planned) dropoff time at this point."));
				double currentRideDuration = plannedDropoffTime - plannedPickupTime;
				double currentRideSlack = Math.max(0, req.getMaxRideDuration() - currentRideDuration);
				rideSlackOffsets.put(req.getId(), currentRideSlack - accumulatedStayTime);
			}

			// ... and stop binding before the stop where they are picked up
			if (!rideSlackOffsets.isEmpty()) {
				for (Id<Request> pickedUp : stop.getTask().getPickupRequests().keySet()) {
					rideSlackOffsets.remove(pickedUp);
				}
			}

			double stayTime = precedingStayTimes.get(i); // reset slack before prebooked request
			timeWindowSlack += stayTime;
			accumulatedStayTime += stayTime;
			slackTimes[i + 1] = Math.max(0, Math.min(timeWindowSlack, minRideSlack(rideSlackOffsets, accumulatedStayTime)));
		}

		// start: the remaining ride constraints belong to passengers already on board
		double slackTime = Math.min(timeWindowSlack, minRideSlack(rideSlackOffsets, accumulatedStayTime));
		slackTimes[0] = Math.max(0, start == null ? slackTime :
			Math.min(start.getLatestDepartureTime() - start.getTask().getEndTime(), slackTime));

		return slackTimes;
	}

	private static double minRideSlack(Map<Id<Request>, Double> rideSlackOffsets, double accumulatedStayTime) {
		if (rideSlackOffsets.isEmpty()) {
			return Double.POSITIVE_INFINITY;
		}
		double min = Double.POSITIVE_INFINITY;
		for (double offset : rideSlackOffsets.values()) {
			min = Math.min(min, offset);
		}
		return min + accumulatedStayTime;
	}

	static double calcVehicleSlackTime(DvrpVehicle vehicle, double now) {
		var lastTask = Schedules.getLastTask(vehicle.getSchedule());
		//if the last task is started, take 'now', otherwise take the planned begin time
		double availableFromTime = Math.max(lastTask.getBeginTime(), now);
		//for an already delayed vehicle, assume slack is 0 (instead of a negative number)
		return Math.max(0, vehicle.getServiceEndTime() - availableFromTime);
	}
}
