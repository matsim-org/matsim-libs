package org.matsim.contrib.roadpricing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.PersonMoneyEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.handler.PersonMoneyEventHandler;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.DefaultRoutingModules;
import org.matsim.core.router.DefaultRoutingRequest;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.costcalculators.RandomizingTimeDistanceTravelDisutilityFactory;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.facilities.Facility;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

/** The router and the payment must agree on the price of a vehicle type. */
class VehicleTypeTollRoutingTest {

	private final Scenario scenario = createScenario();

	/** The tunnel (link 2) costs 0.001 for cars and 1000 for trucks. The detour (links 3 4) takes 100 s more. */
	@Test
	void truckAvoidsLinkThatIsExpensiveForTrucks() {
		LinkGroup tunnel = tunnel();
		tunnel.addCostRef(null, this.costs, 1.0);
		tunnel.addCostRef(Id.create("truck", VehicleType.class), this.costs, 1_000_000.0);
		assertEquals("car: route [2], paid [0.001]; truck: route [3, 4], paid []", routeAndPay("car") + "; " + routeAndPay("truck"));
	}

	/** Only trucks have to pay, there are no default costs. */
	@Test
	void truckAvoidsLinkThatIsOnlyTolledForTrucks() {
		tunnel().addCostRef(Id.create("truck", VehicleType.class), this.costs, 1_000_000.0);
		assertEquals("car: route [2], paid []; truck: route [3, 4], paid []", routeAndPay("car") + "; " + routeAndPay("truck"));
	}

	private CostScheme costs;

	private LinkGroup tunnel() {
		RoadPricingSchemes schemes = RoadPricingUtils.addOrGetRoadPricingSchemes(this.scenario);
		this.costs = schemes.createAndAddCostScheme("c");
		this.costs.createAndAddCost(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 0.001);
		LinkGroup linkGroup = schemes.createAndAddTollScheme("tunnel", RoadPricingScheme.TOLL_TYPE_LINK).createAndAddLinkGroup();
		linkGroup.addLink(Id.createLinkId("2"));
		return linkGroup;
	}

	/** Uses the router of accessEgressType=none, and the handler that lets the drivers pay. */
	private String routeAndPay(String mode) {
		Person person = this.scenario.getPopulation().getPersons().get(Id.createPersonId(mode));
		Network network = this.scenario.getNetwork();
		TravelTime travelTime = new FreeSpeedTravelTime();
		TollCosts tollCosts = RoadPricingUtils.getTollCosts(this.scenario);
		RoadPricingTravelDisutilityFactory disutility = new RoadPricingTravelDisutilityFactory(
			new RandomizingTimeDistanceTravelDisutilityFactory(mode, this.scenario.getConfig()), tollCosts, 1.0);
		disutility.setSigma(0.0);
		RoutingModule router = DefaultRoutingModules.createPureNetworkRouter(mode, this.scenario.getPopulation().getFactory(), this.scenario, network,
			new SpeedyALTFactory().createPathCalculator(network, disutility.createTravelDisutility(travelTime), travelTime));
		Leg leg = (Leg) router.calcRoute(DefaultRoutingRequest.withoutAttributes(facility("1"), facility("5"), 7 * 3600, person)).getFirst();
		NetworkRoute route = (NetworkRoute) leg.getRoute();

		List<Double> paid = new ArrayList<>();
		EventsManager events = EventsUtils.createEventsManager();
		events.addHandler((PersonMoneyEventHandler) (PersonMoneyEvent event) -> paid.add(-event.getAmount()));
		new RoadPricingTollCalculator(this.scenario, tollCosts, events);
		events.initProcessing();
		events.processEvent(new VehicleEntersTrafficEvent(0, person.getId(), route.getStartLinkId(), route.getVehicleId(), mode, 1.0));
		route.getLinkIds().forEach(linkId -> events.processEvent(new LinkEnterEvent(1, route.getVehicleId(), linkId)));
		events.finishProcessing();
		return mode + ": route " + route.getLinkIds() + ", paid " + paid;
	}

	private Facility facility(String linkId) {
		Link link = this.scenario.getNetwork().getLinks().get(Id.createLinkId(linkId));
		return new Facility() {
			@Override
			public Id<Link> getLinkId() {
				return link.getId();
			}

			@Override
			public Coord getCoord() {
				return link.getCoord();
			}

			@Override
			public Map<String, Object> getCustomAttributes() {
				return Map.of();
			}
		};
	}

	private static Scenario createScenario() {
		Config config = ConfigUtils.createConfig();
		config.routing().setRoutingRandomness(0.0);
		config.scoring().addModeParams(new ScoringConfigGroup.ModeParams("truck"));
		Scenario scenario = ScenarioUtils.createScenario(config);
		Network network = scenario.getNetwork();
		Node[] nodes = new Node[5];
		double[][] coords = {{0, 0}, {1000, 0}, {2000, 0}, {3000, 0}, {1500, 1000}};
		for (int i = 0; i < nodes.length; i++) {
			nodes[i] = NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(coords[i][0], coords[i][1]));
		}
		addLink(network, "1", nodes[0], nodes[1], 1000);
		addLink(network, "2", nodes[1], nodes[2], 1000);
		addLink(network, "3", nodes[1], nodes[4], 1000);
		addLink(network, "4", nodes[4], nodes[2], 1000);
		addLink(network, "5", nodes[2], nodes[3], 1000);
		for (String mode : List.of("car", "truck")) {
			VehicleType type = VehicleUtils.createVehicleType(Id.create(mode, VehicleType.class), mode);
			scenario.getVehicles().addVehicleType(type);
			Vehicle vehicle = VehicleUtils.createVehicle(Id.createVehicleId(mode), type);
			scenario.getVehicles().addVehicle(vehicle);
			Person person = scenario.getPopulation().getFactory().createPerson(Id.createPersonId(mode));
			VehicleUtils.insertVehicleIdsIntoPersonAttributes(person, Map.of(mode, vehicle.getId()));
			scenario.getPopulation().addPerson(person);
		}
		return scenario;
	}

	private static void addLink(Network network, String id, Node from, Node to, double length) {
		NetworkUtils.createAndAddLink(network, Id.createLinkId(id), from, to, length, 10.0, 1000, 1).setAllowedModes(Set.of("car", "truck"));
	}
}
