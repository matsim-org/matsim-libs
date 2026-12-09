package org.matsim.dsim;

import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.drt.routing.DrtRoute;
import org.matsim.contrib.drt.routing.DrtRouteFactory;
import org.matsim.contrib.drt.run.DrtConfigs;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.drt.run.MultiModeDrtModule;
import org.matsim.contrib.dvrp.run.DvrpConfigGroup;
import org.matsim.contrib.dvrp.run.DvrpModule;
import org.matsim.contrib.dvrp.run.DvrpQSimComponents;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.vis.otfvis.OTFVisConfigGroup;

import java.net.URL;
import java.util.Collections;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class ScoringRegressionTest {

	@RegisterExtension
	public MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	public void allTeleported() {

		var config = loadConfig("equil", utils.getOutputDirectory(), "config_plans1.xml");
		config.qsim().setMainModes(Collections.emptyList());
		config.dsim().setNetworkModes(Set.of());

		var scenario = loadScenarioAndResetRoutes(config);
		var controler = new Controler(scenario);

		controler.run();

		var person = getSinglePerson(scenario);
		assertEquals(-39239.973501685585, person.getSelectedPlan().getScore(), 0.1);
	}

	@Test
	public void mainModeOnNetwork() {

		var config = loadConfig("equil", utils.getOutputDirectory(), "config_plans1.xml");
		var scenario = loadScenarioAndResetRoutes(config);
		var controler = new Controler(scenario);
		controler.run();

		var person = getSinglePerson(scenario);
		assertEquals(-39240.03597080516, person.getSelectedPlan().getScore(), 0.1);
	}

	@Test
	public void ptTrip() {

		var config = loadConfig("pt-simple-lineswitch", utils.getOutputDirectory());
		var scenario = ScenarioUtils.loadScenario(config);
		var controler = new Controler(scenario);
		controler.run();

		var person = getSinglePerson(scenario);
		assertEquals(-57.284102507736776, person.getSelectedPlan().getScore(), 0.1);

	}

	@Test
	public void ptPassengerStuckInVehicle() {

		var config = loadConfig("pt-simple-lineswitch", utils.getOutputDirectory());
		config.dsim().setEndTime(18360); // 05:06:00 — person is inside gelb vehicle (departs 05:05:30, arrives 05:07:00)
		config.controller().setLastIteration(0);

		var scenario = ScenarioUtils.loadScenario(config);
		var controler = new Controler(scenario);
		controler.run();

		var person = getSinglePerson(scenario);
		assertEquals(-458.17971696338276, person.getSelectedPlan().getScore(), 0.1);
	}

	@Test
	public void ptPassengerStuckWaitingAtStop() {

		var config = loadConfig("pt-simple-lineswitch", utils.getOutputDirectory());
		config.dsim().setEndTime(18200); // 05:03:20 — person has departed home but gelb bus has not yet reached stop 293
		config.controller().setLastIteration(0);

		var scenario = ScenarioUtils.loadScenario(config);
		var controler = new Controler(scenario);
		controler.run();

		var person = getSinglePerson(scenario);
		assertEquals(-458.17971696338276, person.getSelectedPlan().getScore(), 0.1);
	}

	@Test
	public void ptVehicleStuckAtNonBlockingStop() {

		// Stops in pt-simple-lineswitch have no isBlocking attribute, so they default to false (non-blocking).
		// The gelb bus arrives at stop 293 around 05:05:30 (18330 s). Without a configured boarding time the dwell
		// is only ~1 s, which is too short to be caught by endTime. Setting accessTime=60 s extends the dwell to
		// ~60 s so the bus reliably stays in activeStops when the sim ends at 18360.
		var config = loadConfig("pt-simple-lineswitch", utils.getOutputDirectory());
		config.dsim().setEndTime(18360);
		config.controller().setLastIteration(0);

		var scenario = ScenarioUtils.loadScenario(config);
		scenario.getTransitVehicles().getVehicleTypes().values()
			.forEach(vt -> VehicleUtils.setAccessTime(vt, 60.0));

		var controler = new Controler(scenario);
		controler.run();

		var person = getSinglePerson(scenario);
		assertEquals(-458.17971696338276, person.getSelectedPlan().getScore(), 0.1);
	}

	@Test
	public void carVehicleStuckInDefaultWait2Link() {

		var config = loadConfig("equil", utils.getOutputDirectory(), "config_plans1.xml");
		config.dsim().setEndTime(29410.0); // 06:00:10 — car vehicle blocked from entering network
		config.controller().setLastIteration(0);

		var scenario = loadScenarioAndResetRoutes(config);
		scenario.getNetwork().getLinks().values()
			.forEach(l -> l.setCapacity(-1)); // near-zero flow capacity traps vehicle in DefaultWait2Link

		var controler = new Controler(scenario);
		controler.run();

		var person = getSinglePerson(scenario);
		assertEquals(-409.9065970003161, person.getSelectedPlan().getScore(), 0.1);
	}

	@Test
	public void drtTrip() {

		var config = loadConfig("dvrp-grid", utils.getOutputDirectory(), "one_shared_taxi_config.xml");
		config.routing().setAccessEgressType(RoutingConfigGroup.AccessEgressType.accessEgressModeToLink);
		MultiModeDrtConfigGroup multiModeDrtConfig = ConfigUtils.addOrGetModule(config, MultiModeDrtConfigGroup.class);
		ConfigUtils.addOrGetModule(config, DvrpConfigGroup.class);
		DrtConfigs.adjustMultiModeDrtConfig(multiModeDrtConfig, config.scoring(), config.routing());
		ConfigUtils.addOrGetModule(config, OTFVisConfigGroup.class);

		var scenario = ScenarioUtils.loadScenario(config);
		scenario.getPopulation()
			.getFactory()
			.getRouteFactories()
			.setRouteFactory(DrtRoute.class, new DrtRouteFactory());

		var controler = new Controler(scenario);
		controler.addOverridingModule(new DvrpModule());
		controler.addOverridingModule(new MultiModeDrtModule());
		controler.configureQSimComponents(DvrpQSimComponents.activateAllModes(multiModeDrtConfig));
		controler.run();

		// use score of arbitrary agents and check
		var passenger0 = scenario.getPopulation().getPersons().get(Id.createPersonId("passenger_0"));
		var passenger3 = scenario.getPopulation().getPersons().get(Id.createPersonId("passenger_3"));
		var passenger7 = scenario.getPopulation().getPersons().get(Id.createPersonId("passenger_7"));
		var passenger9 = scenario.getPopulation().getPersons().get(Id.createPersonId("passenger_9"));

		assertEquals(142.98162641050342, passenger0.getSelectedPlan().getScore(), 0.1);
		assertEquals(141.87772945925198, passenger3.getSelectedPlan().getScore(), 0.1);
		assertEquals(141.88456449027356, passenger7.getSelectedPlan().getScore(), 0.1);
		assertEquals(141.8190076482263, passenger9.getSelectedPlan().getScore(), 0.1);
	}

	/**
	 * Disable test, as results were wrong before implemented the feature we were checking the regression for. QSim and Dsim still produce different
	 * results as travel times are slightly different between both implementations.
	 */
	@Disabled
	@Test
	public void kelheim() {
		var scenarioUrl = ExamplesUtils.getTestScenarioURL("kelheim");
		var configPath = getConfigPath(scenarioUrl, "config.xml");

		var config2 = ConfigUtils.loadConfig(configPath);
		config2.controller().setOutputDirectory(utils.getOutputDirectory());
		config2.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.overwriteExistingFiles);
		config2.controller().setLastIteration(0);
		config2.controller().setWritePlansInterval(1);
		config2.controller().setMobsim("qsim");
		config2.qsim().setStartTime(0);
		config2.qsim().setEndTime(24 * 3600);
		Activities.addScoringParams(config2);

		var scenario2 = ScenarioUtils.loadScenario(config2);
		// Need to prepare network for freight
		var carandfreight2 = Set.of(TransportMode.car, "freight", TransportMode.ride);
		scenario2.getNetwork().getLinks().values().parallelStream()
			.filter(l -> l.getAllowedModes().contains(TransportMode.car))
			.forEach(l -> l.setAllowedModes(carandfreight2));

		var controler2 = new Controler(scenario2);
		controler2.run();

		//		var comparisonPopulation = scenario2.getPopulation();//PopulationUtils.readPopulation(utils.getInputDirectory() + "expected_experienced_plans.xml.gz");
		//		for (var person : scenario.getPopulation().getPersons().values()) {
		//			var ep = comparisonPopulation.getPersons().get(person.getId());
		//			assertEquals(ep.getSelectedPlan().getScore(), person.getSelectedPlan().getScore(), 10, "Person " + person.getId() + " has different score");
		//		}
	}

	private static @NonNull Config loadConfig(String scenarioName, String outputDir, String... configFile) {
		var scenarioUrl = ExamplesUtils.getTestScenarioURL(scenarioName);
		var configPath = getConfigPath(scenarioUrl, configFile);

		var config = ConfigUtils.loadConfig(configPath);
		config.controller().setLastIteration(2);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setOutputDirectory(outputDir);
		config.controller().setMobsim("dsim");
		config.controller().getSnapshotFormat().clear();

		config.dsim().setThreads(2);

		var walkModeParam = new ScoringConfigGroup.ModeParams("walk")
			.setConstant(0)
			.setMarginalUtilityOfDistance(-1);
		config.scoring().addDefaultModeParams(walkModeParam);
		return config;
	}

	private static @NonNull String getConfigPath(URL scenarioUrl, String... configFile) {

		assert configFile.length < 2 : "Only one config file is supported";

		var fileName = configFile.length == 0 ? "config.xml" : configFile[0];
		return scenarioUrl.toString() + fileName;
	}

	private static @NonNull Scenario loadScenarioAndResetRoutes(Config config) {
		var scenario = ScenarioUtils.loadScenario(config);
		for (Person person : scenario.getPopulation().getPersons().values()) {
			PopulationUtils.resetRoutes(person.getSelectedPlan());
		}
		return scenario;
	}

	private static @NonNull Person getSinglePerson(Scenario scenario) {
		var size = scenario.getPopulation().getPersons().size();
		assertEquals(1, size, "Expected scenario with one Person, but has: " + size);
		return scenario.getPopulation().getPersons().values().iterator().next();
	}
}
