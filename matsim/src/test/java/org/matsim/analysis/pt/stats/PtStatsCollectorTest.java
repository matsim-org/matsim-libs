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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.AgentWaitingForPtEvent;
import org.matsim.core.api.experimental.events.BoardingDeniedEvent;
import org.matsim.core.api.experimental.events.VehicleArrivesAtFacilityEvent;
import org.matsim.core.api.experimental.events.VehicleDepartsAtFacilityEvent;
import org.matsim.core.mobsim.qsim.pt.AbstractTransitDriverAgent;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.DefaultAnalysisMainModeIdentifier;
import org.matsim.pt.PtConstants;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.vehicles.Vehicles;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PtStatsCollectorTest {

	private static final Id<Link> HOME = Id.createLinkId("home");
	private static final Id<Link> STOP_A = Id.createLinkId("stopA");
	private static final Id<Link> STOP_B = Id.createLinkId("stopB");
	private static final Id<Link> WORK = Id.createLinkId("work");
	private static final Id<Vehicle> BUS = Id.createVehicleId("bus");
	private static final Id<Vehicle> NEXT_BUS = Id.createVehicleId("next bus");
	private static final Id<Person> DRIVER = Id.createPersonId("driver");
	private static final int BUS_CAPACITY = 3;

	private PtStatsCollector collector;
	private Network network;
	private Vehicles transitVehicles;

	@BeforeEach
	void setUp() {
		network = NetworkUtils.createNetwork();
		Node n0 = NetworkUtils.createAndAddNode(network, Id.createNodeId("0"), new Coord(0, 0));
		Node n1 = NetworkUtils.createAndAddNode(network, Id.createNodeId("1"), new Coord(100, 0));
		Node n2 = NetworkUtils.createAndAddNode(network, Id.createNodeId("2"), new Coord(1100, 0));
		Node n3 = NetworkUtils.createAndAddNode(network, Id.createNodeId("3"), new Coord(1600, 0));
		NetworkUtils.createAndAddLink(network, HOME, n0, n1, 200, 10, 1000, 1);
		NetworkUtils.createAndAddLink(network, STOP_A, n1, n2, 1000, 10, 1000, 1);
		NetworkUtils.createAndAddLink(network, STOP_B, n2, n3, 500, 10, 1000, 1);
		NetworkUtils.createAndAddLink(network, WORK, n3, n0, 100, 10, 1000, 1);

		transitVehicles = VehicleUtils.createVehiclesContainer();
		VehicleType busType = VehicleUtils.createVehicleType(Id.create("bus", VehicleType.class));
		busType.getCapacity().setSeats(2);
		busType.getCapacity().setStandingRoom(BUS_CAPACITY - 2);
		transitVehicles.addVehicleType(busType);
		transitVehicles.addVehicle(VehicleUtils.createVehicle(BUS, busType));
		transitVehicles.addVehicle(VehicleUtils.createVehicle(NEXT_BUS, busType));

		this.network = network;
		this.transitVehicles = transitVehicles;
		collector = collectorWithFarePartners(Set.of(TransportMode.pt));
	}

	private PtStatsCollector collectorWithFarePartners(Set<String> farePartners) {
		return new PtStatsCollector(network, transitVehicles, schedule(), new DefaultAnalysisMainModeIdentifier(), Set.of(TransportMode.pt),
			farePartners);
	}

	/** Line "line" with route "line" stopping at facility "a" at 1000 (departure "d1") and 1600 (departure "d2"). */
	private static TransitSchedule schedule() {
		TransitSchedule schedule = ScenarioUtils.createScenario(ConfigUtils.createConfig()).getTransitSchedule();
		TransitScheduleFactory factory = schedule.getFactory();
		TransitStopFacility stop = factory.createTransitStopFacility(Id.create("a", TransitStopFacility.class), new Coord(0, 0), false);
		schedule.addStopFacility(stop);
		TransitRoute route = factory.createTransitRoute(Id.create("line", TransitRoute.class), null,
			List.of(factory.createTransitRouteStop(stop, 0, 0)), "bus");
		route.addDeparture(factory.createDeparture(Id.create("d1", Departure.class), 1000));
		route.addDeparture(factory.createDeparture(Id.create("d2", Departure.class), 1600));
		TransitLine line = factory.createTransitLine(Id.create("line", TransitLine.class));
		line.addRoute(route);
		schedule.addTransitLine(line);
		return schedule;
	}

	@Test
	void passengerBoarding_recordsScheduleDelayOfTheBoardedDeparture() {
		Id<Person> passenger = Id.createPersonId("passenger");
		Id<TransitStopFacility> stop = Id.create("a", TransitStopFacility.class);
		process(
			new TransitDriverStartsEvent(1600, DRIVER, BUS, Id.create("line", TransitLine.class), Id.create("line", TransitRoute.class),
				Id.create("d2", Departure.class)),
			new PersonDepartureEvent(1600, DRIVER, HOME, TransportMode.car, null),
			new PersonEntersVehicleEvent(1600, DRIVER, BUS),
			new PersonDepartureEvent(1550, passenger, STOP_A, TransportMode.pt, TransportMode.pt),
			new AgentWaitingForPtEvent(1550, passenger, stop, stop),
			new VehicleArrivesAtFacilityEvent(1620, BUS, stop, 20),
			new PersonEntersVehicleEvent(1630, passenger, BUS),
			new LinkEnterEvent(1700, BUS, STOP_B),
			new PersonLeavesVehicleEvent(1750, passenger, BUS),
			new PersonArrivalEvent(1750, passenger, STOP_B, TransportMode.pt),
			new ActivityStartEvent(1750, passenger, STOP_B, null, "work"));

		PtTripRecord trip = collector.getData().trips().getFirst();

		assertThat(trip.scheduleDelay()).as("(1600 - 1000) / 2").isEqualTo(300);
	}

	@Test
	void passengerBoardingWithoutStopArrival_hasNoScheduleDelay() {
		Id<Person> passenger = Id.createPersonId("passenger");
		startTransitDriver(0, "line");
		process(
			new PersonDepartureEvent(0, passenger, STOP_A, TransportMode.pt, TransportMode.pt),
			new PersonEntersVehicleEvent(10, passenger, BUS),
			new PersonLeavesVehicleEvent(100, passenger, BUS),
			new PersonArrivalEvent(100, passenger, STOP_B, TransportMode.pt),
			new ActivityStartEvent(100, passenger, STOP_B, null, "work"));

		assertThat(collector.getData().trips().getFirst().scheduleDelay()).isNaN();
	}

	@Test
	void vehicleReusedAfterTurnAround_countsRevenueOnlyForScheduledDepartures() {
		busDeparture(0, 500);
		turnAround(500, 600);
		busDeparture(700, 900);

		PtVehicleRecord bus = collector.getData().vehicles().getFirst();

		assertThat(bus.departures()).isEqualTo(2);
		assertThat(bus.revenueDuration()).isEqualTo(500 + 200);
		assertThat(bus.serviceDuration()).isEqualTo(900);
		assertThat(bus.unfinishedDepartures()).isZero();
		assertThat(bus.distance_m()).isEqualTo(200);
		assertThat(bus.emptyDistance_m()).isEqualTo(200);
	}

	@Test
	void departureNeverEnding_isClosedAtLastObservedEventAndCounted() {
		busDeparture(0, 500);
		startTransitDriver(600, "line");
		process(new LinkEnterEvent(650, BUS, STOP_A));
		collector.handleEvent(new VehicleDepartsAtFacilityEvent(700, BUS, Id.create("stop", TransitStopFacility.class), 0));

		PtVehicleRecord bus = collector.getData().vehicles().getFirst();

		assertThat(bus.unfinishedDepartures()).isEqualTo(1);
		assertThat(bus.departures()).isEqualTo(2);
		assertThat(bus.lastEndTime()).isEqualTo(700);
		assertThat(bus.serviceDuration()).isEqualTo(700);
		assertThat(bus.revenueDuration()).isEqualTo(500 + 100);
	}

	@Test
	void onlyDepartureNeverEnding_hasFiniteDurations() {
		startTransitDriver(100, "line");

		PtVehicleRecord bus = collector.getData().vehicles().getFirst();

		assertThat(bus.unfinishedDepartures()).isEqualTo(1);
		assertThat(bus.serviceDuration()).isZero();
		assertThat(bus.revenueDuration()).isZero();
	}

	@Test
	void turnAroundNeverEnding_isClosedButNotCounted() {
		busDeparture(0, 500);
		startTransitDriver(600, AbstractTransitDriverAgent.TURN_AROUND_ID);

		PtVehicleRecord bus = collector.getData().vehicles().getFirst();

		assertThat(bus.unfinishedDepartures()).isZero();
		assertThat(bus.serviceDuration()).isEqualTo(600);
		assertThat(bus.revenueDuration()).isEqualTo(500);
	}

	@Test
	void passengerTripWithDeniedBoarding_recordsWaitDistanceAndOccupancy() {
		Id<Person> passenger = Id.createPersonId("passenger");
		startTransitDriver(0, "line");
		process(
			new PersonDepartureEvent(0, passenger, HOME, TransportMode.walk, TransportMode.pt),
			new PersonArrivalEvent(50, passenger, STOP_A, TransportMode.walk),
			new ActivityStartEvent(50, passenger, STOP_A, null, PtConstants.TRANSIT_ACTIVITY_TYPE),
			new PersonDepartureEvent(50, passenger, STOP_A, TransportMode.pt, TransportMode.pt),
			new AgentWaitingForPtEvent(50, passenger, Id.create("a", TransitStopFacility.class), Id.create("b", TransitStopFacility.class)),
			new BoardingDeniedEvent(100, passenger, BUS),
			new PersonEntersVehicleEvent(160, passenger, BUS),
			new LinkEnterEvent(200, BUS, STOP_A),
			new LinkEnterEvent(300, BUS, STOP_B),
			new PersonLeavesVehicleEvent(350, passenger, BUS),
			new PersonArrivalEvent(350, passenger, STOP_B, TransportMode.pt),
			new ActivityStartEvent(350, passenger, STOP_B, null, PtConstants.TRANSIT_ACTIVITY_TYPE),
			new PersonDepartureEvent(350, passenger, STOP_B, TransportMode.walk, TransportMode.pt),
			new LinkEnterEvent(380, BUS, WORK),
			new PersonArrivalEvent(400, passenger, WORK, TransportMode.walk),
			new ActivityStartEvent(400, passenger, WORK, null, "work"));

		PtStatsData data = collector.getData();
		PtTripRecord trip = data.trips().getFirst();
		PtVehicleRecord bus = data.vehicles().getFirst();

		assertThat(trip.completed()).isTrue();
		assertThat(trip.departureTime()).isEqualTo(0);
		assertThat(trip.arrivalTime()).isEqualTo(400);
		assertThat(trip.fromLinkId()).isEqualTo(HOME);
		assertThat(trip.toLinkId()).isEqualTo(WORK);
		assertThat(trip.boardings()).isEqualTo(1);
		assertThat(trip.deniedBoardings()).isEqualTo(1);
		assertThat(trip.legs()).containsExactly(new PtLegRecord(50, 160, 350, 1500));
		assertThat(bus.passengerDistance_m()).isEqualTo(1500);
		assertThat(bus.emptyDistance_m()).as("after the passenger alighted").isEqualTo(100);
		assertThat(bus.seatDistance_m()).isEqualTo(1600 * BUS_CAPACITY);
	}

	@Test
	void chainedDeparture_continuesTheSameRideInTheNextVehicle() {
		Id<Person> passenger = Id.createPersonId("passenger");
		Id<Person> nextDriver = Id.createPersonId("next driver");
		startTransitDriver(0, "line");
		process(
			new PersonDepartureEvent(0, passenger, STOP_A, TransportMode.pt, TransportMode.pt),
			new AgentWaitingForPtEvent(0, passenger, Id.create("a", TransitStopFacility.class), Id.create("b", TransitStopFacility.class)),
			new PersonEntersVehicleEvent(10, passenger, BUS),
			new LinkEnterEvent(20, BUS, STOP_A),
			// as in the mobsim: the passenger continues before the next vehicle's driver starts
			new PersonContinuesInVehicleEvent(100, passenger, BUS, NEXT_BUS, Id.create("line", TransitLine.class), Id.create("line", TransitRoute.class)),
			new TransitDriverStartsEvent(101, nextDriver, NEXT_BUS, Id.create("line", TransitLine.class), Id.create("line", TransitRoute.class),
				Id.create("next", Departure.class)),
			new LinkEnterEvent(120, NEXT_BUS, STOP_B),
			new PersonLeavesVehicleEvent(200, passenger, NEXT_BUS),
			new PersonArrivalEvent(200, passenger, STOP_B, TransportMode.pt),
			new ActivityStartEvent(200, passenger, STOP_B, null, "work"));

		PtStatsData data = collector.getData();

		assertThat(data.trips().getFirst().legs()).containsExactly(new PtLegRecord(0, 10, 200, 1500));
		assertThat(data.trips().getFirst().boardings()).isEqualTo(1);
		assertThat(data.vehicles()).extracting(PtVehicleRecord::passengerDistance_m).containsExactly(1000.0, 500.0);
	}

	@Test
	void stuckPtAgent_recordedAsIncompleteTrip() {
		Id<Person> passenger = Id.createPersonId("stuck");
		process(
			new PersonDepartureEvent(100, passenger, STOP_A, TransportMode.pt, TransportMode.pt),
			new AgentWaitingForPtEvent(100, passenger, Id.create("a", TransitStopFacility.class), Id.create("b", TransitStopFacility.class)),
			new PersonStuckEvent(1000, passenger, STOP_A, TransportMode.pt));

		PtTripRecord trip = collector.getData().trips().getFirst();

		assertThat(trip.completed()).isFalse();
		assertThat(trip.arrivalTime()).isNaN();
		assertThat(trip.toLinkId()).isNull();
	}

	@Test
	void carTrip_notRecorded() {
		Id<Person> driver = Id.createPersonId("car driver");
		Id<Vehicle> car = Id.createVehicleId("car");
		process(
			new PersonDepartureEvent(0, driver, HOME, TransportMode.car, TransportMode.car),
			new PersonEntersVehicleEvent(0, driver, car),
			new LinkEnterEvent(10, car, STOP_A),
			new PersonLeavesVehicleEvent(100, driver, car),
			new PersonArrivalEvent(100, driver, STOP_A, TransportMode.car),
			new ActivityStartEvent(100, driver, STOP_A, null, "work"));

		assertThat(collector.getData().trips()).isEmpty();
		assertThat(collector.getData().vehicles()).isEmpty();
	}

	@Test
	void fare_sumsTransitMoneyIncludingRefunds() {
		Id<Person> person = Id.createPersonId("p");
		process(
			new PersonMoneyEvent(0, person, -3, "pt fare", TransportMode.pt, null),
			new PersonMoneyEvent(0, person, 1, "pt fare refund", TransportMode.pt, null),
			new PersonMoneyEvent(0, person, -5, "parking", "parking operator", null));

		assertThat(collector.getData().fareSum()).isEqualTo(2);
	}

	@Test
	void eventsWithoutTripInProgress_areSkippedAndCounted() {
		Id<Person> person = Id.createPersonId("lost");
		startTransitDriver(0, "line");
		process(
			new BoardingDeniedEvent(10, person, BUS),
			new BoardingDeniedEvent(20, person, BUS),
			new PersonEntersVehicleEvent(30, person, BUS));

		assertThat(collector.anomalyCount(PtStatsCollector.Anomaly.NO_TRIP_IN_PROGRESS)).isEqualTo(3);
		assertThat(collector.getData().trips()).isEmpty();
	}

	@Test
	void leavingVehicleWithoutBeingInIt_isSkippedAndCounted() {
		Id<Person> passenger = Id.createPersonId("passenger");
		startTransitDriver(0, "line");
		process(
			new PersonDepartureEvent(0, passenger, HOME, TransportMode.pt, TransportMode.pt),
			new PersonLeavesVehicleEvent(10, passenger, BUS));

		assertThat(collector.anomalyCount(PtStatsCollector.Anomaly.LEFT_VEHICLE_NOT_IN_IT)).isEqualTo(1);
		assertThat(collector.getData().trips()).isEmpty();
	}

	@Test
	void anomalyCounts_resetWithTheIteration() {
		process(new BoardingDeniedEvent(10, Id.createPersonId("lost"), BUS));
		collector.reset(1);

		assertThat(collector.anomalyCount(PtStatsCollector.Anomaly.NO_TRIP_IN_PROGRESS)).isZero();
	}

	@Test
	void fare_withConfiguredPartnerAndPtRefund_isNetOfRefund() {
		collector = collectorWithFarePartners(Set.of("Deutschlandtarif", TransportMode.pt));
		Id<Person> person = Id.createPersonId("p");
		process(
			new PersonMoneyEvent(0, person, -5, "pt fare", "Deutschlandtarif", null),
			new PersonMoneyEvent(0, person, 2, "pt fare refund", TransportMode.pt, null),
			new PersonMoneyEvent(0, person, -4, "parking", "parking operator", null));

		assertThat(collector.getData().fareSum()).isEqualTo(3);
	}

	@Test
	void fare_partnerNotConfigured_isIgnored() {
		Id<Person> person = Id.createPersonId("p");
		process(new PersonMoneyEvent(0, person, -5, "pt fare", "Deutschlandtarif", null));

		assertThat(collector.getData().fareSum()).isZero();
	}

	@Test
	void stopDelays_ignoreUndefinedDelays() {
		Id<TransitStopFacility> stop = Id.create("a", TransitStopFacility.class);
		process(
			new VehicleArrivesAtFacilityEvent(0, BUS, stop, 30),
			new VehicleArrivesAtFacilityEvent(0, BUS, stop, Double.NaN),
			new VehicleDepartsAtFacilityEvent(0, BUS, stop, 10));

		PtStatsData data = collector.getData();

		assertThat(data.arrivalDelays().count()).isEqualTo(1);
		assertThat(data.arrivalDelays().mean()).isEqualTo(30);
		assertThat(data.departureDelays().mean()).isEqualTo(10);
	}

	@Test
	void arrivalDelays_countLateArrivalsStrictlyAboveThresholds() {
		Id<TransitStopFacility> stop = Id.create("a", TransitStopFacility.class);
		process(
			new VehicleArrivesAtFacilityEvent(0, BUS, stop, -20),
			new VehicleArrivesAtFacilityEvent(0, BUS, stop, 60),
			new VehicleArrivesAtFacilityEvent(0, BUS, stop, 61),
			new VehicleArrivesAtFacilityEvent(0, BUS, stop, 181));

		PtStatsData.Delays delays = collector.getData().arrivalDelays();

		assertThat(delays.countAbove60()).isEqualTo(2);
		assertThat(delays.countAbove180()).isEqualTo(1);
		assertThat(delays.positiveMean()).as("(0+60+61+181)/4").isEqualTo(75.5);
	}

	@Test
	void reset_clearsRecords() {
		busDeparture(0, 500);

		collector.reset(1);

		assertThat(collector.getData().vehicles()).isEmpty();
	}

	/** A scheduled departure of the bus over one empty link. */
	private void busDeparture(double start, double end) {
		startTransitDriver(start, "line");
		process(new PersonArrivalEvent(end, DRIVER, WORK, TransportMode.car));
	}

	private void turnAround(double start, double end) {
		startTransitDriver(start, AbstractTransitDriverAgent.TURN_AROUND_ID);
		process(
			new LinkEnterEvent(start + 1, BUS, HOME),
			new PersonArrivalEvent(end, DRIVER, HOME, TransportMode.car));
	}

	private void startTransitDriver(double time, String line) {
		process(
			new TransitDriverStartsEvent(time, DRIVER, BUS, Id.create(line, TransitLine.class), Id.create(line, TransitRoute.class),
				Id.create(line, Departure.class)),
			new PersonDepartureEvent(time, DRIVER, HOME, TransportMode.car, null),
			new PersonEntersVehicleEvent(time, DRIVER, BUS));
	}

	private void process(Event... events) {
		for (Event event : events) {
			switch (event) {
				case TransitDriverStartsEvent e -> collector.handleEvent(e);
				case PersonDepartureEvent e -> collector.handleEvent(e);
				case PersonArrivalEvent e -> collector.handleEvent(e);
				case ActivityStartEvent e -> collector.handleEvent(e);
				case PersonStuckEvent e -> collector.handleEvent(e);
				case AgentWaitingForPtEvent e -> collector.handleEvent(e);
				case BoardingDeniedEvent e -> collector.handleEvent(e);
				case PersonEntersVehicleEvent e -> collector.handleEvent(e);
				case PersonLeavesVehicleEvent e -> collector.handleEvent(e);
				case PersonContinuesInVehicleEvent e -> collector.handleEvent(e);
				case LinkEnterEvent e -> collector.handleEvent(e);
				case PersonMoneyEvent e -> collector.handleEvent(e);
				case VehicleArrivesAtFacilityEvent e -> collector.handleEvent(e);
				case VehicleDepartsAtFacilityEvent e -> collector.handleEvent(e);
				default -> throw new IllegalArgumentException("Unhandled event " + event);
			}
		}
	}
}
