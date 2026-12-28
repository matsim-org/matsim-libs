package org.matsim.contrib.roadpricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.PersonMoneyEvent;
import org.matsim.api.core.v01.events.handler.PersonMoneyEventHandler;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PopulationFactory;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.config.groups.ReplanningConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scenario.MutableScenario;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

/** Runs full simulations with toll files in the format <code>roadpricing_v2.dtd</code>. */
public class RoadPricingModuleTest {

	private static final String PREFER_LOCAL_DTDS = "matsim.preferLocalDtds";
	private static String originalPreferLocalDtds;

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	@BeforeAll
	static void useLocalDtd() {
		originalPreferLocalDtds = System.getProperty(PREFER_LOCAL_DTDS);
		System.setProperty(PREFER_LOCAL_DTDS, "true");
	}

	@AfterAll
	static void restoreDtdSetting() {
		if (originalPreferLocalDtds == null) {
			System.clearProperty(PREFER_LOCAL_DTDS);
		} else {
			System.setProperty(PREFER_LOCAL_DTDS, originalPreferLocalDtds);
		}
	}

	/** Runs multiple iterations with re-routing, the results must be the same with both file formats. */
	@Test
	void testSameResultsAsV1() {
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		CostScheme costScheme = schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(6 * 3600, 10 * 3600, 0.00020);
		costScheme.createAndAddCost(10 * 3600, 15 * 3600, 0.00010);
		costScheme.createAndAddCost(15 * 3600, 19 * 3600, 0.00020);
		addTollScheme(schemes, "t", "distance", "6", "15").addCostRef(null, costScheme, 1.0);

		Map<String, Double> scoresWithoutToll = runEquil("base", null);
		Map<String, Double> scoresV1 = runEquil("v1", "distanceToll.xml");
		Map<String, Double> scoresV2 = runEquil("v2", write(schemes));

		assertEquals(100, scoresV2.size());
		assertNotEquals(scoresWithoutToll, scoresV1);
		assertEquals(scoresV1, scoresV2);
	}

	private Map<String, Double> runEquil(String name, String tollFile) {
		Config config = this.utils.loadConfig(IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("equil-extended"), "config.xml"));
		config.plans().setInputFile("plans100.xml");
		config.controller().setLastIteration(3);
		config.controller().setCreateGraphs(false);
		config.controller().setOutputDirectory(this.utils.getOutputDirectory() + name);
		config.routing().setRoutingRandomness(0.0);
		config.routing().setAccessEgressConsistencyCheck(RoutingConfigGroup.AccessEgressConsistencyCheck.disable);
		config.scoring().addModeParams(new ScoringConfigGroup.ModeParams(TransportMode.walk));
		Controler controler = new Controler(config);
		if (tollFile != null) {
			ConfigUtils.addOrGetModule(config, RoadPricingConfigGroup.class).setTollLinksFile(tollFile);
			controler.addOverridingModule(new RoadPricingModule());
		}
		controler.run();
		Map<String, Double> scores = new TreeMap<>();
		controler.getScenario().getPopulation().getPersons().forEach((id, person) -> scores.put(id.toString(), person.getSelectedPlan().getScore()));
		return scores;
	}

	/** Cars and trucks pay different tolls, and therefore use different routes. */
	@Test
	void testVehicleTypesAndMultipleTollSchemes() {
		RoadPricingSchemes schemes = createSchemesForVehicleTypes();
		MutableScenario scenario = createScenarioWithVehicleTypes();
		ConfigUtils.addOrGetModule(scenario.getConfig(), RoadPricingConfigGroup.class).setTollLinksFile(write(schemes));

		assertVehicleTypeResults(scenario, new RoadPricingModule());

		// the schemes are part of the output
		RoadPricingSchemes output = new RoadPricingSchemes();
		new RoadPricingReaderXMLv2(output).readFile(scenario.getConfig().controller().getOutputDirectory() + "/output_toll.xml.gz");
		assertEquals(Set.of("tunnel", "highway"), output.getTollSchemes().keySet());
	}

	@Test
	void testSchemesFromCode() {
		assertVehicleTypeResults(createScenarioWithVehicleTypes(), new RoadPricingModule(createSchemesForVehicleTypes()));
	}

	private static void assertVehicleTypeResults(MutableScenario scenario, RoadPricingModule module) {
		List<String> payments = runAndCollectPayments(scenario, module);
		assertEquals("2 5 6", getRoute(scenario, TransportMode.car));
		assertEquals("2 3 4 6", getRoute(scenario, TransportMode.truck));
		assertEquals(List.of("car tunnel -0.001", "car highway -0.1", "truck highway -0.2"), payments.stream().sorted((a, b) -> {
			// both drive at the same time, so sort by person only
			return a.substring(0, 3).compareTo(b.substring(0, 3));
		}).toList());
	}

	/** @return the payments of the last iteration */
	private static List<String> runAndCollectPayments(MutableScenario scenario, RoadPricingModule module) {
		List<String> payments = new ArrayList<>();
		Controler controler = new Controler(scenario);
		controler.addOverridingModule(module);
		controler.getEvents().addHandler(new PersonMoneyEventHandler() {
			@Override
			public void handleEvent(PersonMoneyEvent event) {
				payments.add(RoadPricingModuleTest.toString(event));
			}

			@Override
			public void reset(int iteration) {
				payments.clear();
			}
		});
		controler.run();
		return payments;
	}

	private static RoadPricingSchemes createSchemesForVehicleTypes() {
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		CostScheme tunnelCosts = schemes.createAndAddCostScheme("tunnel-costs");
		tunnelCosts.createAndAddCost(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 0.001);
		CostScheme highwayCosts = schemes.createAndAddCostScheme("highway-costs");
		highwayCosts.createAndAddCost(0, 24 * 3600, 0.001);

		LinkGroup tunnel = addTollScheme(schemes, "tunnel", "link", "5");
		tunnel.addCostRef(null, tunnelCosts, 1.0);
		tunnel.addCostRef(Id.create(TransportMode.truck, VehicleType.class), tunnelCosts, 1000.0);
		LinkGroup highway = addTollScheme(schemes, "highway", "distance", "6");
		highway.addCostRef(null, highwayCosts, 1.0);
		highway.addCostRef(Id.create(TransportMode.truck, VehicleType.class), highwayCosts, 2.0);
		return schemes;
	}

	private MutableScenario createScenarioWithVehicleTypes() {
		Set<String> modes = Set.of(TransportMode.car, TransportMode.truck);
		Config config = this.utils.createConfig();
		config.controller().setOutputDirectory(this.utils.getOutputDirectory() + "run");
		config.controller().setLastIteration(0);
		config.controller().setCreateGraphsInterval(0);
		config.controller().setDumpDataAtEnd(false);
		config.routing().setNetworkModes(modes);
		config.routing().setNetworkRouteConsistencyCheck(RoutingConfigGroup.NetworkRouteConsistencyCheck.disable); // the network is not a loop
		config.routing().setRoutingRandomness(0.0);
		config.qsim().setMainModes(modes);
		config.qsim().setVehiclesSource(QSimConfigGroup.VehiclesSource.modeVehicleTypesFromVehiclesData);
		config.travelTimeCalculator().setAnalyzedModes(modes);
		config.scoring().addModeParams(new ScoringConfigGroup.ModeParams(TransportMode.truck));
		config.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams("h").setTypicalDuration(12 * 3600));
		config.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams("w").setTypicalDuration(8 * 3600));

		MutableScenario scenario = (MutableScenario) ScenarioUtils.createScenario(config);
		RoadPricingTestUtils.createNetwork2(scenario);
		scenario.getNetwork().getLinks().values().forEach(link -> link.setAllowedModes(modes));
		PopulationFactory factory = scenario.getPopulation().getFactory();
		for (String mode : modes) {
			scenario.getVehicles().addVehicleType(VehicleUtils.createVehicleType(Id.create(mode, VehicleType.class), mode));

			Person person = factory.createPerson(Id.createPersonId(mode));
			Plan plan = factory.createPlan();
			Activity home = factory.createActivityFromLinkId("h", Id.createLinkId("1"));
			home.setCoord(scenario.getNetwork().getLinks().get(home.getLinkId()).getCoord());
			home.setEndTime(7 * 3600);
			plan.addActivity(home);
			plan.addLeg(factory.createLeg(mode));
			Activity work = factory.createActivityFromLinkId("w", Id.createLinkId("7"));
			work.setCoord(scenario.getNetwork().getLinks().get(work.getLinkId()).getCoord());
			plan.addActivity(work);
			person.addPlan(plan);
			scenario.getPopulation().addPerson(person);
		}
		return scenario;
	}

	/** Agents pay an area toll if this is cheaper than the detour, for all network modes and in combination with other tolls. */
	@Test
	void testAreaToll() {
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		CostScheme costScheme = schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(0, 24 * 3600, 0.001);
		LinkGroup zone = addTollScheme(schemes, "zone", "area", "5");
		zone.addCostRef(null, costScheme, 1.0);
		zone.addCostRef(Id.create(TransportMode.truck, VehicleType.class), costScheme, 1000.0);
		addTollScheme(schemes, "highway", "link", "6").addCostRef(null, costScheme, 1.0);

		// the initial routes avoid the area
		MutableScenario scenario = createScenarioWithVehicleTypes();
		List<String> payments = runAndCollectPayments(scenario, new RoadPricingModule(schemes));
		assertEquals("2 3 4 6", getRoute(scenario, TransportMode.car));
		assertEquals("2 3 4 6", getRoute(scenario, TransportMode.truck));
		assertEquals(List.of("car highway -0.001", "truck highway -0.001"), payments.stream().sorted().toList());

		// with the strategy, it is cheaper for the car to pay the toll, but not for the truck
		scenario = createScenarioWithVehicleTypes();
		scenario.getConfig().controller().setOutputDirectory(this.utils.getOutputDirectory() + "run2");
		scenario.getConfig().controller().setLastIteration(1);
		scenario.getConfig().replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings().setStrategyName("ReRouteAreaToll").setWeight(1.0));
		payments = runAndCollectPayments(scenario, new RoadPricingModule(schemes));
		assertEquals("2 5 6", getRoute(scenario, TransportMode.car));
		assertEquals("2 3 4 6", getRoute(scenario, TransportMode.truck));
		assertEquals(List.of("car highway -0.001", "car zone -0.001", "truck highway -0.001"), payments.stream().sorted().toList());
	}

	/** Custom toll costs are used for the payment and the routing. */
	@Test
	void testCustomTollCosts() {
		MutableScenario scenario = createScenarioWithVehicleTypes();
		RoadPricingSchemes schemes = RoadPricingUtils.addOrGetRoadPricingSchemes(scenario);
		CostScheme costScheme = schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(0, 24 * 3600, 0.001);
		addTollScheme(schemes, "t", "link", "5", "6").addCostRef(null, costScheme, 1.0);
		TollCosts base = RoadPricingUtils.getTollCosts(scenario);
		RoadPricingUtils.setTollCosts(scenario, (link, time, driver, vehicle) ->
			// the toll on link 5 is prohibitive for trucks
			base.getTolls(link, time, driver, vehicle).stream()
				.map(toll -> toll.multipliedBy(!vehicle.getType().getId().toString().equals("truck") ? 0.0 : link.getId().toString().equals("5") ? 1e6 : 2.0))
				.toList());

		assertEquals(List.of("truck t -0.002"), runAndCollectPayments(scenario, new RoadPricingModule()));
		assertEquals("2 5 6", getRoute(scenario, TransportMode.car));
		assertEquals("2 3 4 6", getRoute(scenario, TransportMode.truck));

		RoadPricingSchemes output = new RoadPricingSchemes();
		new MatsimRoadPricingReader(output).readFile(scenario.getConfig().controller().getOutputDirectory() + "/output_toll.xml.gz");
		assertEquals(Set.of("t"), output.getTollSchemes().keySet());
	}

	/** Custom toll costs do not require any schemes or files. */
	@Test
	void testCustomTollCostsWithoutSchemes() {
		MutableScenario scenario = createScenarioWithVehicleTypes();
		RoadPricingUtils.setTollCosts(scenario, (link, time, driver, vehicle) ->
			link.getId().toString().equals("6") ? List.of(new TollCosts.Toll("custom", 0.001, false)) : List.of());
		assertEquals(List.of("car custom -0.001", "truck custom -0.001"),
			runAndCollectPayments(scenario, new RoadPricingModule()).stream().sorted().toList());
	}

	/** Multiple schemes that are already part of the scenario do not have to be passed to the module. */
	@Test
	void testMultipleSchemesInScenario() {
		MutableScenario scenario = createScenarioWithVehicleTypes();
		new MatsimRoadPricingReader(RoadPricingUtils.addOrGetRoadPricingSchemes(scenario)).readFile(write(createSchemesForVehicleTypes()));
		assertVehicleTypeResults(scenario, new RoadPricingModule());
	}

	/** Schemes of the scenario must not be ignored silently if others are passed to the module. */
	@Test
	void testConflictingSchemes() {
		RoadPricingSchemes other = createSchemesForVehicleTypes();
		RoadPricingScheme otherTunnel = other.getTollSchemes().get("tunnel");

		// no conflict: the scenario has no toll schemes, or the same ones
		MutableScenario scenario = createScenarioWithVehicleTypes();
		assertSame(other, getSchemesOfModule(scenario, new RoadPricingModule(other)));
		RoadPricingSchemes schemes = RoadPricingUtils.addOrGetRoadPricingSchemes(scenario);
		assertSame(other, getSchemesOfModule(scenario, new RoadPricingModule(other)));
		CostScheme costScheme = schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(0, 24 * 3600, 0.001);
		addTollScheme(schemes, "tunnel", "link", "5").addCostRef(null, costScheme, 1.0);
		RoadPricingScheme tunnel = schemes.getTollSchemes().get("tunnel");
		RoadPricingScheme customTunnel = new RoadPricingSchemeUsingTollFactor(tunnel, (personId, vehicleId, linkId, time) -> 2.0);
		assertSame(schemes, getSchemesOfModule(scenario, new RoadPricingModule(schemes)));
		assertSame(schemes, getSchemesOfModule(scenario, new RoadPricingModule(tunnel)));
		getSchemesOfModule(scenario, new RoadPricingModule(customTunnel)); // based on the scheme of the scenario

		// different schemes, even if they have the same name
		assertConflict("tunnel", scenario, new RoadPricingModule(other));
		assertConflict("tunnel", scenario, new RoadPricingModule(otherTunnel));

		// custom toll costs are part of the scenario
		RoadPricingUtils.setTollCosts(scenario, (link, time, driver, vehicle) -> List.of());
		assertSame(schemes, getSchemesOfModule(scenario, new RoadPricingModule(schemes)));
		assertConflict("tunnel", scenario, new RoadPricingModule(tunnel));
		scenario.removeScenarioElement("tollCosts");

		// only one of the schemes of the scenario is passed to the module
		addTollScheme(schemes, "highway", "link", "6").addCostRef(null, costScheme, 1.0);
		assertSame(schemes, getSchemesOfModule(scenario, new RoadPricingModule(schemes)));
		assertConflict("highway", scenario, new RoadPricingModule(tunnel));
		assertConflict("highway", scenario, new RoadPricingModule(customTunnel));
	}

	private static void assertConflict(String ignoredScheme, MutableScenario scenario, RoadPricingModule module) {
		// Guice wraps the exception, but includes its message
		RuntimeException e = assertThrows(RuntimeException.class, () -> getSchemesOfModule(scenario, module));
		assertTrue(e.getMessage().contains("The tolls of the scenario would be ignored") && e.getMessage().contains(ignoredScheme), e.getMessage());
	}

	private static RoadPricingSchemes getSchemesOfModule(MutableScenario scenario, RoadPricingModule module) {
		scenario.getConfig().controller().setOverwriteFileSetting(OverwriteFileSetting.deleteDirectoryIfExists);
		Controler controler = new Controler(scenario);
		controler.addOverridingModule(module);
		return controler.getInjector().getInstance(RoadPricingSchemes.class);
	}

	/** Code that only supports a single scheme must not silently ignore the others. */
	@Test
	void testFindSingleScheme() {
		MutableScenario scenario = createScenarioWithVehicleTypes();
		assertTrue(RoadPricingUtils.findRoadPricingScheme(scenario).isEmpty());
		RoadPricingSchemes schemes = RoadPricingUtils.addOrGetRoadPricingSchemes(scenario);
		assertTrue(RoadPricingUtils.findRoadPricingScheme(scenario).isEmpty());
		assertThrows(IllegalStateException.class, () -> RoadPricingUtils.getRoadPricingScheme(scenario));

		RoadPricingScheme first = schemes.createAndAddTollScheme("a", "link");
		assertSame(first, RoadPricingUtils.getRoadPricingScheme(scenario));
		schemes.createAndAddTollScheme("b", "link");
		assertThrows(IllegalStateException.class, () -> RoadPricingUtils.getRoadPricingScheme(scenario));

		scenario.addScenarioElement(RoadPricingScheme.ELEMENT_NAME, first);
		assertThrows(IllegalStateException.class, () -> RoadPricingUtils.addOrGetRoadPricingSchemes(scenario));
	}

	private String write(RoadPricingSchemes schemes) {
		String filename = new File(this.utils.getOutputDirectory(), "toll_v2.xml").getAbsolutePath();
		new RoadPricingWriterXMLv2(schemes).writeFile(filename);
		return filename;
	}

	private static LinkGroup addTollScheme(RoadPricingSchemes schemes, String id, String type, String... linkIds) {
		LinkGroup linkGroup = schemes.createAndAddTollScheme(id, type).createAndAddLinkGroup();
		for (String linkId : linkIds) {
			linkGroup.addLink(Id.createLinkId(linkId));
		}
		return linkGroup;
	}

	private static String toString(PersonMoneyEvent event) {
		return event.getPersonId() + " " + event.getTransactionPartner() + " " + event.getAmount();
	}

	private static String getRoute(MutableScenario scenario, String mode) {
		Plan plan = scenario.getPopulation().getPersons().get(Id.createPersonId(mode)).getSelectedPlan();
		Leg leg = TripStructureUtils.getLegs(plan).stream().filter(l -> l.getMode().equals(mode)).findFirst().orElseThrow();
		return ((NetworkRoute) leg.getRoute()).getLinkIds().stream().map(Id::toString).collect(Collectors.joining(" "));
	}
}
