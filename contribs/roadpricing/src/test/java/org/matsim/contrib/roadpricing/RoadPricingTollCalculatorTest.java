package org.matsim.contrib.roadpricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.events.handler.PersonMoneyEventHandler;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.scenario.MutableScenario;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

public class RoadPricingTollCalculatorTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	private record Payment(double time, String person, double amount, String tollScheme) {
	}

	private MutableScenario scenario;
	private RoadPricingSchemes schemes;
	private EventsManager events;
	private List<Payment> payments;

	@BeforeEach
	void setUp() {
		this.scenario = (MutableScenario) ScenarioUtils.createScenario(ConfigUtils.createConfig());
		RoadPricingTestUtils.createNetwork1(this.scenario); // links 0-4, each 100m long
		this.schemes = new RoadPricingSchemes();
		this.events = EventsUtils.createEventsManager();
		this.payments = collectPayments(this.events);
	}

	@Test
	void testDistanceToll() {
		addLinkGroup(addTollScheme("t", "distance"), "1", "2").addCostRef(null, cost("c", 0.02), 1.0);
		startCalculator();
		drive("p", "p", 10, "0", "1", "2", "3");
		assertEquals(List.of(new Payment(11, "p", -2.0, "t"), new Payment(12, "p", -2.0, "t")), this.payments);
	}

	@Test
	void testLinkToll() {
		addLinkGroup(addTollScheme("t", "link"), "0", "1", "2").addCostRef(null, cost("c", 3.0), 1.0);
		startCalculator();
		// no toll for link 0, as the vehicle departs there
		drive("p", "p", 10, "0", "1", "2", "3");
		assertEquals(List.of(new Payment(11, "p", -3.0, "t"), new Payment(12, "p", -3.0, "t")), this.payments);
	}

	@Test
	void testAreaToll_paidOncePerVehicle() {
		addLinkGroup(addTollScheme("t", "area"), "0", "1", "2").addCostRef(null, cost("c", 5.0), 1.0);
		startCalculator();
		drive("p1", "v1", 10, "0", "1", "2");
		drive("p1", "v1", 20, "0", "1", "2");
		drive("p2", "v1", 30, "0", "1", "2"); // other driver, but the toll is already paid for the vehicle
		drive("p1", "v2", 40, "3", "2");
		assertEquals(List.of(new Payment(10, "p1", -5.0, "t"), new Payment(41, "p1", -5.0, "t")), this.payments);
	}

	@Test
	void testAreaToll_timeWithoutTollDoesNotCountAsPayment() {
		CostScheme costScheme = this.schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(0, 12, 0.0);
		costScheme.createAndAddCost(12, 100, 5.0);
		addLinkGroup(addTollScheme("t", "area"), "0", "1", "2").addCostRef(null, costScheme, 1.0);
		startCalculator();
		drive("p", "p", 10, "0", "1", "2");
		assertEquals(List.of(new Payment(12, "p", -5.0, "t")), this.payments);
	}

	@Test
	void testAreaToll_reset() {
		addLinkGroup(addTollScheme("t", "area"), "1").addCostRef(null, cost("c", 5.0), 1.0);
		startCalculator();
		drive("p", "p", 10, "0", "1");
		this.events.resetHandlers(1);
		drive("p", "p", 10, "0", "1");
		assertEquals(2, this.payments.size());
	}

	@Test
	void testMultipleTollSchemes() {
		addLinkGroup(addTollScheme("area1", "area"), "1", "2").addCostRef(null, cost("c1", 5.0), 1.0);
		addLinkGroup(addTollScheme("area2", "area"), "3", "4").addCostRef(null, cost("c2", 7.0), 1.0);
		addLinkGroup(addTollScheme("bridge", "link"), "2").addCostRef(null, cost("c3", 1.5), 1.0); // within area1
		startCalculator();
		drive("p", "p", 10, "0", "1", "2", "3", "4");
		assertEquals(List.of(
			new Payment(11, "p", -5.0, "area1"),
			new Payment(12, "p", -1.5, "bridge"),
			new Payment(13, "p", -7.0, "area2")), this.payments);
	}

	@Test
	void testLinkGroupsAndTime() {
		CostScheme costScheme = this.schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(0, 20, 2.0);
		costScheme.createAndAddCost(20, 30, 4.0);
		TollScheme tollScheme = addTollScheme("t", "link");
		addLinkGroup(tollScheme, "1").addCostRef(null, costScheme, 1.0);
		addLinkGroup(tollScheme, "2").addCostRef(null, costScheme, 0.5);
		startCalculator();
		drive("p", "p", 10, "0", "1", "2");
		drive("p", "p", 19, "0", "1", "2"); // the end time is exclusive
		drive("p", "p", 40, "0", "1", "2"); // no toll at this time
		assertEquals(List.of(
			new Payment(11, "p", -2.0, "t"), new Payment(12, "p", -1.0, "t"),
			new Payment(20, "p", -4.0, "t"), new Payment(21, "p", -2.0, "t")), this.payments);
	}

	@Test
	void testVehicleTypes() {
		addVehicle("car1", "car");
		addVehicle("truck1", "truck");
		addVehicle("bus1", "bus");

		CostScheme costScheme = cost("c", 2.0);
		LinkGroup withDefault = addLinkGroup(addTollScheme("t1", "link"), "1");
		withDefault.addCostRef(id("truck"), costScheme, 3.0);
		withDefault.addCostRef(id("bus"), costScheme, 0.0);
		withDefault.addCostRef(null, costScheme, 1.0);
		addLinkGroup(addTollScheme("t2", "link"), "2").addCostRef(id("truck"), costScheme, 1.0); // free for everyone else
		startCalculator();

		drive("p1", "car1", 10, "0", "1", "2");
		drive("p2", "truck1", 20, "0", "1", "2");
		drive("p3", "bus1", 30, "0", "1", "2");
		assertEquals(List.of(
			new Payment(11, "p1", -2.0, "t1"),
			new Payment(21, "p2", -6.0, "t1"), new Payment(22, "p2", -2.0, "t2")), this.payments);
	}

	/** Custom schemes can depend on the person, and on links they do not list as tolled. */
	@Test
	void testCustomScheme() {
		TollScheme base = addTollScheme("t", "link");
		addLinkGroup(base, "1", "2").addCostRef(null, cost("c", 2.0), 1.0);
		addPersons();
		RoadPricingScheme custom = new RoadPricingSchemeUsingTollFactor(base,
			(personId, vehicleId, linkId, time) -> personId.toString().equals("p1") ? 3.0 : 0.0);
		new RoadPricingTollCalculator(this.scenario, RoadPricingUtils.asTollCosts(custom), this.events);
		drive("p1", "v1", 10, "0", "1", "3");
		drive("p2", "v2", 20, "0", "1", "3");
		assertEquals(List.of(new Payment(11, "p1", -6.0, "t")), this.payments);
	}

	@Test
	void testTollAvoidance() {
		addLinkGroup(addTollScheme("t", "link"), "1").addCostRef(null, cost("c", 2.0), 1.0);
		addPersons();
		this.scenario.getPopulation().getPersons().get(Id.createPersonId("p1")).getAttributes()
			.putAttribute(RoadPricingSchemeWithTollAvoidance.ATTR_AVOIDANCE, true);
		new RoadPricingTollCalculator(this.scenario, new RoadPricingSchemeWithTollAvoidance(new SchemeTollCosts(this.schemes)), this.events);
		drive("p1", "v1", 10, "0", "1", "3");
		drive("p2", "v2", 20, "0", "1", "3");
		drive("unknown", "v3", 30, "0", "1", "3");
		assertEquals(List.of(new Payment(21, "p2", -2.0, "t"), new Payment(31, "unknown", -2.0, "t")), this.payments);
	}

	private void addPersons() {
		for (String id : List.of("p1", "p2")) {
			this.scenario.getPopulation().addPerson(this.scenario.getPopulation().getFactory().createPerson(Id.createPersonId(id)));
		}
	}

	@Test
	void testStatistics() {
		addLinkGroup(addTollScheme("area", "area"), "1", "2").addCostRef(null, cost("c1", 5.0), 1.0);
		addLinkGroup(addTollScheme("bridge", "link"), "2").addCostRef(null, cost("c2", 1.5), 1.0);
		RoadPricingTollCalculator calculator = startCalculator();
		drive("p1", "v1", 10, "0", "1", "2", "3"); // 200m on tolled links
		drive("p1", "v1", 20, "3", "4"); // no toll
		drive("p2", "v2", 30, "1", "2"); // 100m

		assertEquals(10.0, calculator.getTotalToll("area"));
		assertEquals(3.0, calculator.getTotalToll("bridge"));
		assertEquals(13.0, calculator.getTotalToll());
		assertEquals(2, calculator.getNumberOfPayers("bridge"));
		assertEquals(2, calculator.getNumberOfPayers());
		assertEquals(150.0, calculator.getAverageTolledDistance());
	}

	@Test
	void testTransitVehiclesAreExemptByDefault() {
		addTransitVehicleAndTolls();
		RoadPricingTollCalculator calculator = startCalculator();
		drive("busDriver", "bus1", 10, "0", "1", "2");
		drive("p", "p", 20, "0", "1", "2");
		assertEquals(List.of(new Payment(21, "p", -5.0, "area"), new Payment(22, "p", -1.5, "bridge")), this.payments);
		assertEquals(1, calculator.getNumberOfPayers());
		assertEquals(200.0, calculator.getAverageTolledDistance());
	}

	@Test
	void testTransitVehiclesPayIfNotExempt() {
		addTransitVehicleAndTolls();
		ConfigUtils.addOrGetModule(this.scenario.getConfig(), RoadPricingConfigGroup.class).setExemptTransitVehiclesFromTolls(false);
		startCalculator();
		drive("busDriver", "bus1", 10, "0", "1", "2");
		assertEquals(List.of(new Payment(11, "busDriver", -5.0, "area"), new Payment(12, "busDriver", -1.5, "bridge")), this.payments);
	}

	private void addTransitVehicleAndTolls() {
		VehicleType busType = VehicleUtils.createVehicleType(id("bus"), TransportMode.pt);
		this.scenario.getTransitVehicles().addVehicleType(busType);
		this.scenario.getTransitVehicles().addVehicle(VehicleUtils.createVehicle(Id.createVehicleId("bus1"), busType));
		addLinkGroup(addTollScheme("area", "area"), "1", "2").addCostRef(null, cost("c1", 5.0), 1.0);
		addLinkGroup(addTollScheme("bridge", "link"), "2").addCostRef(null, cost("c2", 1.5), 1.0);
	}

	@Test
	void testUnknownVehicle() {
		LinkGroup linkGroup = addLinkGroup(addTollScheme("t1", "link"), "1");
		linkGroup.addCostRef(id("truck"), cost("c1", 2.0), 1.0);
		linkGroup.addCostRef(null, cost("c2", 1.0), 1.0);
		addLinkGroup(addTollScheme("t2", "link"), "1").addCostRef(id("truck"), cost("c3", 2.0), 1.0);
		startCalculator();
		drive("p", "v", 10, "0", "1");
		assertEquals(List.of(new Payment(11, "p", -1.0, "t1")), this.payments); // only the default costs
	}

	@Test
	void testUnsupportedTollType() {
		addTollScheme("t", "experimental");
		assertThrows(IllegalArgumentException.class, this::startCalculator);
	}

	private RoadPricingTollCalculator startCalculator() {
		return new RoadPricingTollCalculator(this.scenario, new SchemeTollCosts(this.schemes), this.events);
	}

	private TollScheme addTollScheme(String id, String type) {
		return this.schemes.createAndAddTollScheme(id, type);
	}

	private static LinkGroup addLinkGroup(TollScheme tollScheme, String... linkIds) {
		LinkGroup linkGroup = tollScheme.createAndAddLinkGroup();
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

	private static Id<VehicleType> id(String vehicleType) {
		return Id.create(vehicleType, VehicleType.class);
	}

	private void addVehicle(String vehicleId, String typeId) {
		VehicleType type = VehicleUtils.createVehicleType(id(typeId), TransportMode.car);
		this.scenario.getVehicles().addVehicleType(type);
		this.scenario.getVehicles().addVehicle(VehicleUtils.createVehicle(Id.createVehicleId(vehicleId), type));
	}

	/** Departs on the first link, enters another link every second, and arrives on the last link. */
	private void drive(String person, String vehicle, double time, String... linkIds) {
		Id<Person> personId = Id.createPersonId(person);
		Id<Vehicle> vehicleId = Id.createVehicleId(vehicle);
		this.events.processEvent(new VehicleEntersTrafficEvent(time, personId, Id.createLinkId(linkIds[0]), vehicleId, TransportMode.car, 1.0));
		for (int i = 1; i < linkIds.length; i++) {
			this.events.processEvent(new LinkEnterEvent(time + i, vehicleId, Id.createLinkId(linkIds[i])));
		}
		Id<Link> lastLinkId = Id.createLinkId(linkIds[linkIds.length - 1]);
		this.events.processEvent(new VehicleLeavesTrafficEvent(time + linkIds.length, personId, lastLinkId, vehicleId, TransportMode.car, 1.0));
		this.events.processEvent(new PersonArrivalEvent(time + linkIds.length, personId, lastLinkId, TransportMode.car));
	}

	private static List<Payment> collectPayments(EventsManager events) {
		List<Payment> payments = new ArrayList<>();
		events.addHandler((PersonMoneyEventHandler) event ->
			payments.add(new Payment(event.getTime(), event.getPersonId().toString(), event.getAmount(), event.getTransactionPartner())));
		return payments;
	}
}
