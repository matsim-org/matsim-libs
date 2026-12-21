package org.matsim.dsim.scoring;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.TeleportationArrivalEvent;
import org.matsim.core.api.experimental.events.VehicleArrivesAtFacilityEvent;
import org.matsim.core.api.experimental.events.VehicleDepartsAtFacilityEvent;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.mobsim.dsim.DistributedMobsimAgent;
import org.matsim.core.mobsim.dsim.DistributedMobsimVehicle;
import org.matsim.core.mobsim.framework.MobsimDriverAgent;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.qsim.pt.PersonEntersPtVehicleEvent;
import org.matsim.core.mobsim.qsim.pt.PersonLeavesPtVehicleEvent;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.GenericRouteImpl;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.dsim.simulation.AgentSourcesContainer;
import org.matsim.dsim.simulation.PartitionTransfer;
import org.matsim.pt.routes.TransitPassengerRoute;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BackpackDataCollectorTest {

	@Test
	void testTeleportation() {

		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		var pId = Id.createPersonId("p1");
		var person = pop.getFactory().createPerson(pId);
		pop.addPerson(person);
		var link1 = Id.createLinkId("l1");
		var link2 = Id.createLinkId("l2");
		var distAggent = mock(DistributedMobsimAgent.class);
		when(distAggent.getId()).thenReturn(pId);

		var messaging = mock(PartitionTransfer.class);
		var network = NetworkUtils.createNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1001, 0));
		var node3 = network.getFactory().createNode(Id.createNodeId("n3"), new Coord(2002, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addNode(node3);
		network.addLink(network.getFactory().createLink(Id.createLinkId(link1), node1, node2));
		network.addLink(network.getFactory().createLink(Id.createLinkId(link2), node2, node3));
		var fbc = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.walk, new BackpackGenericRouteProvider());

		var collector = new BackpackDataCollector(messaging, network, pop, fbc, providers);

		insert(collector, distAggent, link1);
		collector.handleEvent(new ActivityEndEvent(1., pId, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new PersonDepartureEvent(1., pId, link1, "walk", "walk"));
		collector.handleEvent(new TeleportationArrivalEvent(25, pId, 339, "walk"));
		collector.handleEvent(new PersonArrivalEvent(25, pId, link2, "walk"));
		collector.handleEvent(new ActivityStartEvent(25, pId, link2, null, "work", new Coord(1001, 0)));
		collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fbc, times(1)).addBackpack(backPackCaptor.capture());

		var backpack = backPackCaptor.getValue();
		assertEquals(pId, backpack.personId());
		var experiencedPlan = backpack.experiencedPlan();
		assertEquals(3, experiencedPlan.getPlanElements().size());

		assertInstanceOf(Activity.class, experiencedPlan.getPlanElements().getFirst());
		var act = (Activity) experiencedPlan.getPlanElements().getFirst();
		assertEquals(link1, act.getLinkId());
		assertEquals("home", act.getType());
		assertEquals(1., act.getEndTime().seconds(), 1e-9);
		assertEquals(OptionalTime.undefined(), act.getStartTime());
		assertEquals(OptionalTime.undefined(), act.getMaximumDuration());

		assertInstanceOf(Leg.class, experiencedPlan.getPlanElements().get(1));
		var leg = (Leg) experiencedPlan.getPlanElements().get(1);
		assertEquals("walk", leg.getMode());
		assertEquals("walk", leg.getRoutingMode());
		assertEquals(24., leg.getTravelTime().seconds(), 1e-9);
		assertEquals(1., leg.getDepartureTime().seconds(), 1e-9);
		assertInstanceOf(GenericRouteImpl.class, leg.getRoute());
		assertEquals(link1, leg.getRoute().getStartLinkId());
		assertEquals(link2, leg.getRoute().getEndLinkId());
		assertEquals(339., leg.getRoute().getDistance(), 1e-9);
		assertEquals(24, leg.getRoute().getTravelTime().seconds());

		assertInstanceOf(Activity.class, experiencedPlan.getPlanElements().getLast());
		var act2 = (Activity) experiencedPlan.getPlanElements().getLast();
		assertEquals(link2, act2.getLinkId());
		assertEquals("work", act2.getType());
		assertEquals(25., act2.getStartTime().seconds(), 1e-9);
		assertEquals(OptionalTime.undefined(), act2.getEndTime());
		assertEquals(OptionalTime.undefined(), act2.getMaximumDuration());
	}

	@Test
	void testTeleportationBetweenPartitions() {

		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		var pId = Id.createPersonId("p1");
		var person = pop.getFactory().createPerson(pId);
		pop.addPerson(person);

		var link1 = Id.createLinkId("l1");
		var link2 = Id.createLinkId("l2");
		var distAggent = mock(DistributedMobsimAgent.class);
		when(distAggent.getId()).thenReturn(pId);

		var messaging = mock(PartitionTransfer.class);
		var network = NetworkUtils.createNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1001, 0));
		var node3 = network.getFactory().createNode(Id.createNodeId("n3"), new Coord(2002, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addNode(node3);
		network.addLink(network.getFactory().createLink(Id.createLinkId(link1), node1, node2));
		network.addLink(network.getFactory().createLink(Id.createLinkId(link2), node2, node3));
		var eps = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.walk, new BackpackGenericRouteProvider());

		var collector = new BackpackDataCollector(messaging, network, pop, eps, providers);

		insert(collector, distAggent, link1);
		collector.handleEvent(new ActivityEndEvent(1., pId, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new PersonDepartureEvent(1., pId, link1, "walk", "walk"));

		// the following simulates how a pId leaves and enters a partition. The simulation calls the leave method, which passes a pId's backpack
		// to the messaging. Then the other partition passes the received message to its collector, which then receives the events for that agent.
		collector.onAgentLeavesPartition(distAggent, 43);

		// capture the backpack that was passed to messaging.
		var backPackCaptor = ArgumentCaptor.forClass(Backpack.Msg.class);
		verify(messaging, times(1)).collect(backPackCaptor.capture(), anyInt());
		var backpack = backPackCaptor.getValue();

		// pass the backpack back to the collector via its message handler.
		collector.getMessageHandlers()
			.get(Backpack.Msg.class)
			.handle(List.of(backpack), 0);

		// now, process the remaining events.
		collector.handleEvent(new TeleportationArrivalEvent(25, pId, 339, "walk"));
		collector.handleEvent(new PersonArrivalEvent(25, pId, link2, "walk"));
		collector.handleEvent(new ActivityStartEvent(25, pId, link2, null, "work", new Coord(1001, 0)));
		collector.afterMobsim();

		var finishedBackpackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(eps, times(1)).addBackpack(finishedBackpackCaptor.capture());
		var finishedBackpack = finishedBackpackCaptor.getValue();

		// make sure all plan elements are present. The other values should be the same as in the test above.
		assertEquals(3, finishedBackpack.experiencedPlan().getPlanElements().size());
	}

	@Test
	void testPtTrip() {

		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		var pId = Id.createPersonId("p1");
		var person = pop.getFactory().createPerson(pId);
		pop.addPerson(person);

		var transitVehicle = Id.createVehicleId("bus1");
		var driver = Id.createPersonId("driver1");
		var link1 = Id.createLinkId("l1");
		var link2 = Id.createLinkId("l2");

		var distAgent = mock(DistributedMobsimAgent.class);
		when(distAgent.getId()).thenReturn(pId);

		var scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		var network = scenario.getNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1000, 0));
		var node3 = network.getFactory().createNode(Id.createNodeId("n3"), new Coord(2000, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addNode(node3);
		network.addLink(network.getFactory().createLink(link1, node1, node2));
		network.addLink(network.getFactory().createLink(link2, node2, node3));

		// Setup Transit Schedule
		var schedule = scenario.getTransitSchedule();
		var stop1 = schedule.getFactory().createTransitStopFacility(Id.create("s1", TransitStopFacility.class), new Coord(0, 0), false);
		stop1.setLinkId(link1);
		var stop2 = schedule.getFactory().createTransitStopFacility(Id.create("s2", TransitStopFacility.class), new Coord(1000, 0), false);
		stop2.setLinkId(link2);
		schedule.addStopFacility(stop1);
		schedule.addStopFacility(stop2);

		var lineId = Id.create("line1", TransitLine.class);
		var routeId = Id.create("route1", TransitRoute.class);
		var transitLine = schedule.getFactory().createTransitLine(lineId);
		var networkRoute = RouteUtils.createNetworkRoute(List.of(link1, link2));
		var transitRoute = schedule.getFactory().createTransitRoute(routeId, networkRoute, List.of(), "bus");
		transitLine.addRoute(transitRoute);
		schedule.addTransitLine(transitLine);
		var fbc = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.pt, new BackpackTransitRouteProvider(network, schedule));

		var collector = new BackpackDataCollector(mock(PartitionTransfer.class), network, pop, fbc, providers);

		// 1. Transit Driver starts (this populates transitInformation in the collector)
		collector.handleEvent(new TransitDriverStartsEvent(0.0, driver, transitVehicle, lineId, routeId, Id.create("dep1", Departure.class)));

		// 2. Passenger ends activity and departs
		insert(collector, distAgent, link1);
		collector.handleEvent(new ActivityEndEvent(100., pId, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new PersonDepartureEvent(100., pId, link1, "pt", "pt"));

		// 3. PT movement and boarding
		collector.handleEvent(new VehicleArrivesAtFacilityEvent(105., transitVehicle, stop1.getId(), 0.0));
		collector.handleEvent(new PersonEntersPtVehicleEvent(110., pId, transitVehicle, transitLine.getId(), transitRoute.getId()));
		collector.handleEvent(new VehicleDepartsAtFacilityEvent(115., transitVehicle, stop1.getId(), 0.0));

		collector.handleEvent(new LinkLeaveEvent(120., transitVehicle, link1));
		collector.handleEvent(new LinkEnterEvent(120., transitVehicle, link2));

		collector.handleEvent(new VehicleArrivesAtFacilityEvent(130., transitVehicle, stop2.getId(), 0.0));
		collector.handleEvent(new PersonLeavesPtVehicleEvent(135., pId, transitVehicle, transitLine.getId(), transitRoute.getId()));

		// 4. Arrival at destination
		collector.handleEvent(new PersonArrivalEvent(135., pId, link2, "pt"));
		collector.handleEvent(new ActivityStartEvent(135., pId, link2, null, "work", new Coord(1000, 0)));
		collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fbc).addBackpack(backPackCaptor.capture());

		var leg = (Leg) backPackCaptor.getValue().experiencedPlan().getPlanElements().get(1);
		assertEquals("pt", leg.getMode());
		assertInstanceOf(TransitPassengerRoute.class, leg.getRoute());
		assertEquals(35., leg.getTravelTime().seconds(), 1e-9);
		assertEquals(100., leg.getDepartureTime().seconds(), 1e-9);

		var route = (TransitPassengerRoute) leg.getRoute();
		assertEquals(lineId, route.getLineId());
		assertEquals(routeId, route.getRouteId());
		assertEquals(110, route.getBoardingTime().seconds(), 1e-9);
		assertEquals(stop1.getId(), route.getAccessStopId());
		assertEquals(stop2.getId(), route.getEgressStopId());
	}

	/**
	 * A passenger continues from bus1 into bus2 because of a chained departure and leaves the partition while sitting in bus2. Events of bus1
	 * after the continue event must not reach the passenger, while events of bus2 must reach the passenger, also after the partition transfer.
	 */
	@Test
	void testPtTripWithChainedDeparture() {

		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		var pId = Id.createPersonId("p1");
		pop.addPerson(pop.getFactory().createPerson(pId));

		var bus1 = Id.createVehicleId("bus1");
		var bus2 = Id.createVehicleId("bus2");
		var link1 = Id.createLinkId("l1");
		var link2 = Id.createLinkId("l2");
		var link3 = Id.createLinkId("l3");

		var distAgent = mock(DistributedMobsimAgent.class);
		when(distAgent.getId()).thenReturn(pId);

		var scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		var network = scenario.getNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1000, 0));
		var node3 = network.getFactory().createNode(Id.createNodeId("n3"), new Coord(2000, 0));
		var node4 = network.getFactory().createNode(Id.createNodeId("n4"), new Coord(3000, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addNode(node3);
		network.addNode(node4);
		network.addLink(network.getFactory().createLink(link1, node1, node2));
		network.addLink(network.getFactory().createLink(link2, node2, node3));
		network.addLink(network.getFactory().createLink(link3, node3, node4));

		var schedule = scenario.getTransitSchedule();
		var stop1 = schedule.getFactory().createTransitStopFacility(Id.create("s1", TransitStopFacility.class), new Coord(0, 0), false);
		stop1.setLinkId(link1);
		var stop2 = schedule.getFactory().createTransitStopFacility(Id.create("s2", TransitStopFacility.class), new Coord(1000, 0), false);
		stop2.setLinkId(link2);
		var stop3 = schedule.getFactory().createTransitStopFacility(Id.create("s3", TransitStopFacility.class), new Coord(2000, 0), false);
		stop3.setLinkId(link3);
		schedule.addStopFacility(stop1);
		schedule.addStopFacility(stop2);
		schedule.addStopFacility(stop3);

		var line1 = schedule.getFactory().createTransitLine(Id.create("line1", TransitLine.class));
		var route1 = schedule.getFactory().createTransitRoute(Id.create("route1", TransitRoute.class),
			RouteUtils.createNetworkRoute(List.of(link1, link2)), List.of(), "bus");
		line1.addRoute(route1);
		schedule.addTransitLine(line1);
		var line2 = schedule.getFactory().createTransitLine(Id.create("line2", TransitLine.class));
		var route2 = schedule.getFactory().createTransitRoute(Id.create("route2", TransitRoute.class),
			RouteUtils.createNetworkRoute(List.of(link2, link3)), List.of(), "bus");
		line2.addRoute(route2);
		schedule.addTransitLine(line2);

		var messaging = mock(PartitionTransfer.class);
		var fbc = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.pt, new BackpackTransitRouteProvider(network, schedule));
		var collector = new BackpackDataCollector(messaging, network, pop, fbc, providers);

		collector.handleEvent(new TransitDriverStartsEvent(0., Id.createPersonId("driver1"), bus1, line1.getId(), route1.getId(),
			Id.create("dep1", Departure.class)));
		collector.handleEvent(new TransitDriverStartsEvent(0., Id.createPersonId("driver2"), bus2, line2.getId(), route2.getId(),
			Id.create("dep2", Departure.class)));

		insert(collector, distAgent, link1);
		collector.handleEvent(new ActivityEndEvent(100., pId, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new PersonDepartureEvent(100., pId, link1, "pt", "pt"));

		// first part in bus1
		collector.handleEvent(new VehicleArrivesAtFacilityEvent(105., bus1, stop1.getId(), 0.));
		collector.handleEvent(new PersonEntersPtVehicleEvent(110., pId, bus1, line1.getId(), route1.getId()));
		collector.handleEvent(new VehicleDepartsAtFacilityEvent(115., bus1, stop1.getId(), 0.));
		collector.handleEvent(new LinkLeaveEvent(120., bus1, link1));
		collector.handleEvent(new LinkEnterEvent(120., bus1, link2));
		collector.handleEvent(new VehicleArrivesAtFacilityEvent(130., bus1, stop2.getId(), 0.));

		// chained departure: the passenger continues in bus2
		collector.handleEvent(new PersonContinuesInVehicleEvent(140., pId, bus1, bus2, stop2.getId(), line2.getId(), route2.getId()));

		// the passenger leaves the partition while sitting in bus2 and arrives on another partition
		collector.onAgentLeavesPartition(distAgent, 1);
		var msgCaptor = ArgumentCaptor.forClass(Backpack.Msg.class);
		verify(messaging).collect(msgCaptor.capture(), eq(1));
		collector.getMessageHandlers().get(Backpack.Msg.class).handle(List.of(msgCaptor.getValue()), 140.);

		// second part in bus2
		collector.handleEvent(new VehicleDepartsAtFacilityEvent(145., bus2, stop2.getId(), 0.));
		collector.handleEvent(new LinkLeaveEvent(150., bus2, link2));
		collector.handleEvent(new LinkEnterEvent(150., bus2, link3));
		collector.handleEvent(new VehicleArrivesAtFacilityEvent(160., bus2, stop3.getId(), 0.));
		// bus1 is not relevant for the passenger anymore. This would override the egress stop otherwise.
		collector.handleEvent(new VehicleArrivesAtFacilityEvent(161., bus1, stop1.getId(), 0.));
		collector.handleEvent(new PersonLeavesPtVehicleEvent(165., pId, bus2, line2.getId(), route2.getId()));
		collector.handleEvent(new PersonArrivalEvent(165., pId, link3, "pt"));
		collector.handleEvent(new ActivityStartEvent(165., pId, link3, null, "work", new Coord(2000, 0)));
		collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fbc).addBackpack(backPackCaptor.capture());
		var leg = (Leg) backPackCaptor.getValue().experiencedPlan().getPlanElements().get(1);
		assertEquals(100., leg.getDepartureTime().seconds(), 1e-9);
		assertEquals(65., leg.getTravelTime().seconds(), 1e-9);

		var route = (TransitPassengerRoute) leg.getRoute();
		assertEquals(line1.getId(), route.getLineId());
		assertEquals(route1.getId(), route.getRouteId());
		assertEquals(stop1.getId(), route.getAccessStopId());
		assertEquals(stop3.getId(), route.getEgressStopId());

		var chainedRoute = route.getChainedRoute();
		assertNotNull(chainedRoute);
		assertEquals(line2.getId(), chainedRoute.getLineId());
		assertEquals(route2.getId(), chainedRoute.getRouteId());
		assertEquals(stop2.getId(), chainedRoute.getAccessStopId());
		assertEquals(stop3.getId(), chainedRoute.getEgressStopId());
		assertNull(chainedRoute.getChainedRoute());
	}

	@Test
	void testCarTripThreeLinks() {

		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		var pId = Id.createPersonId("p1");
		var person = pop.getFactory().createPerson(pId);
		pop.addPerson(person);

		var vehicle = Id.createVehicleId("p1");
		var link1 = Id.createLinkId("l1");
		var link2 = Id.createLinkId("l2");
		var link3 = Id.createLinkId("l3");
		var distAggent = mock(DistributedMobsimAgent.class);
		when(distAggent.getId()).thenReturn(pId);

		var messaging = mock(PartitionTransfer.class);
		var network = NetworkUtils.createNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1000, 0));
		var node3 = network.getFactory().createNode(Id.createNodeId("n3"), new Coord(2000, 0));
		var node4 = network.getFactory().createNode(Id.createNodeId("n4"), new Coord(3000, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addNode(node3);
		network.addNode(node4);

		// Create 3 links of 1000m each
		for (int i = 1; i <= 3; i++) {
			var link = network.getFactory().createLink(Id.createLinkId("l" + i),
				network.getNodes().get(Id.createNodeId("n" + i)),
				network.getNodes().get(Id.createNodeId("n" + (i + 1))));
			link.setLength(1000);
			network.addLink(link);
		}

		var fbc = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.car, new BackpackNetworkRouteProvider(network));

		var collector = new BackpackDataCollector(messaging, network, pop, fbc, providers);

		insert(collector, distAggent, link1);
		collector.handleEvent(new ActivityEndEvent(100., pId, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new PersonDepartureEvent(100., pId, link1, "car", "car"));

		// Movement through 3 links: l1 (start) -> l2 (middle) -> l3 (end)
		collector.handleEvent(new PersonEntersVehicleEvent(100., pId, vehicle));
		collector.handleEvent(new VehicleEntersTrafficEvent(101., pId, link1, vehicle, "car", 1.0));
		collector.handleEvent(new LinkLeaveEvent(110., vehicle, link1));
		collector.handleEvent(new LinkEnterEvent(110., vehicle, link2));
		collector.handleEvent(new LinkLeaveEvent(120., vehicle, link2));
		collector.handleEvent(new LinkEnterEvent(120., vehicle, link3));
		collector.handleEvent(new VehicleLeavesTrafficEvent(130., pId, link3, vehicle, "car", 1.0));
		collector.handleEvent(new PersonLeavesVehicleEvent(130., pId, vehicle));

		collector.handleEvent(new PersonArrivalEvent(130., pId, link3, "car"));
		collector.handleEvent(new ActivityStartEvent(130., pId, link3, null, "work", new Coord(3000, 0)));
		collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fbc).addBackpack(backPackCaptor.capture());
		assertEquals(3, backPackCaptor.getValue().experiencedPlan().getPlanElements().size());

		var leg = (Leg) backPackCaptor.getValue().experiencedPlan().getPlanElements().get(1);
		assertEquals("car", leg.getMode());
		assertEquals("car", leg.getRoutingMode());
		assertEquals(30., leg.getTravelTime().seconds(), 1e-9);
		assertEquals(100., leg.getDepartureTime().seconds(), 1e-9);
		var route = (NetworkRoute) leg.getRoute();

		assertEquals(link1, route.getStartLinkId());
		assertEquals(link3, route.getEndLinkId());

		// Check that the middle link (l2) is correctly recorded in the route's link list
		assertEquals(1, route.getLinkIds().size());
		assertEquals(link2, route.getLinkIds().getFirst());
		assertEquals(2000., route.getDistance(), 1e-9);
	}

	@Test
	void testJointTrip() {
		var pId1 = Id.createPersonId("p1");
		var pId2 = Id.createPersonId("p2");
		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		pop.addPerson(pop.getFactory().createPerson(pId1));
		pop.addPerson(pop.getFactory().createPerson(pId2));

		var vehicle = Id.createVehicleId("v1");
		var link1 = Id.createLinkId("l1");
		var link2 = Id.createLinkId("l2");
		var link3 = Id.createLinkId("l3");

		var distAgent1 = mock(DistributedMobsimAgent.class);
		var distAgent2 = mock(DistributedMobsimAgent.class);
		when(distAgent1.getId()).thenReturn(pId1);
		when(distAgent2.getId()).thenReturn(pId2);

		var messaging = mock(PartitionTransfer.class);
		var network = NetworkUtils.createNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1000, 0));
		var node3 = network.getFactory().createNode(Id.createNodeId("n3"), new Coord(2000, 0));
		var node4 = network.getFactory().createNode(Id.createNodeId("n4"), new Coord(3000, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addNode(node3);
		network.addNode(node4);

		for (int i = 1; i <= 3; i++) {
			var link = network.getFactory().createLink(Id.createLinkId("l" + i),
				network.getNodes().get(Id.createNodeId("n" + i)),
				network.getNodes().get(Id.createNodeId("n" + (i + 1))));
			link.setLength(1000);
			network.addLink(link);
		}

		var fbc = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.car, new BackpackNetworkRouteProvider(network));
		providers.put(TransportMode.ride, new BackpackNetworkRouteProvider(network));

		var collector = new BackpackDataCollector(messaging, network, pop, fbc, providers);

		insert(collector, distAgent1, link1);
		insert(collector, distAgent2, link1);

		// Both end activities at l1
		collector.handleEvent(new ActivityEndEvent(100., pId1, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new PersonDepartureEvent(100., pId1, link1, "car", "car"));
		collector.handleEvent(new ActivityEndEvent(100., pId2, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new PersonDepartureEvent(100., pId2, link1, "ride", "ride"));

		// Both enter the same vehicle
		collector.handleEvent(new PersonEntersVehicleEvent(100., pId1, vehicle));
		collector.handleEvent(new PersonEntersVehicleEvent(100., pId2, vehicle));

		// Vehicle moves l1 -> l2
		collector.handleEvent(new VehicleEntersTrafficEvent(101., pId1, link1, vehicle, "car", 1.0));
		collector.handleEvent(new LinkLeaveEvent(110., vehicle, link1));
		collector.handleEvent(new LinkEnterEvent(110., vehicle, link2));
		collector.handleEvent(new VehicleLeavesTrafficEvent(115., pId1, link2, vehicle, "car", 1.0));

		// Person 2 leaves early at link 2
		collector.handleEvent(new PersonLeavesVehicleEvent(115., pId2, vehicle));
		collector.handleEvent(new PersonArrivalEvent(115., pId2, link2, "ride"));
		collector.handleEvent(new ActivityStartEvent(115., pId2, link2, null, "work", new Coord(1000, 0)));

		// Vehicle continues l2 -> l3 for Person 1
		collector.handleEvent(new VehicleEntersTrafficEvent(115., pId1, link2, vehicle, "car", 1.0));
		collector.handleEvent(new LinkLeaveEvent(120., vehicle, link2));
		collector.handleEvent(new LinkEnterEvent(120., vehicle, link3));
		collector.handleEvent(new VehicleLeavesTrafficEvent(130., pId1, link3, vehicle, "car", 1.0));
		collector.handleEvent(new PersonLeavesVehicleEvent(130., pId1, vehicle));
		collector.handleEvent(new PersonArrivalEvent(130., pId1, link3, "car"));
		collector.handleEvent(new ActivityStartEvent(130., pId1, link3, null, "work", new Coord(2000, 0)));

		collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fbc, times(2)).addBackpack(backPackCaptor.capture());

		var backPacks = backPackCaptor.getAllValues();
		var bp1 = backPacks.stream().filter(b -> b.personId().equals(pId1)).findFirst().orElseThrow();
		var bp2 = backPacks.stream().filter(b -> b.personId().equals(pId2)).findFirst().orElseThrow();

		// Assertions for Person 2 (the rider who left early)
		var leg2 = (Leg) bp2.experiencedPlan().getPlanElements().get(1);
		assertEquals("ride", leg2.getMode());
		assertEquals(15.0, leg2.getTravelTime().seconds());
		assertEquals(link2, leg2.getRoute().getEndLinkId());

		// Assertions for Person 1 (the driver who went the full distance)
		var leg1 = (Leg) bp1.experiencedPlan().getPlanElements().get(1);
		assertEquals("car", leg1.getMode());
		assertEquals(30.0, leg1.getTravelTime().seconds());
		assertEquals(link3, leg1.getRoute().getEndLinkId());
	}

	@Test
	void testAgentStuckDuringTeleportation() {

		var pId = Id.createPersonId("p1");
		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		pop.addPerson(pop.getFactory().createPerson(pId));
		var link1 = Id.createLinkId("l1");

		var messaging = mock(PartitionTransfer.class);
		var network = NetworkUtils.createNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1000, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addLink(network.getFactory().createLink(link1, node1, node2));

		var fbc = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.walk, new BackpackGenericRouteProvider());

		var collector = new BackpackDataCollector(messaging, network, pop, fbc, providers);

		var distAgent = mock(DistributedMobsimAgent.class);
		when(distAgent.getId()).thenReturn(pId);

		insert(collector, distAgent, link1);
		collector.handleEvent(new ActivityEndEvent(100., pId, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new PersonDepartureEvent(110., pId, link1, "walk", "walk"));
		collector.handleEvent(new PersonStuckEvent(120., pId, link1, "walk"));

		// backpacks of stuck agents are handed in after the mobsim
		verify(fbc, never()).addBackpack(any());
		collector.afterMobsim();

		// Verify scoring and plan collection
		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fbc).addBackpack(backPackCaptor.capture());

		var experiencedPlan = backPackCaptor.getValue().experiencedPlan();
		assertEquals(1, experiencedPlan.getPlanElements().size());

		assertInstanceOf(Activity.class, experiencedPlan.getPlanElements().getFirst());
	}

	@Test
	public void testDontRegisterUnknownAgent() {
		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		var ignored = Id.createPersonId("p1");
		var ignoredAgent = mock(DistributedMobsimAgent.class);
		when(ignoredAgent.getId()).thenReturn(ignored);
		var registered = Id.createPersonId("p2");
		var registeredAgent = mock(DistributedMobsimAgent.class);
		when(registeredAgent.getId()).thenReturn(registered);
		pop.addPerson(pop.getFactory().createPerson(registeredAgent.getId()));

		var link1 = Id.createLinkId("l1");
		var messaging = mock(PartitionTransfer.class);
		var network = NetworkUtils.createNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1000, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addLink(network.getFactory().createLink(link1, node1, node2));

		var fbc = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.car, new BackpackNetworkRouteProvider(network));

		var collector = new BackpackDataCollector(messaging, network, pop, fbc, providers);

		insert(collector, ignoredAgent, link1);
		insert(collector, registeredAgent, link1);

		// make sure the collector doesn't crash when we send it events with the ignored agent.
		collector.handleEvent(new ActivityEndEvent(100., ignored, link1, null, "home", new Coord(0, 0)));
		collector.handleEvent(new ActivityEndEvent(100., registered, link1, null, "whatever", new Coord(0, 0)));

		collector.afterMobsim();
		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fbc, times(1)).addBackpack(backPackCaptor.capture());
		assertEquals(registered, backPackCaptor.getValue().personId());
	}

	@Test
	public void testDontProcessUnknownAgent() {
		var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		var ignored = Id.createPersonId("p1");
		var ignoredAgent = mock(DistributedMobsimAgent.class);
		when(ignoredAgent.getId()).thenReturn(ignored);
		var registered = Id.createPersonId("p2");
		var registeredAgent = mock(DistributedMobsimAgent.class);
		when(registeredAgent.getId()).thenReturn(registered);
		pop.addPerson(pop.getFactory().createPerson(registeredAgent.getId()));

		var link1 = Id.createLinkId("l1");
		var messaging = mock(PartitionTransfer.class);
		var network = NetworkUtils.createNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1000, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addLink(network.getFactory().createLink(link1, node1, node2));

		var asc = mock(AgentSourcesContainer.class);
		var ignoredVehicle = mock(DistributedMobsimVehicle.class);
		var ignoredDriver = mock(MobsimDriverAgent.class);
		when(ignoredDriver.getId()).thenReturn(ignored);
		when(ignoredVehicle.getDriver()).thenReturn(ignoredDriver);
		when(asc.vehicleFromContainer(any())).thenReturn(ignoredVehicle);
		var fbc = mock(FinishedBackpackCollector.class);
		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.car, new BackpackNetworkRouteProvider(network));

		var collector = new BackpackDataCollector(messaging, network, pop, fbc, providers);

		collector.getMessageHandlers()
			.get(Backpack.Msg.class)
			.handle(List.of(new Backpack.Msg(registered, List.of(), 0, new BackpackPlan.Msg(null, null, null))), 0);

		// make sure the collector doesn't crash when we send it events with the ignored agent.
		collector.handleEvent(new ActivityEndEvent(100., ignored, link1, null, "home", new Coord(0, 0)));

		collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fbc, times(1)).addBackpack(backPackCaptor.capture());
		assertEquals(registered, backPackCaptor.getValue().personId());
	}

	@Test
	void testStayHomeAgent() {
		var pId = Id.createPersonId("p1");
		var link1 = Id.createLinkId("l1");
		var fixture = new Fixture(pId);

		var home = PopulationUtils.createActivityFromLinkId("home", link1);
		home.setCoord(new Coord(0, 0));
		fixture.collector.onAgentInserted(planAgent(pId, link1, home));
		fixture.collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fixture.fbc, times(1)).addBackpack(backPackCaptor.capture());
		var experiencedPlan = backPackCaptor.getValue().experiencedPlan();
		assertEquals(1, experiencedPlan.getPlanElements().size());
		var act = (Activity) experiencedPlan.getPlanElements().getFirst();
		assertEquals("home", act.getType());
		assertEquals(link1, act.getLinkId());
		assertEquals(new Coord(0, 0), act.getCoord());
		assertEquals(OptionalTime.undefined(), act.getStartTime());
		assertEquals(OptionalTime.undefined(), act.getEndTime());
	}

	@Test
	void testStayHomeAgentReceivesMoney() {
		var pId = Id.createPersonId("p1");
		var link1 = Id.createLinkId("l1");
		var fixture = new Fixture(pId);

		fixture.collector.onAgentInserted(planAgent(pId, link1, PopulationUtils.createActivityFromLinkId("home", link1)));
		var moneyEvent = new PersonMoneyEvent(100., pId, -10, "toll", "operator", "ref");
		fixture.collector.handleEvent(moneyEvent);
		fixture.collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fixture.fbc, times(1)).addBackpack(backPackCaptor.capture());
		assertEquals(List.of(moneyEvent), List.copyOf(backPackCaptor.getValue().events()));
	}

	@Test
	void testPlannedActivityIsCompletedByActivityEnd() {
		var pId = Id.createPersonId("p1");
		var link1 = Id.createLinkId("l1");
		var fixture = new Fixture(pId);

		fixture.collector.onAgentInserted(planAgent(pId, link1, PopulationUtils.createActivityFromLinkId("home", link1)));
		fixture.collector.handleEvent(new ActivityEndEvent(100., pId, link1, null, "home", new Coord(0, 0)));
		fixture.collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fixture.fbc, times(1)).addBackpack(backPackCaptor.capture());
		var experiencedPlan = backPackCaptor.getValue().experiencedPlan();
		assertEquals(1, experiencedPlan.getPlanElements().size());
		var act = (Activity) experiencedPlan.getPlanElements().getFirst();
		assertEquals("home", act.getType());
		assertEquals(100., act.getEndTime().seconds(), 1e-9);
	}

	@Test
	void testAbortAtInsertion() {
		var pId = Id.createPersonId("p1");
		var link1 = Id.createLinkId("l1");
		var fixture = new Fixture(pId);

		fixture.collector.onAgentInserted(planAgent(pId, link1, PopulationUtils.createActivityFromLinkId("home", link1)));
		var stuckEvent = new PersonStuckEvent(0., pId, link1, null);
		fixture.collector.handleEvent(stuckEvent);
		// stuck agents keep collecting events until the mobsim finishes
		var moneyEvent = new PersonMoneyEvent(10., pId, -10, "toll", "operator", "ref");
		fixture.collector.handleEvent(moneyEvent);
		fixture.collector.afterMobsim();

		var backPackCaptor = ArgumentCaptor.forClass(FinishedBackpack.class);
		verify(fixture.fbc, times(1)).addBackpack(backPackCaptor.capture());
		assertEquals(List.of(stuckEvent, moneyEvent), List.copyOf(backPackCaptor.getValue().events()));
	}

	@Test
	void testEventForUnregisteredPersonThrows() {
		var pId = Id.createPersonId("p1");
		var link1 = Id.createLinkId("l1");
		var fixture = new Fixture(pId);

		var e = assertThrows(IllegalStateException.class,
			() -> fixture.collector.handleEvent(new ActivityEndEvent(100., pId, link1, null, "home", new Coord(0, 0))));
		assertTrue(e.getMessage().contains("'p1'"));
		assertTrue(e.getMessage().contains("'" + ActivityEndEvent.EVENT_TYPE + "'"));
	}

	@Test
	void testUnregisteredPersonEntersVehicleThrows() {
		var pId = Id.createPersonId("p1");
		var vehicle = Id.createVehicleId("v1");
		var link1 = Id.createLinkId("l1");
		var fixture = new Fixture(pId);

		assertThrows(IllegalStateException.class, () -> fixture.collector.handleEvent(new PersonEntersVehicleEvent(100., pId, vehicle)));
		// the failed event must not have registered anything for the vehicle. Otherwise, dispatching vehicle events would fail.
		assertDoesNotThrow(() -> fixture.collector.handleEvent(new LinkLeaveEvent(110., vehicle, link1)));
	}

	private static void insert(BackpackDataCollector collector, DistributedMobsimAgent agent, Id<Link> startLink) {
		when(agent.getCurrentLinkId()).thenReturn(startLink);
		collector.onAgentInserted(agent);
	}

	private static DistributedMobsimAgent planAgent(Id<Person> id, Id<Link> startLink, Activity firstActivity) {
		var agent = mock(DistributedMobsimAgent.class, withSettings().extraInterfaces(PlanAgent.class));
		when(agent.getId()).thenReturn(id);
		when(agent.getCurrentLinkId()).thenReturn(startLink);
		when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(firstActivity);
		return agent;
	}

	/**
	 * A collector on a single link network with one person in the population.
	 */
	private static class Fixture {

		final FinishedBackpackCollector fbc = mock(FinishedBackpackCollector.class);
		final BackpackDataCollector collector;

		Fixture(Id<Person> personId) {
			var pop = PopulationUtils.createPopulation(ConfigUtils.createConfig());
			pop.addPerson(pop.getFactory().createPerson(personId));
			var network = NetworkUtils.createNetwork();
			var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
			var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1000, 0));
			network.addNode(node1);
			network.addNode(node2);
			network.addLink(network.getFactory().createLink(Id.createLinkId("l1"), node1, node2));
			Map<String, BackpackRouteProvider> providers = new HashMap<>();
			providers.put(TransportMode.walk, new BackpackGenericRouteProvider());
			collector = new BackpackDataCollector(mock(PartitionTransfer.class), network, pop, fbc, providers);
		}
	}
}
