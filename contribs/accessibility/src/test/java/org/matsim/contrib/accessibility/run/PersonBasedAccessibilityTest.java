package org.matsim.contrib.accessibility.run;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.accessibility.*;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.utils.collections.Tuple;
import org.matsim.testcases.MatsimTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.matsim.contrib.accessibility.run.TinyAccessibilityTest.createTestScenario;

/**
 * Person-based accessibility: one measuring point per person, located at the person's home
 * (person attributes {@code home_x} / {@code home_y}). The result depends on the home location only;
 * other person attributes (here: age) do not (yet) influence it.
 */
public class PersonBasedAccessibilityTest {

	private static final Logger LOG = LogManager.getLogger(PersonBasedAccessibilityTest.class);

	@RegisterExtension
	private MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	void testPersonBasedAccessibilityForTeleportedWalk() throws IOException {
		final Config config = createPersonBasedConfig();
		final Scenario scenario = createTestScenario(config);

		// opportunities of the tiny scenario are at (200,0) and (200,200).
		// three persons share a home (e.g. a household): regression test for measure points with identical coordinates
		addPerson(scenario, 100, 100, "young", 10);
		addPerson(scenario, 100, 100, "middle", 30);
		addPerson(scenario, 100, 100, "old", 90);
		addPerson(scenario, 100, 200, "extra1", 30);
		addPerson(scenario, 200, 100, "extra2", 30);

		// re-use the (empty) events file of TinyAccessibilityTest, which runs on the same scenario
		final String eventsFile = utils.getPackageInputDirectory() + "TinyAccessibilityTest/output_events.xml.gz";

		AccessibilityFromEvents.Builder builder = new AccessibilityFromEvents.Builder(scenario, eventsFile);
		PersonBasedResultsComparator dataListener = new PersonBasedResultsComparator();
		builder.addDataListener(dataListener);
		builder.build().run();

		Map<String, Double> personAccMap = dataListener.getAccessibilitiesMap().entrySet()
			.stream()
			.collect(Collectors.toMap(
				entry -> entry.getKey().getFirst().getId().toString(),
				entry -> entry.getValue().get(Modes4Accessibility.teleportedWalk.name())
			));
		LOG.info("person-based accessibilities: " + personAccMap);

		// one result per person
		Assertions.assertEquals(5, personAccMap.size());
		personAccMap.values().forEach(Assertions::assertNotNull);

		// same home location -> same accessibility, regardless of age
		Assertions.assertEquals(personAccMap.get("testPerson_middle"), personAccMap.get("testPerson_young"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(personAccMap.get("testPerson_middle"), personAccMap.get("testPerson_old"), MatsimTestUtils.EPSILON);

		// home location matters: (200,100) is 100m from both opportunities, (100,100) about 141m from both
		Assertions.assertTrue(personAccMap.get("testPerson_extra2") > personAccMap.get("testPerson_middle"),
			"person living closer to the opportunities should have a higher accessibility");

		// person-based CSV output: header and one row per person, identified by person id
		Path csv;
		try (Stream<Path> files = Files.walk(Path.of(utils.getOutputDirectory()))) {
			csv = files.filter(p -> p.getFileName().toString().equals(CSVWriter.FILE_NAME)).findFirst()
				.orElseThrow(() -> new AssertionError("no " + CSVWriter.FILE_NAME + " written"));
		}
		List<String> lines = Files.readAllLines(csv);
		Assertions.assertEquals("id,time,teleportedWalk_accessibility", lines.get(0));
		Assertions.assertEquals(6, lines.size());
		Set<String> idsInCsv = lines.stream().skip(1).map(line -> line.split(",")[0]).collect(Collectors.toSet());
		Assertions.assertEquals(personAccMap.keySet(), idsInCsv);
		for (String line : lines.subList(1, lines.size())) {
			String[] fields = line.split(",");
			Assertions.assertEquals(personAccMap.get(fields[0]), Double.parseDouble(fields[2]), MatsimTestUtils.EPSILON);
		}
	}

	@Test
	void testPersonBasedWithQGisOutputFailsEarly() {
		final Config config = createPersonBasedConfig();
		final Scenario scenario = createTestScenario(config);
		addPerson(scenario, 100, 100, "a", 30);

		Controler controler = new Controler(scenario);
		AccessibilityModule module = new AccessibilityModule();
		module.setCreateQGisOutput(true);
		controler.addOverridingModule(module);

		Exception exception = Assertions.assertThrows(Exception.class, controler::run);
		Throwable cause = exception;
		while (cause != null && !(cause instanceof IllegalArgumentException)) {
			cause = cause.getCause();
		}
		Assertions.assertNotNull(cause, "expected an IllegalArgumentException, got " + exception);
		Assertions.assertTrue(cause.getMessage().contains("does not support Geoserver/QGis output"), cause.getMessage());
	}

	private Config createPersonBasedConfig() {
		final Config config = ConfigUtils.createConfig();

		final AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class);
		acg.setPersonBased(true);
		acg.setTileSize_m(100);
		List<Modes4Accessibility> accModes = List.of(Modes4Accessibility.teleportedWalk);
		for (Modes4Accessibility mode : Modes4Accessibility.values()) {
			acg.setComputingAccessibilityForMode(mode, accModes.contains(mode));
		}

		config.controller().setLastIteration(0);
		config.controller().setOutputDirectory(utils.getOutputDirectory());
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.routing().setRoutingRandomness(0.);

		double min = 0.;
		double max = 200.;
		acg.setAreaOfAccessibilityComputation(AccessibilityConfigGroup.AreaOfAccesssibilityComputation.fromPopulation);
		acg.setBoundingBoxBottom(min).setBoundingBoxTop(max).setBoundingBoxLeft(min).setBoundingBoxRight(max);
		acg.setUseParallelization(false);
		return config;
	}

	private static void addPerson(Scenario scenario, double homeX, double homeY, String personId, int age) {
		Person person = scenario.getPopulation().getFactory().createPerson(Id.createPersonId("testPerson_" + personId));
		person.getAttributes().putAttribute("home_x", homeX);
		person.getAttributes().putAttribute("home_y", homeY);
		person.getAttributes().putAttribute("age", age);
		Plan plan = scenario.getPopulation().getFactory().createPlan();
		plan.addActivity(scenario.getPopulation().getFactory().createActivityFromCoord("home", new Coord(homeX, homeY)));
		person.addPlan(plan);
		person.setSelectedPlan(plan);
		scenario.getPopulation().addPerson(person);
	}

	private static class PersonBasedResultsComparator implements PersonDataExchangeInterface {
		private final Map<Tuple<Person, Double>, Map<String, Double>> accessibilitiesMap = new HashMap<>();

		@Override
		public void setPersonAccessibilities(Person person, Double timeOfDay, String mode, double accessibility) {
			accessibilitiesMap.computeIfAbsent(new Tuple<>(person, timeOfDay), k -> new HashMap<>()).put(mode, accessibility);
		}

		Map<Tuple<Person, Double>, Map<String, Double>> getAccessibilitiesMap() {
			return accessibilitiesMap;
		}

		@Override
		public void finish() {
		}
	}
}
