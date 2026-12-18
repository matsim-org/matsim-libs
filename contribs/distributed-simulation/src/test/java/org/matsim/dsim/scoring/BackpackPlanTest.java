package org.matsim.dsim.scoring;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.NetworkFactory;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.api.experimental.events.TeleportationArrivalEvent;
import org.matsim.core.api.experimental.events.VehicleArrivesAtFacilityEvent;
import org.matsim.core.api.experimental.events.VehicleDepartsAtFacilityEvent;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.mobsim.qsim.pt.PersonEntersPtVehicleEvent;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.GenericRouteImpl;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.scoring.EventsToLegs;
import org.matsim.core.scoring.EventsToLegsTest;
import org.matsim.pt.routes.TransitPassengerRoute;
import org.matsim.pt.transitSchedule.api.*;
import org.matsim.vehicles.Vehicle;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BackpackPlanTest {

	@Test
	void initEmpty() {
		var backpackPlan = new BackpackPlan(Map.of(TransportMode.walk, new BackpackGenericRouteProvider()));
		var plan = backpackPlan.finishPlan();
		assertEquals(0, plan.getPlanElements().size());
	}

	@Test
	void initWithData() {

		final var startTime = 10.;
		final var endTime = 20.;
		final var startLink = Id.createLinkId("l1");
		final var endLink = Id.createLinkId("l2");

		var plan = PopulationUtils.createPlan();
		var routeBuilder = new BackpackGenericRoute();
		var legBuilder = new BackpackLeg(routeBuilder);
		// put some data into the builder
		legBuilder.handleEvent(new PersonDepartureEvent(startTime, Id.create("1", Person.class), startLink, TransportMode.walk, TransportMode.pt));
		legBuilder.handleEvent(new TeleportationArrivalEvent(endTime, Id.create("1", Person.class), 50.0, TransportMode.walk));
		legBuilder.handleEvent(new PersonArrivalEvent(endTime, Id.create("1", Person.class), endLink, TransportMode.walk));

		// create a message, which would be sent to another partition and recreate a Backpackplan from it
		var msg = new BackpackPlan.Msg(plan, null, legBuilder.toMessage());
		var backpackPlan = new BackpackPlan(msg, Map.of(TransportMode.walk, new BackpackGenericRouteProvider()));

		var finishedPlan = backpackPlan.finishPlan();
		assertEquals(1, finishedPlan.getPlanElements().size());
		assertInstanceOf(Leg.class, finishedPlan.getPlanElements().getFirst());
		var leg = (Leg) finishedPlan.getPlanElements().getFirst();
		assertEquals(startTime, leg.getDepartureTime().seconds(), 1e-9);
		assertEquals(endTime - startTime, leg.getTravelTime().seconds(), 1e-9);
		assertEquals(TransportMode.walk, leg.getMode());
		assertEquals(TransportMode.pt, leg.getRoutingMode());

		var route = leg.getRoute();
		assertEquals(endTime - startTime, route.getTravelTime().seconds(), 1e-9);
		assertEquals(endLink, route.getEndLinkId());
		assertEquals(startLink, route.getStartLinkId());
		assertInstanceOf(GenericRouteImpl.class, route);
	}

	@Test
	void testCreatesLeg() {
		var backpackPlan = new BackpackPlan(Map.of(TransportMode.walk, new BackpackGenericRouteProvider()));
		var startLink = Id.createLinkId("l1");
		var endLink = Id.createLinkId("l2");

		backpackPlan.handleEvent(new PersonDepartureEvent(10.0, Id.create("1", Person.class), startLink, TransportMode.walk, TransportMode.pt));
		backpackPlan.handleEvent(new TeleportationArrivalEvent(30.0, Id.create("1", Person.class), 50.0, TransportMode.walk));
		backpackPlan.handleEvent(new PersonArrivalEvent(30.0, Id.create("1", Person.class), endLink, TransportMode.walk));

		var plan = backpackPlan.finishPlan();
		assertSingleLeg(plan, 10., 20., 50., TransportMode.walk, TransportMode.pt);
		var leg = (Leg) plan.getPlanElements().getFirst();
		var route = leg.getRoute();
		assertEquals(20., route.getTravelTime().seconds(), 1e-9);
		assertEquals(50., route.getDistance(), 1e-9);
		assertEquals(startLink, route.getStartLinkId());
		assertEquals(endLink, route.getEndLinkId());
		assertEquals("generic", route.getRouteType());
	}

	@Test
	void createsLegWithRoute() {
		Scenario scenario = EventsToLegsTest.createTriangularNetwork();
		var backpackPlan = new BackpackPlan(Map.of(TransportMode.car, new BackpackNetworkRouteProvider(scenario.getNetwork())));

		Id<Person> agentId = Id.create("1", Person.class);
		Id<Vehicle> vehId = Id.create("veh1", Vehicle.class);
		var startLink = Id.createLinkId("l1");
		var middleLink = Id.createLinkId("l2");
		var endLink = Id.createLinkId("l3");

		backpackPlan.handleEvent(new PersonDepartureEvent(10.0, agentId, startLink, TransportMode.car, TransportMode.car));
		backpackPlan.handleEvent(new PersonEntersVehicleEvent(10.0, agentId, vehId));
		backpackPlan.handleEvent(new VehicleEntersTrafficEvent(10.0, agentId, startLink, vehId, TransportMode.car, 1.0));
		backpackPlan.handleEvent(new LinkEnterEvent(11.0, vehId, middleLink));
		backpackPlan.handleEvent(new LinkEnterEvent(16.0, vehId, endLink));
		backpackPlan.handleEvent(new VehicleLeavesTrafficEvent(30.0, agentId, endLink, vehId, TransportMode.car, 1.0));
		backpackPlan.handleEvent(new PersonArrivalEvent(30.0, agentId, endLink, TransportMode.car));

		var plan = backpackPlan.finishPlan();
		assertSingleLeg(plan, 10., 20., 550., TransportMode.car, TransportMode.car);
		var leg = (Leg) plan.getPlanElements().getFirst();
		assertEquals(vehId, leg.getAttributes().getAttribute(EventsToLegs.VEHICLE_ID_ATTRIBUTE_NAME));
		assertInstanceOf(NetworkRoute.class, leg.getRoute());
		var route = (NetworkRoute) leg.getRoute();
		assertEquals(20., route.getTravelTime().seconds(), 1e-9);
		assertEquals(550., route.getDistance(), 1e-9);
		assertEquals(startLink, route.getStartLinkId());
		assertEquals(endLink, route.getEndLinkId());
		assertEquals(1, route.getLinkIds().size());
		assertEquals(middleLink, route.getLinkIds().getFirst());
		assertEquals(vehId, route.getVehicleId());
		assertEquals("links", route.getRouteType());
	}

	@Test
	void ignoresAbortedLeg() {
		Scenario scenario = EventsToLegsTest.createTriangularNetwork();
		var backpackPlan = new BackpackPlan(Map.of(TransportMode.car, new BackpackNetworkRouteProvider(scenario.getNetwork())));

		Id<Person> agentId = Id.create("1", Person.class);
		Id<Vehicle> vehId = Id.create("veh1", Vehicle.class);
		var startLink = Id.createLinkId("l1");
		var middleLink = Id.createLinkId("l2");
		var endLink = Id.createLinkId("l3");

		backpackPlan.handleEvent(new ActivityEndEvent(0.0, agentId, startLink, null, "home", null));
		backpackPlan.handleEvent(new PersonDepartureEvent(10.0, agentId, startLink, "car", "car"));
		backpackPlan.handleEvent(new PersonEntersVehicleEvent(10.0, agentId, vehId));
		backpackPlan.handleEvent(new VehicleEntersTrafficEvent(10.0, agentId, startLink, vehId, "car", 1.0));
		backpackPlan.handleEvent(new LinkEnterEvent(11.0, vehId, middleLink));
		backpackPlan.handleEvent(new LinkEnterEvent(16.0, vehId, endLink));
		backpackPlan.handleEvent(new PersonStuckEvent(17., agentId, endLink, "car"));
		// Stuck after entering endLink

		Plan experiencedPlan = backpackPlan.finishPlan();
		assertEquals(1, experiencedPlan.getPlanElements().size());

		assertInstanceOf(Activity.class, experiencedPlan.getPlanElements().getFirst());
		var act = (Activity) experiencedPlan.getPlanElements().getFirst();
		assertEquals("home", act.getType());
		assertEquals(startLink, act.getLinkId());
	}

	@Test
	void keepsActivityOfStuckAgent() {
		var backpackPlan = new BackpackPlan(Map.of(TransportMode.walk, new BackpackGenericRouteProvider()));

		Id<Person> agentId = Id.create("1", Person.class);
		var home = Id.createLinkId("l1");
		var work = Id.createLinkId("l2");

		backpackPlan.startWithActivity(PopulationUtils.createActivityFromLinkId("home", home));
		backpackPlan.handleEvent(new ActivityEndEvent(0.0, agentId, home, null, "home", null));
		backpackPlan.handleEvent(new PersonDepartureEvent(0.0, agentId, home, "walk", "walk"));
		backpackPlan.handleEvent(new PersonArrivalEvent(10.0, agentId, work, "walk"));
		backpackPlan.handleEvent(new ActivityStartEvent(10.0, agentId, work, null, "work", null));
		// stuck in an activity with an end time after the end of the simulation
		backpackPlan.handleEvent(new PersonStuckEvent(20., agentId, work, null));

		Plan experiencedPlan = backpackPlan.finishPlan();
		assertEquals(3, experiencedPlan.getPlanElements().size());
		var act = (Activity) experiencedPlan.getPlanElements().getLast();
		assertEquals("work", act.getType());
		assertEquals(10., act.getStartTime().seconds(), 1e-9);
		assertTrue(act.getEndTime().isUndefined());
	}

	@Test
	void dropsFirstActivityOfAgentStuckInIt() {
		var backpackPlan = new BackpackPlan(Map.of());
		var home = Id.createLinkId("l1");

		backpackPlan.startWithActivity(PopulationUtils.createActivityFromLinkId("home", home));
		backpackPlan.handleEvent(new PersonStuckEvent(20., Id.createPersonId("1"), home, null));

		assertTrue(backpackPlan.finishPlan().getPlanElements().isEmpty());
	}

	@Test
	void testCreatesLegWithRoute_withoutEnteringTraffic() {
		var scenario = EventsToLegsTest.createTriangularNetwork();
		var backpackPlan = new BackpackPlan(Map.of(TransportMode.car, new BackpackNetworkRouteProvider(scenario.getNetwork())));

		Id<Vehicle> vehId = Id.createVehicleId("veh1");
		Id<Person> personId = Id.createPersonId("person1");
		var startLinkId = Id.createLinkId("l1");

		backpackPlan.handleEvent(new PersonDepartureEvent(10.0, personId, startLinkId, "car", "car"));
		backpackPlan.handleEvent(new PersonEntersVehicleEvent(10.0, personId, vehId));
		//driver leaves out vehicle after 10 seconds, no driving at all
		backpackPlan.handleEvent(new PersonArrivalEvent(20.0, personId, startLinkId, "car"));

		var plan = backpackPlan.finishPlan();
		assertSingleLeg(plan, 10., 10., 0., "car", "car");
		var leg = (Leg) plan.getPlanElements().getFirst();
		assertEquals(vehId, leg.getAttributes().getAttribute(EventsToLegs.VEHICLE_ID_ATTRIBUTE_NAME));
		assertEquals(startLinkId, leg.getRoute().getStartLinkId());
		assertEquals(startLinkId, leg.getRoute().getEndLinkId());
	}

	@Test
	void testCreatesLegWithRoute_withLeavingTrafficOnTheSameLink() {
		var scenario = EventsToLegsTest.createTriangularNetwork();
		var backpackPlan = new BackpackPlan(Map.of(TransportMode.car, new BackpackNetworkRouteProvider(scenario.getNetwork())));
		Id<Vehicle> vehId = Id.createVehicleId("veh1");
		Id<Person> personId = Id.createPersonId("person1");
		var startLinkId = Id.createLinkId("l1");

		backpackPlan.handleEvent(new PersonDepartureEvent(10.0, personId, startLinkId, "car", "car"));
		backpackPlan.handleEvent(new PersonEntersVehicleEvent(10.0, personId, vehId));
		//the driver leaves out vehicle after 10 seconds of driving from one end to the other of the initial link
		backpackPlan.handleEvent(
			new VehicleEntersTrafficEvent(10.0, personId, startLinkId, vehId, "car", 0.0));
		backpackPlan.handleEvent(
			new VehicleLeavesTrafficEvent(25.0, personId, startLinkId, vehId, "car", 1.0));
		backpackPlan.handleEvent(new PersonArrivalEvent(20.0, personId, startLinkId, "car"));

		var plan = backpackPlan.finishPlan();
		assertSingleLeg(plan, 10., 10., 500., "car", "car");
		var leg = (Leg) plan.getPlanElements().getFirst();
		assertEquals(vehId, leg.getAttributes().getAttribute(EventsToLegs.VEHICLE_ID_ATTRIBUTE_NAME));
		assertEquals(startLinkId, leg.getRoute().getStartLinkId());
		assertEquals(startLinkId, leg.getRoute().getEndLinkId());
	}

	@Test
	void testCreatesTransitPassengerRoute() {
		Config config = ConfigUtils.createConfig();
		config.transit().setUseTransit(true);
		Scenario scenario = ScenarioUtils.createScenario(config);

		Network network = scenario.getNetwork();
		NetworkFactory networkFactory = network.getFactory();

		Node node1 = networkFactory.createNode(Id.createNodeId("node1"), new Coord(0.0, 0.0));
		Node node2 = networkFactory.createNode(Id.createNodeId("node2"), new Coord(0.0, 100.0));
		Node node3 = networkFactory.createNode(Id.createNodeId("node3"), new Coord(0.0, 200.0));
		Node node4 = networkFactory.createNode(Id.createNodeId("node4"), new Coord(0.0, 400.0));
		network.addNode(node1);
		network.addNode(node2);
		network.addNode(node3);
		network.addNode(node4);

		Id<Link> accessLinkId = Id.createLinkId("accessLink");
		Link accessLink = networkFactory.createLink(accessLinkId, node1, node2);
		network.addLink(accessLink);
		Link middleLink = networkFactory.createLink(Id.createLinkId("middleLink"), node2, node3);
		network.addLink(middleLink);
		Id<Link> egressLinkId = Id.createLinkId("egressLink");
		Link egressLink = networkFactory.createLink(egressLinkId, node3, node4);
		network.addLink(egressLink);

		TransitSchedule schedule = scenario.getTransitSchedule();
		TransitScheduleFactory scheduleFactory = schedule.getFactory();

		Id<TransitStopFacility> accessFacilityId = Id.create("accessFacility", TransitStopFacility.class);
		TransitStopFacility accessFacility = scheduleFactory.createTransitStopFacility(accessFacilityId, new Coord(0.0, 0.0), false);
		accessFacility.setLinkId(accessLinkId);
		schedule.addStopFacility(accessFacility);
		Id<TransitStopFacility> egressFacilityId = Id.create("egressFacility", TransitStopFacility.class);
		TransitStopFacility egressFacility = scheduleFactory.createTransitStopFacility(egressFacilityId, new Coord(0.0, 200.0), false);
		egressFacility.setLinkId(egressLinkId);
		schedule.addStopFacility(egressFacility);

		Id<TransitLine> transitLineId = Id.create("testLineId", TransitLine.class);
		TransitLine transitLine = scheduleFactory.createTransitLine(transitLineId);
		schedule.addTransitLine(transitLine);

		Id<TransitRoute> transitRouteId = Id.create("testRouteId", TransitRoute.class);
		NetworkRoute networkRoute = RouteUtils.createLinkNetworkRouteImpl(accessLinkId, List.of(middleLink.getId()), egressLinkId);
		TransitRoute transitRoute = scheduleFactory.createTransitRoute(transitRouteId, networkRoute, List.of(), "bus");
		transitLine.addRoute(transitRoute);

		Id<Departure> departureId = Id.create("departureId", Departure.class);
		Departure departure = scheduleFactory.createDeparture(departureId, 0.0);
		transitRoute.addDeparture(departure);

		var backpackPlan = new BackpackPlan(Map.of(TransportMode.pt, new BackpackTransitRouteProvider(scenario.getNetwork(), scenario.getTransitSchedule())));

		Id<Vehicle> transitVehiceId = Id.createVehicleId("transitVehicle");
		Id<Person> passengerId = Id.createPersonId("passenger");

		backpackPlan.handleEvent(new PersonDepartureEvent(11.0, passengerId, accessLinkId, "pt", "pt"));
		backpackPlan.handleEvent(new PersonEntersPtVehicleEvent(11.0, passengerId, transitVehiceId, transitLineId, transitRouteId));
		backpackPlan.handleEvent(new VehicleDepartsAtFacilityEvent(11., transitVehiceId, accessFacilityId, 0.0));
		backpackPlan.handleEvent(new LinkEnterEvent(11.0, transitVehiceId, middleLink.getId()));
		backpackPlan.handleEvent(new LinkEnterEvent(25.0, transitVehiceId, egressLinkId));
		backpackPlan.handleEvent(new VehicleArrivesAtFacilityEvent(50, transitVehiceId, egressFacilityId, 0.0));
		backpackPlan.handleEvent(new PersonArrivalEvent(50.0, passengerId, egressLinkId, "pt"));

		var plan = backpackPlan.finishPlan();
		assertSingleLeg(plan, 11., 39., 300, "pt", "pt");
		var leg = (Leg) plan.getPlanElements().getFirst();
		assertInstanceOf(TransitPassengerRoute.class, leg.getRoute());
		var route = (TransitPassengerRoute) leg.getRoute();
		assertEquals(transitRouteId, route.getRouteId());
		assertEquals(transitLineId, route.getLineId());
		assertNull(route.getChainedRoute());
		assertEquals(11., route.getBoardingTime().seconds(), 1e-9);
		assertEquals(accessFacilityId, route.getAccessStopId());
		assertEquals(egressFacilityId, route.getEgressStopId());
		assertEquals(accessLinkId, route.getStartLinkId());
		assertEquals(egressLinkId, route.getEndLinkId());
	}

	private static void assertSingleLeg(Plan experiencedPlan, double departureTime, double travelTime, double distance, String legMode, String routingMode) {
		assertEquals(1, experiencedPlan.getPlanElements().size());

		var el = experiencedPlan.getPlanElements().getFirst();
		assertInstanceOf(Leg.class, el);

		var leg = (Leg) el;
		assertEquals(departureTime, leg.getDepartureTime().seconds(), 1e-9);
		assertEquals(travelTime, leg.getTravelTime().seconds(), 1e-9);
		assertEquals(legMode, leg.getMode());
		assertEquals(routingMode, leg.getRoutingMode());
		assertEquals(distance, leg.getRoute().getDistance(), 1e-9);
	}
}
