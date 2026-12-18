package org.matsim.dsim.simulation.net;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.NetworkPartition;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.mobsim.dsim.DistributedMobsimVehicle;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.MobsimDriverAgent;
import org.matsim.core.mobsim.framework.MobsimTimer;
import org.matsim.core.mobsim.framework.PassengerAgent;
import org.matsim.core.mobsim.qsim.InternalInterface;
import org.matsim.core.mobsim.qsim.agents.PersonDriverAgentImpl;
import org.matsim.core.mobsim.qsim.interfaces.DepartureHandler;
import org.matsim.core.mobsim.qsim.interfaces.Netsim;
import org.matsim.core.population.algorithms.XY2Links;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.dsim.DSimConfigGroup;
import org.matsim.dsim.TestUtils;
import org.matsim.dsim.simulation.AgentSourcesContainer;
import org.matsim.dsim.simulation.PartitionTransfer;
import org.matsim.dsim.simulation.SimpleVehicle;
import org.matsim.vehicles.VehicleType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NetworkTrafficEngineTest {

	@Test
	public void singleVehicleOnLocalNetwork() {

		var scenario = createScenario();
		var expectedEvents = createExpectedEvents();
		var eventsManager = TestUtils.mockExpectingEventsManager(expectedEvents);
		var timeInterpretation = TimeInterpretation.create(scenario.getConfig());
		var wait2link = new DefaultWait2Link(eventsManager);
		var activeNodes = new ActiveNodes(eventsManager);
		var activeLinks = new ActiveLinks();
		var partitionTransfer = mock(PartitionTransfer.class);
		var parkedVehicles = new MassConservingParking();
		var simNetwork = new SimNetwork(scenario.getNetwork(), scenario.getConfig(), NetworkPartition.SINGLE_INSTANCE, activeLinks, activeNodes, partitionTransfer);
		var config = new DSimConfigGroup();
		var asc = mock(AgentSourcesContainer.class);
		var networkDepartureHandler = new NetworkTrafficDepartureHandler(simNetwork, config, parkedVehicles, wait2link, eventsManager);

		var engine = new NetworkTrafficEngine(asc, simNetwork,
			activeNodes, activeLinks, parkedVehicles, wait2link, eventsManager);

		var timer = mock(MobsimTimer.class);

		Person person = scenario.getPopulation().getPersons().get(Id.createPersonId("person"));
		PersonDriverAgentImpl agent = new PersonDriverAgentImpl(person.getSelectedPlan(), scenario, eventsManager, timer, timeInterpretation);

		// The planned vehicle id will be the same as the agent id
		SimpleVehicle vehicle = TestUtils.createVehicle("person", 1.0, 10);
		vehicle.setDriver(agent);
		agent.setVehicle(vehicle);
		engine.beforeMobsim();

		engine.addParkedVehicle(vehicle, agent.getCurrentLinkId());

		AtomicInteger i = new AtomicInteger(0);

		agent.endActivityAndComputeNextState(0);

		engine.setInternalInterface(new InternalInterface() {
			@Override
			public Netsim getMobsim() {
				return mock(Netsim.class);
			}

			@Override
			public void arrangeNextAgentState(MobsimAgent agent) {
				assertEquals(112, i.get());
				assertEquals(person.getId(), agent.getId());
			}

			@Override
			public void registerAdditionalAgentOnLink(MobsimAgent agent) {
			}

			@Override
			public MobsimAgent unregisterAdditionalAgentOnLink(Id<Person> agentId, Id<Link> linkId) {
				return null;
			}

			@Override
			public List<DepartureHandler> getDepartureHandlers() {
				return List.of(networkDepartureHandler);
			}
		});

		networkDepartureHandler.handleDeparture(0, agent, agent.getCurrentLinkId());
		do {
			engine.doSimStep(i.get());
		} while (i.getAndIncrement() <= 120);
	}

	@Test
	public void afterSimShouldProcessStuckVehiclesAndNotifyWait2Link() {
		var wait2Link = mock(Wait2Link.class);
		var simNetwork = mock(SimNetwork.class);
		var eventsManager = mock(EventsManager.class);
		var engine = new NetworkTrafficEngine(mock(AgentSourcesContainer.class), simNetwork, mock(ActiveNodes.class),
			mock(ActiveLinks.class), mock(ParkedVehicles.class), wait2Link, eventsManager);

		var link1 = mock(SimLink.class);
		var linkId1 = Id.createLinkId("l1");
		when(link1.getId()).thenReturn(linkId1);
		var link2 = mock(SimLink.class);
		var linkId2 = Id.createLinkId("l2");
		when(link2.getId()).thenReturn(linkId2);

		when(simNetwork.getLinks()).thenReturn(Map.of(linkId1, link1, linkId2, link2));

		var vehicle1 = mock(DistributedMobsimVehicle.class);
		var agent1 = mock(MobsimDriverAgent.class);
		when(vehicle1.getDriver()).thenReturn(agent1);
		when(vehicle1.getCurrentLinkId()).thenReturn(linkId1);
		when(agent1.getId()).thenReturn(Id.createPersonId("p1"));
		when(agent1.getMode()).thenReturn("car");

		var vehicle2 = mock(DistributedMobsimVehicle.class);
		var agent2 = mock(MobsimDriverAgent.class);
		when(vehicle2.getDriver()).thenReturn(agent2);
		when(vehicle2.getCurrentLinkId()).thenReturn(linkId2);
		when(agent2.getId()).thenReturn(Id.createPersonId("p2"));
		when(agent2.getMode()).thenReturn("car");
		var passenger = mock(PassengerAgent.class);
		when(passenger.getId()).thenReturn(Id.createPersonId("passenger"));
		when(passenger.getMode()).thenReturn("pt");
		doReturn(List.of(passenger)).when(vehicle2).getPassengers();

		when(link1.removeAllVehicles()).thenReturn(List.of(vehicle1));
		when(link2.removeAllVehicles()).thenReturn(List.of(vehicle2));

		engine.afterMobsim();

		verify(wait2Link, times(1)).afterMobsim();
		verify(eventsManager, times(3)).processEvent(any(PersonStuckEvent.class));
		verify(eventsManager).processEvent(argThat(event -> event instanceof PersonStuckEvent e && e.getPersonId().equals(Id.createPersonId("p1"))));
		verify(eventsManager).processEvent(argThat(event -> event instanceof PersonStuckEvent e && e.getPersonId().equals(Id.createPersonId("p2"))));
		verify(eventsManager).processEvent(argThat(event -> event instanceof PersonStuckEvent e
			&& e.getPersonId().equals(Id.createPersonId("passenger")) && e.getLegMode().equals("pt")));
	}

	private static List<Event> createExpectedEvents() {
		var personId = Id.createPersonId("person");
		var vehicleId = Id.createVehicleId("person");

		// TODO: Enter and leave events now missing

		return new ArrayList<>(List.of(
			new ActivityEndEvent(0, personId, Id.createLinkId("l1"), null, "start", new Coord(-100, 100)),
			new PersonEntersVehicleEvent(0, personId, vehicleId),
			new VehicleEntersTrafficEvent(0, personId, Id.createLinkId("l1"), vehicleId, "car", 1.0),
			new LinkLeaveEvent(1, vehicleId, Id.createLinkId("l1")),
			new LinkEnterEvent(1, vehicleId, Id.createLinkId("l2")),
			new LinkLeaveEvent(102, vehicleId, Id.createLinkId("l2")),
			new LinkEnterEvent(102, vehicleId, Id.createLinkId("l3")),
			new VehicleLeavesTrafficEvent(112, personId, Id.createLinkId("l3"), vehicleId, "car", 1.0),
			new PersonLeavesVehicleEvent(112, personId, vehicleId),
			new PersonArrivalEvent(112, personId, Id.createLinkId("l3"), "car"),
			new ActivityStartEvent(112, personId, Id.createLinkId("l3"), null, "destination", new Coord(1200, 0))
		));
	}

	private static Scenario createScenario() {

		var scenario = ScenarioUtils.createMutableScenario(ConfigUtils.createConfig());
		scenario.setNetwork(TestUtils.createLocalThreeLinkNetwork());
		addPerson(scenario);
		addVehicle(scenario);
		return scenario;
	}

	private static void addVehicle(Scenario scenario) {

		var type = scenario.getVehicles().getFactory().createVehicleType(Id.create("vehicle-type", VehicleType.class));
		type.setNetworkMode("car");
		type.setMaximumVelocity(10);
		type.setPcuEquivalents(1);
		scenario.getVehicles().addVehicleType(type);

		for (var person : scenario.getPopulation().getPersons().values()) {
			for (var vehType : scenario.getVehicles().getVehicleTypes().values()) {
				var vehicleId = Id.createVehicleId(person.getId().toString() + "_" + vehType.getNetworkMode());
				var vehicle = scenario.getVehicles().getFactory().createVehicle(vehicleId, vehType);
				scenario.getVehicles().addVehicle(vehicle);
			}
		}
	}

	private static void addPerson(Scenario scenario) {
		var factory = scenario.getPopulation().getFactory();
		var person = factory.createPerson(Id.createPersonId("person"));
		var plan = factory.createPlan();

		var startAct = factory.createActivityFromCoord(
			Id.create("start", String.class).toString(), new Coord(-100, 100));
		startAct.setEndTime(10);
		plan.addActivity(startAct);
		var leg = factory.createLeg(Id.create("car", String.class).toString());
		leg.setRoutingMode("car");
		var route = RouteUtils.createLinkNetworkRouteImpl(
			Id.createLinkId("l1"),
			List.of(Id.createLinkId("l2")),
			Id.createLinkId("l3"));
		leg.setRoute(route);
		plan.addLeg(leg);
		plan.addActivity(
			factory.createActivityFromCoord(
				Id.create("destination", String.class).toString(), new Coord(1200, 0)
			)
		);

		new XY2Links(scenario).run(plan);
		person.addPlan(plan);
		scenario.getPopulation().addPerson(person);
	}
}
