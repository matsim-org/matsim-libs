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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.events.handler.*;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.AgentWaitingForPtEvent;
import org.matsim.core.api.experimental.events.BoardingDeniedEvent;
import org.matsim.core.api.experimental.events.VehicleArrivesAtFacilityEvent;
import org.matsim.core.api.experimental.events.VehicleDepartsAtFacilityEvent;
import org.matsim.core.api.experimental.events.handler.AgentWaitingForPtEventHandler;
import org.matsim.core.api.experimental.events.handler.BoardingDeniedEventHandler;
import org.matsim.core.api.experimental.events.handler.VehicleArrivesAtFacilityEventHandler;
import org.matsim.core.api.experimental.events.handler.VehicleDepartsAtFacilityEventHandler;
import org.matsim.core.mobsim.qsim.pt.AbstractTransitDriverAgent;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.router.AnalysisMainModeIdentifier;
import org.matsim.core.router.StageActivityTypeIdentifier;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleCapacity;
import org.matsim.vehicles.Vehicles;

import java.util.*;

/**
 * Collects per-trip and per-vehicle transit records from the events of one iteration. Shared by the per-iteration
 * {@link PtStatsControllerListener} and the post-processing command, so both derive the stats the same way.
 * <p>
 * A trip runs from the first departure after a non-stage activity to the next non-stage activity. It is kept if the
 * {@link AnalysisMainModeIdentifier} maps its legs to one of the transit modes. Transit vehicles are those a
 * {@link TransitDriverStartsEvent} has started.
 */
public final class PtStatsCollector implements PersonDepartureEventHandler, PersonArrivalEventHandler, ActivityStartEventHandler,
	PersonStuckEventHandler, AgentWaitingForPtEventHandler, BoardingDeniedEventHandler, PersonEntersVehicleEventHandler,
	PersonLeavesVehicleEventHandler, PersonContinuesInVehicleEventHandler, LinkEnterEventHandler, TransitDriverStartsEventHandler, VehicleArrivesAtFacilityEventHandler,
	VehicleDepartsAtFacilityEventHandler, PersonMoneyEventHandler {

	private static final Logger log = LogManager.getLogger(PtStatsCollector.class);

	private final Network network;
	private final Vehicles transitVehicles;
	private final AnalysisMainModeIdentifier mainModeIdentifier;
	private final Set<String> transitModes;
	private final Set<String> farePartners;
	private final ScheduleHeadways headways;

	private final Map<Id<Person>, TripState> tripsInProgress = new HashMap<>();
	private final Map<Id<Person>, VehicleState> vehicleByDriver = new HashMap<>();
	private final Map<Id<Vehicle>, VehicleState> vehicles = new LinkedHashMap<>();
	private final List<PtTripRecord> trips = new ArrayList<>();
	private final Map<Anomaly, Integer> anomalyCounts = new EnumMap<>(Anomaly.class);
	/** Completed transit trips without a schedule delay, see {@link PtCustomerStats#SCHEDULE_DELAY_MEAN}. */
	private int tripsWithoutScheduleDelay;
	private double fareSum;
	private final PtStatsData.Delays.Tally arrivalDelays = new PtStatsData.Delays.Tally();
	private final PtStatsData.Delays.Tally departureDelays = new PtStatsData.Delays.Tally();

	/**
	 * @param transitModes main modes that count as transit
	 * @param farePartners transaction partners whose money events count as fare, refunds included
	 *                     ({@code transit.farePartners}, the transit modes by default)
	 * @param schedule     the scheduled departures, for the schedule delay; its headways are computed once here
	 */
	public PtStatsCollector(Network network, Vehicles transitVehicles, TransitSchedule schedule, AnalysisMainModeIdentifier mainModeIdentifier,
							Set<String> transitModes, Set<String> farePartners) {
		this.headways = new ScheduleHeadways(schedule);
		this.network = network;
		this.transitVehicles = transitVehicles;
		this.mainModeIdentifier = mainModeIdentifier;
		this.transitModes = Set.copyOf(transitModes);
		this.farePartners = Set.copyOf(farePartners);
	}

	@Override
	public void reset(int iteration) {
		tripsInProgress.clear();
		vehicleByDriver.clear();
		vehicles.clear();
		trips.clear();
		anomalyCounts.clear();
		tripsWithoutScheduleDelay = 0;
		fareSum = 0;
		arrivalDelays.clear();
		departureDelays.clear();
	}

	/**
	 * Call once after the last event of the iteration; it also logs the summary of skipped events. Trips still in progress
	 * are not included.
	 */
	public PtStatsData getData() {
		logAnomalySummary();
		List<PtVehicleRecord> vehicleRecords = vehicles.values().stream().map(VehicleState::toRecord).toList();
		int unfinished = vehicleRecords.stream().mapToInt(PtVehicleRecord::unfinishedDepartures).sum();
		if (unfinished > 0) {
			log.warn("PT stats: {} scheduled departures had not arrived when the iteration ended; they are closed at the last time their vehicle was observed.",
				unfinished);
		}
		if (tripsWithoutScheduleDelay > 0) {
			log.warn("PT stats: {} completed transit trips have no schedule delay (first boarding not at a scheduled stop of the schedule, "
				+ "or the line serves that stop only once); they are left out of the scheduleDelay columns.", tripsWithoutScheduleDelay);
		}
		return new PtStatsData(List.copyOf(trips), vehicleRecords, fareSum, arrivalDelays.toDelays(),
			departureDelays.toDelays());
	}

	// ---- transit vehicles ----

	@Override
	public void handleEvent(TransitDriverStartsEvent event) {
		VehicleState vehicle = vehicle(event.getVehicleId());
		boolean turnAround = event.getTransitLineId().toString().equals(AbstractTransitDriverAgent.TURN_AROUND_ID);
		vehicle.startDeparture(event.getTime(), !turnAround);
		vehicle.lineId = event.getTransitLineId();
		vehicle.routeId = event.getTransitRouteId();
		vehicle.departureId = event.getDepartureId();
		vehicle.facilityId = null;
		vehicleByDriver.put(event.getDriverId(), vehicle);
	}

	private VehicleState vehicle(Id<Vehicle> vehicleId) {
		return vehicles.computeIfAbsent(vehicleId, id -> new VehicleState(id, capacity(id)));
	}

	private int capacity(Id<Vehicle> vehicleId) {
		Vehicle vehicle = transitVehicles.getVehicles().get(vehicleId);
		if (vehicle == null) {
			// unreachable in a run (the QSim cannot create a transit vehicle missing from the transit vehicles), so in practice
			// the events and the transit vehicles file given to the pt-stats command do not match
			throw new IllegalStateException("Transit vehicle " + vehicleId + " started by a transit driver is not in the transit vehicles; "
				+ "do the events and the transit vehicles file come from the same run?");
		}
		VehicleCapacity capacity = vehicle.getType().getCapacity();
		return capacity.getSeats() + capacity.getStandingRoom();
	}

	@Override
	public void handleEvent(LinkEnterEvent event) {
		VehicleState vehicle = vehicles.get(event.getVehicleId());
		if (vehicle == null) {
			return; // not a transit vehicle
		}
		double length = network.getLinks().get(event.getLinkId()).getLength();
		vehicle.observe(event.getTime());
		vehicle.drive(length);
		for (TripState passenger : vehicle.passengers) {
			passenger.legDistance += length;
		}
	}

	@Override
	public void handleEvent(VehicleArrivesAtFacilityEvent event) {
		observe(event.getVehicleId(), event.getTime());
		VehicleState vehicle = vehicles.get(event.getVehicleId());
		if (vehicle != null) {
			vehicle.facilityId = event.getFacilityId(); // passengers board while the vehicle is at this facility
		}
		arrivalDelays.add(event.getDelay());
	}

	@Override
	public void handleEvent(VehicleDepartsAtFacilityEvent event) {
		observe(event.getVehicleId(), event.getTime());
		departureDelays.add(event.getDelay());
	}

	private void observe(Id<Vehicle> vehicleId, double time) {
		VehicleState vehicle = vehicles.get(vehicleId);
		if (vehicle != null) {
			vehicle.observe(time);
		}
	}

	// ---- passengers ----

	@Override
	public void handleEvent(PersonDepartureEvent event) {
		if (vehicleByDriver.containsKey(event.getPersonId())) {
			return;
		}
		TripState trip = tripsInProgress.computeIfAbsent(event.getPersonId(),
			id -> new TripState(id, event.getTime(), event.getLinkId()));
		Leg leg = PopulationUtils.createLeg(event.getLegMode());
		TripStructureUtils.setRoutingMode(leg, event.getRoutingMode());
		trip.legs.add(leg);
	}

	@Override
	public void handleEvent(AgentWaitingForPtEvent event) {
		TripState trip = tripOrNull(event.getPersonId(), event);
		if (trip != null) {
			trip.waitStartTime = event.getTime();
		}
	}

	@Override
	public void handleEvent(BoardingDeniedEvent event) {
		TripState trip = tripOrNull(event.getPersonId(), event);
		if (trip != null) {
			trip.deniedBoardings++;
		}
	}

	@Override
	public void handleEvent(PersonEntersVehicleEvent event) {
		VehicleState vehicle = vehicles.get(event.getVehicleId());
		if (vehicle == null || vehicleByDriver.containsKey(event.getPersonId())) {
			return; // not a transit vehicle, or its driver
		}
		TripState trip = tripOrNull(event.getPersonId(), event);
		if (trip == null) {
			return;
		}
		if (trip.boardings == 0) {
			trip.scheduleDelay = vehicle.scheduleDelay(headways, event.getTime());
		}
		trip.boardings++;
		trip.boardingTime = event.getTime();
		trip.legDistance = 0;
		trip.board(vehicle);
	}

	/**
	 * A chained departure: the passenger stays seated while the ride goes on as another vehicle. It is the same leg, so
	 * no boarding or wait. The event can come before the new vehicle's driver starts.
	 */
	@Override
	public void handleEvent(PersonContinuesInVehicleEvent event) {
		TripState trip = tripOrNull(event.getPersonId(), event);
		if (trip == null) {
			return;
		}
		trip.alight();
		trip.board(vehicle(event.getVehicleId()));
	}

	@Override
	public void handleEvent(PersonLeavesVehicleEvent event) {
		VehicleState vehicle = vehicles.get(event.getVehicleId());
		if (vehicle == null || vehicleByDriver.containsKey(event.getPersonId())) {
			return;
		}
		TripState trip = tripOrNull(event.getPersonId(), event);
		if (trip == null) {
			return;
		}
		if (trip.vehicle != vehicle) {
			anomaly(Anomaly.LEFT_VEHICLE_NOT_IN_IT, event.getPersonId() + " left transit vehicle " + event.getVehicleId() + ": " + event);
			return;
		}
		trip.alight();
		trip.ptLegs.add(new PtLegRecord(trip.waitStartTime, trip.boardingTime, event.getTime(), trip.legDistance));
		trip.waitStartTime = Double.NaN;
	}

	@Override
	public void handleEvent(PersonArrivalEvent event) {
		VehicleState vehicle = vehicleByDriver.get(event.getPersonId());
		if (vehicle != null) {
			vehicle.endDeparture(event.getTime());
			return;
		}
		TripState trip = tripsInProgress.get(event.getPersonId());
		if (trip != null) {
			trip.arrivalTime = event.getTime();
			trip.arrivalLinkId = event.getLinkId();
		}
	}

	@Override
	public void handleEvent(ActivityStartEvent event) {
		if (StageActivityTypeIdentifier.isStageActivity(event.getActType())) {
			return;
		}
		TripState trip = tripsInProgress.remove(event.getPersonId());
		if (trip != null) {
			finish(trip, true);
		}
	}

	@Override
	public void handleEvent(PersonStuckEvent event) {
		TripState trip = tripsInProgress.remove(event.getPersonId());
		if (trip != null) {
			trip.alight();
			finish(trip, false);
		}
	}

	@Override
	public void handleEvent(PersonMoneyEvent event) {
		if (event.getTransactionPartner() != null && farePartners.contains(event.getTransactionPartner())) {
			// the person pays, so the amount is negative; for the operator it is income
			fareSum -= event.getAmount();
		}
	}

	private void finish(TripState trip, boolean completed) {
		if (!transitModes.contains(mainModeIdentifier.identifyMainMode(trip.legs))) {
			return;
		}
		if (completed && !trip.ptLegs.isEmpty() && Double.isNaN(trip.scheduleDelay)) {
			tripsWithoutScheduleDelay++;
		}
		trips.add(new PtTripRecord(trip.personId, trip.departureTime, completed ? trip.arrivalTime : Double.NaN, trip.departureLinkId,
			completed ? trip.arrivalLinkId : null, completed, List.copyOf(trip.ptLegs), trip.boardings, trip.deniedBoardings,
			trip.scheduleDelay));
	}

	/** The person's trip in progress, or null after recording an {@link Anomaly#NO_TRIP_IN_PROGRESS}; the caller skips the event. */
	private TripState tripOrNull(Id<Person> personId, Event event) {
		TripState trip = tripsInProgress.get(personId);
		if (trip == null) {
			anomaly(Anomaly.NO_TRIP_IN_PROGRESS, personId + " at " + event);
		}
		return trip;
	}

	/** Counts the anomaly and logs only the first of each kind per iteration; the rest is in the summary. */
	private void anomaly(Anomaly kind, String details) {
		if (anomalyCounts.merge(kind, 1, Integer::sum) == 1) {
			log.warn("PT stats skip events that do not fit the sequence of an iteration: {} ({}). Further ones of this kind are only counted.",
				kind.description, details);
		}
	}

	/** Events skipped as this kind of anomaly in the current iteration. */
	int anomalyCount(Anomaly kind) {
		return anomalyCounts.getOrDefault(kind, 0);
	}

	private void logAnomalySummary() {
		anomalyCounts.forEach((kind, count) -> log.warn("PT stats skipped {} events in this iteration: {}", count, kind.description));
	}

	/** Events the collector cannot place and skips. */
	enum Anomaly {
		NO_TRIP_IN_PROGRESS("no trip in progress for the person"),
		LEFT_VEHICLE_NOT_IN_IT("person left a transit vehicle without being in it");

		final String description;

		Anomaly(String description) {
			this.description = description;
		}
	}

	private static final class TripState {
		final Id<Person> personId;
		final double departureTime;
		final Id<Link> departureLinkId;
		final List<Leg> legs = new ArrayList<>();
		final List<PtLegRecord> ptLegs = new ArrayList<>();
		double arrivalTime = Double.NaN;
		Id<Link> arrivalLinkId;
		double waitStartTime = Double.NaN;
		double boardingTime = Double.NaN;
		double legDistance;
		int boardings;
		int deniedBoardings;
		/** Half the scheduled headway at the first boarding, NaN if unknown. */
		double scheduleDelay = Double.NaN;
		/** The transit vehicle the passenger is in, null between rides. */
		VehicleState vehicle;

		TripState(Id<Person> personId, double departureTime, Id<Link> departureLinkId) {
			this.personId = personId;
			this.departureTime = departureTime;
			this.departureLinkId = departureLinkId;
		}

		void board(VehicleState vehicle) {
			this.vehicle = vehicle;
			vehicle.passengers.add(this);
		}

		void alight() {
			if (vehicle != null) {
				vehicle.passengers.remove(this);
				vehicle = null;
			}
		}
	}

	private static final class VehicleState {
		final Id<Vehicle> vehicleId;
		final int capacity;
		final Set<TripState> passengers = new LinkedHashSet<>();
		double firstStartTime = Double.NaN;
		double lastEndTime = Double.NaN;
		double revenueDuration;
		int departures;
		double distance;
		double emptyDistance;
		double passengerDistance;
		double seatDistance;
		double departureStartTime = Double.NaN;
		boolean revenueDeparture;
		/** A driver has started and not yet arrived. */
		boolean departureOpen;
		/** Time of the latest event of this vehicle or its driver. */
		double lastObservedTime = Double.NEGATIVE_INFINITY;
		/** The current departure; null before a driver has started. */
		Id<TransitLine> lineId;
		Id<TransitRoute> routeId;
		Id<Departure> departureId;
		/** The facility the vehicle arrived at last in this departure; null before its first stop. */
		Id<TransitStopFacility> facilityId;

		VehicleState(Id<Vehicle> vehicleId, int capacity) {
			this.vehicleId = vehicleId;
			this.capacity = capacity;
		}

		void startDeparture(double time, boolean revenue) {
			if (Double.isNaN(firstStartTime)) {
				firstStartTime = time;
			}
			departureStartTime = time;
			revenueDeparture = revenue;
			departureOpen = true;
			observe(time);
			if (revenue) {
				departures++;
			}
		}

		void endDeparture(double time) {
			if (revenueDeparture) {
				revenueDuration += time - departureStartTime;
			}
			lastEndTime = time;
			departureOpen = false;
			observe(time);
		}

		/** Records that the vehicle was seen alive at this time. */
		void observe(double time) {
			lastObservedTime = Math.max(lastObservedTime, time);
		}

		/** Half the scheduled headway of the current departure at the facility it stands at, NaN if not known. */
		double scheduleDelay(ScheduleHeadways headways, double boardingTime) {
			if (lineId == null || facilityId == null) {
				return Double.NaN;
			}
			return headways.scheduleDelay(lineId, routeId, departureId, facilityId, boardingTime);
		}

		void drive(double length) {
			distance += length;
			if (passengers.isEmpty()) {
				emptyDistance += length;
			}
			passengerDistance += length * passengers.size();
			seatDistance += length * capacity;
		}

		/**
		 * A departure still running (the simulation ended first) is closed at the last time the vehicle was observed; it counts
		 * in {@code unfinishedDepartures} if it is a scheduled one. Does not change the state.
		 */
		PtVehicleRecord toRecord() {
			double endTime = lastEndTime;
			double revenue = revenueDuration;
			int unfinished = 0;
			if (departureOpen) {
				endTime = lastObservedTime;
				if (revenueDeparture) {
					revenue += lastObservedTime - departureStartTime;
					unfinished = 1;
				}
			}
			return new PtVehicleRecord(vehicleId, firstStartTime, endTime, revenue, departures, unfinished, distance, emptyDistance,
				passengerDistance, seatDistance);
		}
	}
}
