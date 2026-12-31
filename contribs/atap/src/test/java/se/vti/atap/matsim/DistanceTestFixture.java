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
 * A tiny test network and population builder for testing the population
 * distance and the replanner selectors.
 * <p>
 * Network: a start link {@code s}, three alternative middle links {@code a},
 * {@code b}, {@code c}, and an end link {@code e}. All trips go from {@code s}
 * via one middle link to {@code e}. Every link has a constant travel time of
 * {@link #TT_S} seconds. The middle links have different capacities so that
 * their weights in the distance differ.
 */
final class DistanceTestFixture {

	static final String CAR = "car";

	static final double TT_S = 10.0;

	// Not static: MATSim's test extension resets the Id caches after every test,
	// which would leave static Ids stale.
	final Id<Link> S = Id.createLinkId("s");
	final Id<Link> A = Id.createLinkId("a");
	final Id<Link> B = Id.createLinkId("b");
	final Id<Link> C = Id.createLinkId("c");
	final Id<Link> E = Id.createLinkId("e");

	final List<Id<Link>> middleLinks = List.of(A, B, C);

	/** Capacities in veh/h. Capacity period is one hour. */
	private final Map<Id<Link>, Double> capacities = Map.of(S, 3600.0, A, 3600.0, B, 1800.0, C, 7200.0, E, 3600.0);

	/** Description of one person: old plan versus new plan. */
	static final class Spec {
		final String personId;
		final Id<Link> oldMiddleLink;
		final double oldDeparture_s;
		final Id<Link> newMiddleLink;
		final double newDeparture_s;

		Spec(String personId, Id<Link> oldMiddleLink, double oldDeparture_s, Id<Link> newMiddleLink,
				double newDeparture_s) {
			this.personId = personId;
			this.oldMiddleLink = oldMiddleLink;
			this.oldDeparture_s = oldDeparture_s;
			this.newMiddleLink = newMiddleLink;
			this.newDeparture_s = newDeparture_s;
		}

		Id<Person> id() {
			return Id.createPersonId(this.personId);
		}
	}

	final Config config;
	final ATAPConfigGroup atapConfig;
	final Scenario scenario;
	final Map<String, TravelTime> mode2travelTime = Map.of(CAR, (link, time_s, person, vehicle) -> TT_S);

	DistanceTestFixture() {
		this.config = ConfigUtils.createConfig();
		this.atapConfig = new ATAPConfigGroup();
		this.config.addModule(this.atapConfig);
		this.scenario = ScenarioUtils.createScenario(this.config);

		final Network network = this.scenario.getNetwork();
		final NetworkFactory nf = network.getFactory();
		final Node n0 = nf.createNode(Id.createNodeId("n0"), new Coord(0, 0));
		final Node n1 = nf.createNode(Id.createNodeId("n1"), new Coord(100, 0));
		final Node n2 = nf.createNode(Id.createNodeId("n2"), new Coord(200, 0));
		final Node n3 = nf.createNode(Id.createNodeId("n3"), new Coord(300, 0));
		for (Node n : List.of(n0, n1, n2, n3)) {
			network.addNode(n);
		}
		this.addLink(nf, network, S, n0, n1);
		this.addLink(nf, network, A, n1, n2);
		this.addLink(nf, network, B, n1, n2);
		this.addLink(nf, network, C, n1, n2);
		this.addLink(nf, network, E, n2, n3);
	}

	private void addLink(NetworkFactory nf, Network network, Id<Link> id, Node from, Node to) {
		final Link link = nf.createLink(id, from, to);
		link.setLength(100.0);
		link.setFreespeed(10.0);
		link.setCapacity(this.capacities.get(id));
		network.addLink(link);
	}

	// -------------------- WEIGHTS --------------------

	double kernelMu_1_s() {
		return Math.log(2.0) / this.atapConfig.getKernelHalftime_s();
	}

	/**
	 * The factor with which the kernel overlap on a link enters the distance,
	 * mirroring the CURRENT production formula mu / c.
	 * <p>
	 * NOTE: Flötteröd (2026), Eq. (25), has mu^2 / (4 c^2) * (1/mu + |dt|) =
	 * mu / (4 c^2) * (1 + mu |dt|) exp(-mu |dt|), i.e. 1/c^2 and a factor 1/4. This
	 * test pins the production behavior and does not decide which is intended.
	 */
	double linkWeight(Id<Link> linkId) {
		final Link link = this.scenario.getNetwork().getLinks().get(linkId);
		final double flowCap_veh_s = this.config.qsim().getFlowCapFactor() * link.getCapacity()
				/ link.getCapacityPeriod();
		return this.kernelMu_1_s() / flowCap_veh_s;
	}

	/** The time kernel, equal to one at zero time difference. */
	double kernel(double timeDifference_s) {
		final double muTimesDelta = this.kernelMu_1_s() * Math.abs(timeDifference_s);
		return Math.exp(-muTimesDelta) * (1.0 + muTimesDelta);
	}

	// -------------------- POPULATIONS --------------------

	private Population newPopulation(List<Spec> specs, boolean oldPlans) {
		final Population population = PopulationUtils.createPopulation(this.config);
		final PopulationFactory pf = population.getFactory();
		for (Spec spec : specs) {
			final Id<Link> middle = oldPlans ? spec.oldMiddleLink : spec.newMiddleLink;
			final double departure_s = oldPlans ? spec.oldDeparture_s : spec.newDeparture_s;

			final Person person = pf.createPerson(spec.id());
			final Plan plan = pf.createPlan();
			final Activity home = pf.createActivityFromLinkId("h", S);
			home.setEndTime(departure_s);
			plan.addActivity(home);
			final Leg leg = pf.createLeg(CAR);
			leg.setDepartureTime(departure_s);
			leg.setRoute(RouteUtils.createLinkNetworkRouteImpl(S, List.of(middle), E));
			plan.addLeg(leg);
			plan.addActivity(pf.createActivityFromLinkId("w", E));
			person.addPlan(plan);
			person.setSelectedPlan(plan);
			population.addPerson(person);
		}
		return population;
	}

	PopulationDistance newDistance(List<Spec> specs) {
		return new PopulationDistance(new PlansContainer(this.newPopulation(specs, true)),
				new PlansContainer(this.newPopulation(specs, false)), this.scenario, this.mode2travelTime);
	}

	// -------------------- RANDOM INSTANCES --------------------

	List<Spec> randomSpecs(Random rnd, int personCnt) {
		final List<Spec> specs = new ArrayList<>(personCnt);
		for (int i = 0; i < personCnt; i++) {
			specs.add(new Spec("p" + i, this.middleLinks.get(rnd.nextInt(3)), 60.0 * rnd.nextInt(20),
					this.middleLinks.get(rnd.nextInt(3)), 60.0 * rnd.nextInt(20)));
		}
		return specs;
	}

	/** Gaps in [0, 10), a quarter of them exactly zero. */
	Map<Id<Person>, Double> randomGaps(Random rnd, List<Spec> specs) {
		final Map<Id<Person>, Double> gaps = new LinkedHashMap<>();
		for (Spec spec : specs) {
			gaps.put(spec.id(), rnd.nextInt(4) == 0 ? 0.0 : 10.0 * rnd.nextDouble());
		}
		return gaps;
	}
}
