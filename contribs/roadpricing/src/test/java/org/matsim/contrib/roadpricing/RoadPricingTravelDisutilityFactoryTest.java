package org.matsim.contrib.roadpricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Collectors;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup.RoutingAlgorithmType;
import org.matsim.core.router.AStarLandmarksFactory;
import org.matsim.core.router.DijkstraFactory;
import org.matsim.core.router.costcalculators.RandomizingTimeDistanceTravelDisutilityFactory;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.MutableScenario;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

public class RoadPricingTravelDisutilityFactoryTest {

	private static final double SHORT_ROUTE_ADVANTAGE = 20.0; // the detour via links 3 and 4 takes 20 seconds longer than link 5

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	private final TravelTime travelTime = (link, time, person, vehicle) -> link.getLength() / link.getFreespeed();
	/** Disutility in seconds, independent of any scoring parameters. */
	private final TravelDisutilityFactory secondsFactory = tt -> new TravelDisutility() {
		@Override
		public double getLinkTravelDisutility(Link link, double time, Person person, Vehicle vehicle) {
			return tt.getLinkTravelTime(link, time, person, vehicle);
		}

		@Override
		public double getLinkMinimumTravelDisutility(Link link) {
			return link.getLength() / link.getFreespeed();
		}
	};

	private Config config;
	private MutableScenario scenario;
	private RoadPricingSchemes schemes;
	private Person person;

	@BeforeEach
	void setUp() {
		this.config = ConfigUtils.createConfig();
		this.scenario = (MutableScenario) ScenarioUtils.createScenario(this.config);
		// from node 2 to node 4, there is link 5 and the longer alternative with links 3 and 4. Each link is 100m long and takes 20s.
		RoadPricingTestUtils.createNetwork2(this.scenario);
		this.schemes = new RoadPricingSchemes();
		this.person = this.scenario.getPopulation().getFactory().createPerson(Id.createPersonId("p"));
	}

	@Test
	void testDisutility() {
		CostScheme costScheme = this.schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(100, 200, 0.5);
		addTollScheme("distance", "distance", "5").addCostRef(null, costScheme, 1.0);
		addTollScheme("link", "link", "5", "6").addCostRef(null, costScheme, 4.0);
		this.config.scoring().setMarginalUtilityOfMoney(3.0);
		TravelDisutility disutility = createDisutility();

		assertEquals(20 + 3 * (0.5 * 100 + 0.5 * 4), getDisutility(disutility, "5", 100, null), MatsimTestUtils.EPSILON); // both tolls
		assertEquals(20 + 3 * (0.5 * 4), getDisutility(disutility, "6", 100, null), MatsimTestUtils.EPSILON);
		assertEquals(20, getDisutility(disutility, "7", 100, null), MatsimTestUtils.EPSILON); // not tolled
		assertEquals(20, getDisutility(disutility, "5", 99, null), MatsimTestUtils.EPSILON);
		assertEquals(20, getDisutility(disutility, "5", 200, null), MatsimTestUtils.EPSILON);
		assertEquals(20, disutility.getLinkMinimumTravelDisutility(link("5")), MatsimTestUtils.EPSILON);
	}

	@Test
	void testVehicleTypes() {
		CostScheme costScheme = cost("c", 1.0);
		LinkGroup linkGroup = addTollScheme("t", "link", "5");
		linkGroup.addCostRef(null, costScheme, 2.0);
		linkGroup.addCostRef(Id.create("truck", VehicleType.class), costScheme, 5.0);
		linkGroup.addCostRef(Id.create("bus", VehicleType.class), costScheme, 0.0);
		TravelDisutility disutility = createDisutility();

		assertEquals(22, getDisutility(disutility, "5", 0, vehicle("car")), MatsimTestUtils.EPSILON);
		assertEquals(25, getDisutility(disutility, "5", 0, vehicle("truck")), MatsimTestUtils.EPSILON);
		assertEquals(20, getDisutility(disutility, "5", 0, vehicle("bus")), MatsimTestUtils.EPSILON);
		assertEquals(22, getDisutility(disutility, "5", 0, null), MatsimTestUtils.EPSILON); // default
	}

	@Test
	void testMissingVehicleWithoutDefaultCosts() {
		addTollScheme("t", "link", "5").addCostRef(Id.create("car", VehicleType.class), cost("c", 2.0), 1.0);
		TravelDisutility disutility = createDisutility();

		assertEquals(22, getDisutility(disutility, "5", 0, vehicle("car")), MatsimTestUtils.EPSILON);
		assertEquals(20, getDisutility(disutility, "5", 0, null), MatsimTestUtils.EPSILON); // no toll
	}

	private enum Router {
		DIJKSTRA(new DijkstraFactory()), ASTAR(new AStarLandmarksFactory(2, 1)), SPEEDY_ALT(new SpeedyALTFactory());

		private final LeastCostPathCalculatorFactory factory;

		Router(LeastCostPathCalculatorFactory factory) {
			this.factory = factory;
		}
	}

	@ParameterizedTest
	@EnumSource(Router.class)
	void testRoutes(Router router) {
		CostScheme costScheme = this.schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(1000, 2000, SHORT_ROUTE_ADVANTAGE - 1);
		costScheme.createAndAddCost(2000, 3000, SHORT_ROUTE_ADVANTAGE + 1);
		LinkGroup linkGroup = addTollScheme("t", "link", "5");
		linkGroup.addCostRef(null, costScheme, 1.0);
		linkGroup.addCostRef(Id.create("truck", VehicleType.class), costScheme, 2.0);

		assertEquals("2 5 6", route(router, 0, vehicle("car")));
		assertEquals("2 5 6", route(router, 0, vehicle("truck")));
		assertEquals("2 5 6", route(router, 1000, vehicle("car"))); // paying is cheaper than the detour
		assertEquals("2 3 4 6", route(router, 1000, vehicle("truck")));
		assertEquals("2 3 4 6", route(router, 2500, vehicle("car")));
		assertEquals("2 5 6", route(router, 1970, vehicle("car"))); // enters link 5 at 1990, before the toll increases
		assertEquals("2 3 4 6", route(router, 1985, vehicle("car"))); // enters link 5 at 2005
	}

	@Test
	void testRandomizedToll() {
		this.config.routing().setRoutingRandomness(3.0);
		TravelDisutilityFactory baseFactory = new RandomizingTimeDistanceTravelDisutilityFactory(TransportMode.car, this.config);
		addTollScheme("t", "link", "5").addCostRef(null, cost("c", 2.0), 1.0);
		this.config.scoring().setMarginalUtilityOfMoney(3.0);
		TravelDisutility disutility = new RoadPricingTravelDisutilityFactory(baseFactory, new SchemeTollCosts(this.schemes), this.config, true).createTravelDisutility(this.travelTime);

		// both links have the same length and speed, but only link 5 is tolled
		double toll1 = getDisutility(disutility, "5", 0, null) - getDisutility(disutility, "2", 0, null);
		double factor1 = (double) this.person.getCustomAttributes().get("logNormalRnd");
		assertEquals(2.0 * 3.0 * factor1, toll1, MatsimTestUtils.EPSILON);

		this.person = this.scenario.getPopulation().getFactory().createPerson(Id.createPersonId("p2"));
		double toll2 = getDisutility(disutility, "5", 0, null) - getDisutility(disutility, "2", 0, null);
		assertTrue(Math.abs(toll1 - toll2) > MatsimTestUtils.EPSILON, "The toll should be different for each person.");
	}

	/** Areas are avoided for vehicles that have to pay, but only while there is a toll. */
	@Test
	void testAreaToll() {
		CostScheme costScheme = this.schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(1000, 2000, 0.01);
		LinkGroup area = addTollScheme("area", "area", "5");
		area.addCostRef(null, costScheme, 1.0);
		area.addCostRef(Id.create("bus", VehicleType.class), costScheme, 0.0);

		assertEquals("2 5 6", route(Router.DIJKSTRA, 0, vehicle("car")));
		assertEquals("2 3 4 6", route(Router.DIJKSTRA, 1000, vehicle("car")));
		assertEquals("2 5 6", route(Router.DIJKSTRA, 1000, vehicle("bus")));

		// the variant that pays the area toll must still consider the other tolls
		addTollScheme("bridge", "link", "5").addCostRef(null, cost("c2", 2.0), 1.0);
		TravelDisutility disutility = new RoadPricingTravelDisutilityFactory(this.secondsFactory, new SchemeTollCosts(this.schemes), this.config, false)
			.createTravelDisutility(this.travelTime);
		assertEquals(22, getDisutility(disutility, "5", 1000, vehicle("car")), MatsimTestUtils.EPSILON);
	}

	/** The class can also be used without the factory, with the same tolls and checks. */
	@Test
	void testStandaloneTravelDisutility() {
		TollScheme toll = RoadPricingTestUtils.createTollScheme("link", "5");
		RoadPricingTestUtils.getCosts(toll).createAndAddCost(0, 100, 2.0);
		TollCosts tollCosts = RoadPricingUtils.asTollCosts(toll);
		TravelDisutility base = this.secondsFactory.createTravelDisutility(this.travelTime);
		assertEquals(22, getDisutility(new TravelDisutilityIncludingToll(base, tollCosts, this.config), "5", 0, null), MatsimTestUtils.EPSILON);
		assertEquals(26, getDisutility(new TravelDisutilityIncludingToll(base, tollCosts, 3.0, 0.0), "5", 0, null), MatsimTestUtils.EPSILON);

		RoadPricingTestUtils.getCosts(toll).createAndAddCost(100, 200, -2.0);
		assertThrows(IllegalArgumentException.class, () -> getDisutility(new TravelDisutilityIncludingToll(base, tollCosts, this.config), "5", 100, null));
	}

	/** The public constructors must consider all toll schemes. */
	@Test
	void testPublicConstructorsWithMultipleSchemes() {
		addTollScheme("t1", "link", "5").addCostRef(null, cost("c1", 2.0), 1.0);
		LinkGroup linkGroup = addTollScheme("t2", "link", "5");
		linkGroup.addCostRef(null, cost("c2", 1.0), 1.0);
		linkGroup.addCostRef(Id.create("bus", VehicleType.class), cost("c3", 0.0), 1.0);
		TravelDisutility base = this.secondsFactory.createTravelDisutility(this.travelTime);
		RoadPricingTravelDisutilityFactory factory1 = new RoadPricingTravelDisutilityFactory(this.secondsFactory, this.schemes, this.config);
		RoadPricingTravelDisutilityFactory factory2 = new RoadPricingTravelDisutilityFactory(this.secondsFactory, this.schemes, 1.0);
		factory1.setSigma(0.0);
		factory2.setSigma(0.0);

		for (TravelDisutility disutility : List.of(
			new TravelDisutilityIncludingToll(base, this.schemes, this.config),
			new TravelDisutilityIncludingToll(base, this.schemes, 1.0, 0.0),
			factory1.createTravelDisutility(this.travelTime),
			factory2.createTravelDisutility(this.travelTime))) {
			assertEquals(23, getDisutility(disutility, "5", 0, vehicle("car")), MatsimTestUtils.EPSILON);
			assertEquals(22, getDisutility(disutility, "5", 0, vehicle("bus")), MatsimTestUtils.EPSILON);
		}
	}

	/** Small random values must not lead to agents ignoring the area toll. */
	@Test
	void testAreaTollIsNotRandomized() {
		this.config.routing().setRoutingRandomness(3.0);
		TravelDisutilityFactory baseFactory = new RandomizingTimeDistanceTravelDisutilityFactory(TransportMode.car, this.config);
		addTollScheme("t", "area", "5").addCostRef(null, cost("c", 2.0), 1.0);
		TravelDisutility disutility = new RoadPricingTravelDisutilityFactory(baseFactory, new SchemeTollCosts(this.schemes), this.config, true)
			.createTravelDisutility(this.travelTime);
		for (int i = 0; i < 1000; i++) {
			this.person = this.scenario.getPopulation().getFactory().createPerson(Id.createPersonId(i));
			assertTrue(getDisutility(disutility, "5", 0, null) >= 1000.0);
		}
	}

	@Test
	void testPublicConstructorRequiresMatchingRandomness() {
		addTollScheme("t", "link", "5").addCostRef(null, cost("c", 2.0), 1.0);
		RoadPricingTravelDisutilityFactory factory = new RoadPricingTravelDisutilityFactory(this.secondsFactory, this.schemes, this.config);
		assertThrows(IllegalStateException.class, () -> factory.createTravelDisutility(this.travelTime));
		factory.setSigma(0.0);
		assertEquals(22, getDisutility(factory.createTravelDisutility(this.travelTime), "5", 0, null), MatsimTestUtils.EPSILON);
	}

	@Test
	void testUnsupported() {
		addTollScheme("t", "link", "5").addCostRef(null, cost("c", -1.0), 1.0);
		assertThrows(IllegalArgumentException.class, () -> getDisutility(createDisutility(), "5", 0, null));

		this.schemes = new RoadPricingSchemes();
		createDisutility();
		this.config.controller().setRoutingAlgorithmType(RoutingAlgorithmType.CHRouter);
		assertThrows(IllegalArgumentException.class, this::createDisutility);
	}

	/** The inverted network has its own link ids, so the tolls would be ignored or used for the wrong links. */
	@Test
	void linkToLinkRoutingIsNotSupported() {
		this.schemes = new RoadPricingSchemes();
		createDisutility();
		this.config.controller().setLinkToLinkRoutingEnabled(true);
		assertThrows(IllegalArgumentException.class, this::createDisutility);
	}

	private TravelDisutility createDisutility() {
		return new RoadPricingTravelDisutilityFactory(this.secondsFactory, new SchemeTollCosts(this.schemes), this.config, true).createTravelDisutility(this.travelTime);
	}

	private double getDisutility(TravelDisutility disutility, String linkId, double time, Vehicle vehicle) {
		return disutility.getLinkTravelDisutility(link(linkId), time, this.person, vehicle);
	}

	/** Finds the route from node 1 to node 5. */
	private String route(Router router, double time, Vehicle vehicle) {
		Node from = this.scenario.getNetwork().getNodes().get(Id.createNodeId("1"));
		Node to = this.scenario.getNetwork().getNodes().get(Id.createNodeId("5"));
		return router.factory.createPathCalculator(this.scenario.getNetwork(), createDisutility(), this.travelTime)
			.calcLeastCostPath(from, to, time, this.person, vehicle)
			.links.stream().map(link -> link.getId().toString()).collect(Collectors.joining(" "));
	}

	private Link link(String linkId) {
		return this.scenario.getNetwork().getLinks().get(Id.createLinkId(linkId));
	}

	private LinkGroup addTollScheme(String id, String type, String... linkIds) {
		LinkGroup linkGroup = this.schemes.createAndAddTollScheme(id, type).createAndAddLinkGroup();
		for (String linkId : linkIds) {
			linkGroup.addLink(Id.createLinkId(linkId));
		}
		return linkGroup;
	}

	private CostScheme cost(String id, double amount) {
		CostScheme costScheme = this.schemes.createAndAddCostScheme(id);
		costScheme.createAndAddCost(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, amount);
		return costScheme;
	}

	private static Vehicle vehicle(String type) {
		return VehicleUtils.createVehicle(Id.createVehicleId(type),
			VehicleUtils.createVehicleType(Id.create(type, VehicleType.class), TransportMode.car));
	}
}
