package se.vti.atap.matsim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.NetworkFactory;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.api.core.v01.population.PopulationFactory;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.ScenarioUtils;

/**
 * A large synthetic instance for benchmarking and for comparing the
 * implementations of the distance and the replanner selectors on realistic
 * sizes: a grid network, routes that are random walks on it, departures within
 * a morning peak, and a share of persons whose new plan equals the old one.
 */
final class SyntheticDistanceInstance {

	static final String CAR = "car";

	final Config config;
	final ATAPConfigGroup atapConfig;
	final Scenario scenario;
	final Map<String, TravelTime> mode2travelTime = Map.of(CAR, (link, time_s, person, vehicle) -> 20.0);
	final Population oldPopulation;
	final Population newPopulation;
	final Map<Id<Person>, Double> gaps = new LinkedHashMap<>();

	/**
	 * @param gridSize        the network has (gridSize+1)^2 nodes and about
	 *                        4*gridSize*(gridSize+1) links
	 * @param routeLinkCnt    number of links of a route
	 * @param changedShare    share of persons with a different new plan
	 * @param threadCnt       value of global.numberOfThreads
	 */
	SyntheticDistanceInstance(long seed, int gridSize, int personCnt, int routeLinkCnt, double changedShare,
			int threadCnt) {
		final Random rnd = new Random(seed);
		this.config = ConfigUtils.createConfig();
		this.atapConfig = new ATAPConfigGroup();
		this.config.addModule(this.atapConfig);
		this.config.global().setNumberOfThreads(threadCnt);
		this.scenario = ScenarioUtils.createScenario(this.config);

		// Network: bidirectional grid.
		final Network network = this.scenario.getNetwork();
		final NetworkFactory nf = network.getFactory();
		final Node[][] nodes = new Node[gridSize + 1][gridSize + 1];
		for (int x = 0; x <= gridSize; x++) {
			for (int y = 0; y <= gridSize; y++) {
				nodes[x][y] = nf.createNode(Id.createNodeId(x + "_" + y), new Coord(300.0 * x, 300.0 * y));
				network.addNode(nodes[x][y]);
			}
		}
		final List<List<Link>> outLinks = new ArrayList<>();
		final Map<Node, List<Link>> node2out = new LinkedHashMap<>();
		final int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
		for (int x = 0; x <= gridSize; x++) {
			for (int y = 0; y <= gridSize; y++) {
				for (int[] d : dirs) {
					final int x2 = x + d[0];
					final int y2 = y + d[1];
					if (x2 >= 0 && x2 <= gridSize && y2 >= 0 && y2 <= gridSize) {
						final Link link = nf.createLink(
								Id.createLinkId(x + "_" + y + "-" + x2 + "_" + y2), nodes[x][y], nodes[x2][y2]);
						link.setLength(300.0);
						link.setFreespeed(15.0);
						link.setCapacity(1800.0 + 900.0 * rnd.nextInt(3));
						network.addLink(link);
						node2out.computeIfAbsent(nodes[x][y], n -> new ArrayList<>()).add(link);
					}
				}
			}
		}

		this.oldPopulation = PopulationUtils.createPopulation(this.config);
		this.newPopulation = PopulationUtils.createPopulation(this.config);
		final List<Node> allNodes = new ArrayList<>(network.getNodes().values());
		for (int i = 0; i < personCnt; i++) {
			final Id<Person> personId = Id.createPersonId("p" + i);
			final Node start = allNodes.get(rnd.nextInt(allNodes.size()));
			final List<Link> oldRoute = randomWalk(rnd, node2out, start, routeLinkCnt);
			final double oldDeparture_s = 6 * 3600.0 + rnd.nextInt(3 * 3600);
			final boolean changed = rnd.nextDouble() < changedShare;
			final List<Link> newRoute = changed ? randomWalk(rnd, node2out, start, routeLinkCnt) : oldRoute;
			final double newDeparture_s = changed ? Math.max(0.0, oldDeparture_s + rnd.nextInt(1800) - 900.0)
					: oldDeparture_s;
			this.oldPopulation.addPerson(newPerson(personId, oldRoute, oldDeparture_s));
			this.newPopulation.addPerson(newPerson(personId, newRoute, newDeparture_s));
			this.gaps.put(personId, changed ? -10.0 * Math.log(1.0 - rnd.nextDouble()) : 0.0);
		}
	}

	private static List<Link> randomWalk(Random rnd, Map<Node, List<Link>> node2out, Node start, int linkCnt) {
		final List<Link> walk = new ArrayList<>(linkCnt);
		Node node = start;
		Link last = null;
		while (walk.size() < linkCnt) {
			final List<Link> candidates = node2out.get(node);
			Link next = candidates.get(rnd.nextInt(candidates.size()));
			if (last != null && candidates.size() > 1 && next.getToNode() == last.getFromNode()) {
				next = candidates.get(rnd.nextInt(candidates.size())); // mostly avoid u-turns
			}
			walk.add(next);
			last = next;
			node = next.getToNode();
		}
		return walk;
	}

	private static Person newPerson(Id<Person> personId, List<Link> route, double departure_s) {
		final PopulationFactory pf = PopulationUtils.getFactory();
		final Person person = pf.createPerson(personId);
		final Plan plan = pf.createPlan();
		final Activity home = pf.createActivityFromLinkId("h", route.get(0).getId());
		home.setEndTime(departure_s);
		plan.addActivity(home);
		final Leg leg = pf.createLeg(CAR);
		leg.setDepartureTime(departure_s);
		final List<Id<Link>> middle = new ArrayList<>();
		for (int i = 1; i < route.size() - 1; i++) {
			middle.add(route.get(i).getId());
		}
		leg.setRoute(RouteUtils.createLinkNetworkRouteImpl(route.get(0).getId(), middle,
				route.get(route.size() - 1).getId()));
		plan.addLeg(leg);
		plan.addActivity(pf.createActivityFromLinkId("w", route.get(route.size() - 1).getId()));
		person.addPlan(plan);
		person.setSelectedPlan(plan);
		return person;
	}

	PlansContainer oldPlans() {
		return new PlansContainer(this.oldPopulation);
	}

	PlansContainer newPlans() {
		return new PlansContainer(this.newPopulation);
	}
}
