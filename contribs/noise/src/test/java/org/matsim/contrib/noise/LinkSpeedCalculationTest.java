package org.matsim.contrib.noise;

import com.google.inject.Guice;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.Vehicle;

public class LinkSpeedCalculationTest {

	/**
	 * A vehicle that ends its trip on a link and departs from there later must not contribute the time in between.
	 */
	@Test
	void testParkedTimeIsNotTravelTime() {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		Network network = scenario.getNetwork();
		Node from = NetworkUtils.createAndAddNode(network, Id.createNodeId("from"), new Coord(0, 0));
		Node to = NetworkUtils.createAndAddNode(network, Id.createNodeId("to"), new Coord(500, 0));
		Id<Link> linkId = NetworkUtils.createAndAddLink(network, Id.createLinkId("link"), from, to, 500, 50 / 3.6, 1000, 1).getId();

		NoiseContext context = new NoiseContextStub(scenario);
		LinkSpeedCalculation linkSpeedCalculation = Guice.createInjector(binder -> {
			binder.bind(NoiseContext.class).toInstance(context);
			binder.bind(NoiseVehicleIdentifier.class).toInstance(vehicleId -> RLS19VehicleType.pkw);
		}).getInstance(LinkSpeedCalculation.class);

		EventsManager events = EventsUtils.createEventsManager();
		events.addHandler(linkSpeedCalculation);

		Id<Person> commuter = Id.createPersonId("commuter");
		Id<Vehicle> commuterCar = Id.createVehicleId("commuter_car");
		Id<Vehicle> throughCar = Id.createVehicleId("through_car");

		// arrives at work ...
		events.processEvent(new LinkEnterEvent(9 * 3600., commuterCar, linkId));
		events.processEvent(new VehicleLeavesTrafficEvent(9 * 3600. + 36, commuter, linkId, commuterCar, TransportMode.car, 1.));
		events.processEvent(new PersonArrivalEvent(9 * 3600. + 36, commuter, linkId, TransportMode.car));

		// ... and goes home eight hours later
		events.processEvent(new VehicleEntersTrafficEvent(17 * 3600., commuter, linkId, commuterCar, TransportMode.car, 1.));
		events.processEvent(new LinkLeaveEvent(17 * 3600. + 1, commuterCar, linkId));

		// another car drives along the link at 50 km/h
		events.processEvent(new LinkEnterEvent(17 * 3600. + 600, throughCar, linkId));
		events.processEvent(new LinkLeaveEvent(17 * 3600. + 636, throughCar, linkId));

		NoiseLink noiseLink = context.getNoiseLinks().get(linkId);
		Assertions.assertEquals(1, noiseLink.getAgentsLeaving(RLS19VehicleType.pkw));
		Assertions.assertEquals(36., noiseLink.getTravelTime_sec(RLS19VehicleType.pkw), MatsimTestUtils.EPSILON);

		RLS19NoiseEmission emission = new RLS19NoiseEmission(scenario, new RoadSurfaceContext(network), new DEMContextImpl(scenario.getConfig()));
		Assertions.assertEquals(50., emission.getV(noiseLink, RLS19VehicleType.pkw), MatsimTestUtils.EPSILON);
	}
}
