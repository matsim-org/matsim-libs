package org.matsim.core.mobsim.qsim.qnetsimengine;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.*;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.QSimConfigGroup.NodeTransition;
import org.matsim.core.controler.PrepareForSimUtils;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.mobsim.qsim.QSimBuilder;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;

import java.time.Duration;
import java.util.List;

/**
 * Node with four in-links: three with capacity 1e6 and one with a fractional capacity.
 * The sum of in-link capacities is computed in link-id order and then reduced link by link.
 * With these values the double rounding leaves about 2.3e-10, which is above the 1e-10 threshold of
 * QNodeImpl.capacityLeft(), although no in-link is left.
 */
public class QNodeCapacityResidualTest {

	@Test
	void randomDistribution_integerCapacity_finishes() {
		Assertions.assertTimeoutPreemptively(Duration.ofSeconds(20), () -> runQSim(6092.0, NodeTransition.emptyBufferAfterBufferRandomDistribution_dontBlockNode));
	}

	@Test
	void randomDistribution_fractionalCapacity_finishes() {
		Assertions.assertTimeoutPreemptively(Duration.ofSeconds(20), () -> runQSim(6091.7, NodeTransition.emptyBufferAfterBufferRandomDistribution_dontBlockNode));
	}

	@Test
	void moveVehByVehRandom_fractionalCapacity_finishes() {
		Assertions.assertTimeoutPreemptively(Duration.ofSeconds(20), () -> runQSim(6091.7, NodeTransition.moveVehByVehRandomDistribution_dontBlockNode));
	}

	@Test
	void deterministicPriorities_fractionalCapacity_finishes() {
		Assertions.assertTimeoutPreemptively(Duration.ofSeconds(20), () -> runQSim(6091.7, NodeTransition.moveVehByVehDeterministicPriorities_nodeBlockedWhenSingleOutlinkFull));
	}

	private static void runQSim(double smallCapacity, NodeTransition nodeTransition) {
		Config config = ConfigUtils.createConfig();
		config.qsim().setNodeTransitionLogic(nodeTransition);
		Scenario scenario = ScenarioUtils.createScenario(config);
		Network network = scenario.getNetwork();

		Node center = NetworkUtils.createAndAddNode(network, Id.createNodeId("qcr_center"), new Coord(0, 0));
		Node end = NetworkUtils.createAndAddNode(network, Id.createNodeId("qcr_end"), new Coord(1000, 0));
		Link out = NetworkUtils.createAndAddLink(network, Id.createLinkId("qcr_out"), center, end, 1000, 20, 1e6, 1);

		// link ids sort as in1 < in2 < in3 < in4, so the sum is 1e6 + 1e6 + small + 1e6
		double[] capacities = {1e6, 1e6, smallCapacity, 1e6};
		PopulationFactory pf = scenario.getPopulation().getFactory();
		for (int i = 0; i < capacities.length; i++) {
			Node start = NetworkUtils.createAndAddNode(network, Id.createNodeId("qcr_start" + (i + 1)), new Coord(-100, 100 * i));
			Link in = NetworkUtils.createAndAddLink(network, Id.createLinkId("qcr_in" + (i + 1)), start, center, 100, 20, capacities[i], 1);
			// return link only keeps the network strongly connected; it does not touch the center node
			NetworkUtils.createAndAddLink(network, Id.createLinkId("qcr_back" + (i + 1)), end, start, 1000, 20, 1e6, 1);

			Person person = pf.createPerson(Id.createPersonId("qcr_p" + (i + 1)));
			Plan plan = pf.createPlan();
			Activity home = pf.createActivityFromLinkId("h", in.getId());
			home.setEndTime(0);
			plan.addActivity(home);
			Leg leg = pf.createLeg(TransportMode.car);
			NetworkRoute route = RouteUtils.createLinkNetworkRouteImpl(in.getId(), List.of(), out.getId());
			leg.setRoute(route);
			plan.addLeg(leg);
			plan.addActivity(pf.createActivityFromLinkId("w", out.getId()));
			person.addPlan(plan);
			scenario.getPopulation().addPerson(person);
		}

		PrepareForSimUtils.createDefaultPrepareForSim(scenario).run();
		new QSimBuilder(config).useDefaults().build(scenario, EventsUtils.createEventsManager()).run();
	}
}
