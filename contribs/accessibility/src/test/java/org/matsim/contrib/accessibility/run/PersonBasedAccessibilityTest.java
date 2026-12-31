package org.matsim.contrib.accessibility.run;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.accessibility.*;
import org.matsim.contrib.drt.estimator.DrtEstimator;
import org.matsim.contrib.drt.estimator.impl.DirectTripBasedDrtEstimator;
import org.matsim.contrib.drt.estimator.impl.distribution.NoDistribution;
import org.matsim.contrib.drt.estimator.impl.trip_estimation.ConstantRideDurationEstimator;
import org.matsim.contrib.drt.estimator.impl.waiting_time_estimation.ConstantWaitingTimeEstimator;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.dvrp.run.DvrpConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.FacilitiesConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.config.groups.TasteVariationsConfigParameterSet;
import org.matsim.core.population.PersonUtils;
import org.matsim.core.scenario.MutableScenario;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.scoring.functions.IndividualPersonScoringParameters;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.utils.collections.Tuple;
import org.matsim.facilities.ActivityFacility;
import org.matsim.testcases.MatsimTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.matsim.contrib.accessibility.run.TinyAccessibilityTest.createTestScenario;

/**
 * Person-based accessibility: one measuring point per person, located at the person's home
 * (person attributes {@code home_x} / {@code home_y}). The result depends on the home location only;
 * other person attributes (here: age) do not (yet) influence it.
 * <p>
 * Runs on the scenario of {@link TinyAccessibilityTest} (opportunities at (200,0) and (200,200)) with its empty events file.
 * Persons living at the centroids of the 100m grid cells of {@link TinyAccessibilityTest} must get exactly the values
 * that test expects for those cells.
 */
public class PersonBasedAccessibilityTest {

	private static final Logger LOG = LogManager.getLogger(PersonBasedAccessibilityTest.class);

	// expected values of TinyAccessibilityTest.runFromEvents for the grid cells with centroid x=50 and x=150 (any y)
	private static final double FREESPEED_X50 = -0.017248522428805767;
	private static final double CAR_X50 = -0.017240250823867296;
	private static final double DRT_X50 = -0.2570846664396534;
	private static final double FREESPEED_X150 = 0.2758252376673665;
	private static final double CAR_X150 = 0.27582980607476704;
	private static final double DRT_X150 = 0.12528573066844936;

	private static final String FREESPEED = Modes4Accessibility.freespeed.name();
	private static final String CAR = Modes4Accessibility.car.name();
	private static final String DRT = Modes4Accessibility.estimatedDrt.name();
	private static final String WALK = Modes4Accessibility.teleportedWalk.name();

	@RegisterExtension
	private MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	void testPersonBasedAccessibilityForTeleportedWalk() throws IOException {
		final Config config = createPersonBasedConfig(Modes4Accessibility.teleportedWalk);
		final Scenario scenario = createTestScenario(config);

		// three persons share a home (e.g. a household): regression test for measure points with identical coordinates
		addPerson(scenario, 100, 100, "young", 10);
		addPerson(scenario, 100, 100, "middle", 30);
		addPerson(scenario, 100, 100, "old", 90);
		addPerson(scenario, 100, 200, "extra1", 30);
		addPerson(scenario, 200, 100, "extra2", 30);

		Map<String, Double> personAccMap = valuesForMode(runFromEvents(scenario, null), WALK);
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
		List<String> lines = readCsv();
		Assertions.assertEquals("id,time,teleportedWalk_accessibility", lines.get(0));
		Assertions.assertEquals(6, lines.size());
		Set<String> idsInCsv = lines.stream().skip(1).map(line -> line.split(",")[0]).collect(Collectors.toSet());
		Assertions.assertEquals(personAccMap.keySet(), idsInCsv);
		for (String line : lines.subList(1, lines.size())) {
			String[] fields = line.split(",");
			Assertions.assertEquals(28800., Double.parseDouble(fields[1]), MatsimTestUtils.EPSILON);
			Assertions.assertEquals(personAccMap.get(fields[0]), Double.parseDouble(fields[2]), MatsimTestUtils.EPSILON);
		}
	}

	@Test
	void testPersonBasedAccessibilityForCar() throws IOException {
		final Config config = createPersonBasedConfig(Modes4Accessibility.freespeed, Modes4Accessibility.car);
		final Scenario scenario = createTestScenario(config);
		addGridCentroidPersons(scenario);

		Map<Tuple<String, Double>, Map<String, Double>> results = runFromEvents(scenario, null);
		Assertions.assertEquals(4, results.size(), "one result per person and time slice");

		Map<String, Double> freespeed = valuesForMode(results, FREESPEED);
		Map<String, Double> car = valuesForMode(results, CAR);
		LOG.info("person-based freespeed accessibilities: " + freespeed);
		LOG.info("person-based car accessibilities: " + car);

		// a person gets the value of the grid cell whose centroid is the person's home; persons sharing a home get the same value
		Assertions.assertEquals(FREESPEED_X50, freespeed.get("testPerson_west1"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(FREESPEED_X50, freespeed.get("testPerson_west2"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(FREESPEED_X150, freespeed.get("testPerson_eastSouth"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(FREESPEED_X150, freespeed.get("testPerson_eastNorth"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(CAR_X50, car.get("testPerson_west1"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(CAR_X50, car.get("testPerson_west2"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(CAR_X150, car.get("testPerson_eastSouth"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(CAR_X150, car.get("testPerson_eastNorth"), MatsimTestUtils.EPSILON);

		// persons living closer to the opportunities (x=200) have a higher accessibility
		Assertions.assertTrue(freespeed.get("testPerson_eastSouth") > freespeed.get("testPerson_west1"));
		Assertions.assertTrue(car.get("testPerson_eastSouth") > car.get("testPerson_west1"));

		List<String> lines = readCsv();
		Assertions.assertEquals("id,time,car_accessibility,freespeed_accessibility", lines.get(0));
		Assertions.assertEquals(5, lines.size());
		assertCsvMatches(lines, results, List.of(CAR, FREESPEED));
	}

	@Test
	void testPersonBasedAccessibilityForEstimatedDrt() throws IOException {
		final Config config = createPersonBasedConfig(Modes4Accessibility.estimatedDrt);
		addDrtParamsToConfig(config);
		final Scenario scenario = createTestScenario(config);
		addGridCentroidPersons(scenario);

		DrtEstimator drtEstimator = new DirectTripBasedDrtEstimator.Builder()
			.setWaitingTimeEstimator(new ConstantWaitingTimeEstimator(300))
			.setWaitingTimeDistributionGenerator(new NoDistribution())
			.setRideDurationEstimator(new ConstantRideDurationEstimator(1, 0))
			.setRideDurationDistributionGenerator(new NoDistribution())
			.build();

		Map<Tuple<String, Double>, Map<String, Double>> results = runFromEvents(scenario, drtEstimator);
		Assertions.assertEquals(4, results.size(), "one result per person and time slice");

		Map<String, Double> drt = valuesForMode(results, DRT);
		LOG.info("person-based estimatedDrt accessibilities: " + drt);

		Assertions.assertEquals(DRT_X50, drt.get("testPerson_west1"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(DRT_X50, drt.get("testPerson_west2"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(DRT_X150, drt.get("testPerson_eastSouth"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(DRT_X150, drt.get("testPerson_eastNorth"), MatsimTestUtils.EPSILON);
		Assertions.assertTrue(drt.get("testPerson_eastSouth") > drt.get("testPerson_west1"));

		List<String> lines = readCsv();
		Assertions.assertEquals("id,time,estimatedDrt_accessibility", lines.get(0));
		Assertions.assertEquals(5, lines.size());
		assertCsvMatches(lines, results, List.of(DRT));
	}

	@Test
	void testPersonBasedAccessibilityForSeveralTimeSlices() throws IOException {
		final Config config = createPersonBasedConfig(Modes4Accessibility.freespeed, Modes4Accessibility.car);
		final double morning = 8. * 3600;
		final double evening = 18. * 3600;
		ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class).setTimeOfDay(List.of(morning, evening));
		final Scenario scenario = createTestScenario(config);
		addGridCentroidPersons(scenario);

		Map<Tuple<String, Double>, Map<String, Double>> results = runFromEvents(scenario, null);

		// one result per person per time slice
		Assertions.assertEquals(8, results.size());
		for (String personId : List.of("testPerson_west1", "testPerson_west2", "testPerson_eastSouth", "testPerson_eastNorth")) {
			boolean west = personId.contains("west");
			for (double time : List.of(morning, evening)) {
				Map<String, Double> values = results.get(new Tuple<>(personId, time));
				Assertions.assertNotNull(values, "no result for " + personId + " at " + time);
				// empty events file: no congestion, so both time slices give the uncongested values
				Assertions.assertEquals(west ? FREESPEED_X50 : FREESPEED_X150, values.get(FREESPEED), MatsimTestUtils.EPSILON);
				Assertions.assertEquals(west ? CAR_X50 : CAR_X150, values.get(CAR), MatsimTestUtils.EPSILON);
			}
		}

		// CSV: one row per person per time, sorted by person id and then time
		List<String> lines = readCsv();
		Assertions.assertEquals("id,time,car_accessibility,freespeed_accessibility", lines.get(0));
		Assertions.assertEquals(9, lines.size());
		List<String> idAndTime = lines.stream().skip(1).map(line -> {
			String[] fields = line.split(",");
			return fields[0] + "@" + Double.parseDouble(fields[1]);
		}).toList();
		Assertions.assertEquals(List.of(
			"testPerson_eastNorth@" + morning, "testPerson_eastNorth@" + evening,
			"testPerson_eastSouth@" + morning, "testPerson_eastSouth@" + evening,
			"testPerson_west1@" + morning, "testPerson_west1@" + evening,
			"testPerson_west2@" + morning, "testPerson_west2@" + evening), idAndTime);
		assertCsvMatches(lines, results, List.of(CAR, FREESPEED));
	}

	@Test
	void testParallelizationGivesSameResults() throws IOException {
		Map<Tuple<String, Double>, Map<String, Double>> serialResults = runForParallelizationComparison(false);
		List<String> serialCsv = readCsv();
		Map<Tuple<String, Double>, Map<String, Double>> parallelResults = runForParallelizationComparison(true);
		List<String> parallelCsv = readCsv();

		Assertions.assertEquals(serialResults.size(), parallelResults.size());
		Assertions.assertEquals(2 * 50, parallelResults.size(), "50 persons, two time slices");
		for (Map.Entry<Tuple<String, Double>, Map<String, Double>> entry : serialResults.entrySet()) {
			Map<String, Double> parallelValues = parallelResults.get(entry.getKey());
			Assertions.assertNotNull(parallelValues, "no parallel result for " + entry.getKey());
			Assertions.assertEquals(entry.getValue().keySet(), parallelValues.keySet());
			for (String mode : entry.getValue().keySet()) {
				Assertions.assertEquals(entry.getValue().get(mode), parallelValues.get(mode), MatsimTestUtils.EPSILON,
					"different value for " + entry.getKey() + ", mode " + mode);
			}
		}
		// CSV is sorted, so its content does not depend on the computation order
		Assertions.assertEquals(serialCsv, parallelCsv);
	}

	private Map<Tuple<String, Double>, Map<String, Double>> runForParallelizationComparison(boolean useParallelization) {
		final Config config = createPersonBasedConfig(Modes4Accessibility.freespeed, Modes4Accessibility.car, Modes4Accessibility.teleportedWalk);
		AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class);
		acg.setTimeOfDay(List.of(8. * 3600, 18. * 3600));
		acg.setUseParallelization(useParallelization);
		final Scenario scenario = createTestScenario(config);
		// 50 persons at 25 homes spread over the area (persons i and i+25 share a home),
		// so that the work is actually split over several threads
		for (int i = 0; i < 50; i++) {
			int home = i % 25;
			addPerson(scenario, (home * 37) % 200 + 0.5, (home * 53) % 200 + 0.5, "p" + i, 30);
		}
		return runFromEvents(scenario, null);
	}

	@Test
	void testPersonBasedWithoutFromPopulationFailsEarly() {
		final Config config = createPersonBasedConfig(Modes4Accessibility.teleportedWalk);
		ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class)
			.setAreaOfAccessibilityComputation(AccessibilityConfigGroup.AreaOfAccesssibilityComputation.fromBoundingBox);
		final Scenario scenario = createTestScenario(config);
		addPerson(scenario, 100, 100, "a", 30);

		Controler controler = new Controler(scenario);
		controler.addOverridingModule(new AccessibilityModule());

		Throwable cause = findIllegalArgumentException(Assertions.assertThrows(Exception.class, controler::run));
		Assertions.assertEquals("personBased=true requires areaOfAccessibilityComputation=fromPopulation " +
			"(found fromBoundingBox), since results are reported per person.", cause.getMessage());
	}

	@Test
	void testPersonBasedWithQGisOutputFailsEarly() {
		final Config config = createPersonBasedConfig(Modes4Accessibility.teleportedWalk);
		final Scenario scenario = createTestScenario(config);
		addPerson(scenario, 100, 100, "a", 30);

		Controler controler = new Controler(scenario);
		AccessibilityModule module = new AccessibilityModule();
		module.setCreateQGisOutput(true);
		controler.addOverridingModule(module);

		Throwable cause = findIllegalArgumentException(Assertions.assertThrows(Exception.class, controler::run));
		Assertions.assertTrue(cause.getMessage().contains("does not support Geoserver/QGis output"), cause.getMessage());
	}

	@Test
	void testPersonBasedWithFacilityListenerFailsEarly() {
		final Config config = createPersonBasedConfig(Modes4Accessibility.teleportedWalk);
		final Scenario scenario = createTestScenario(config);
		addPerson(scenario, 100, 100, "a", 30);

		Controler controler = new Controler(scenario);
		AccessibilityModule module = new AccessibilityModule();
		module.addFacilityDataExchangeListener(new FacilityDataExchangeInterface() {
			@Override
			public void setFacilityAccessibilities(ActivityFacility measurePoint, Double timeOfDay, String mode, double accessibility) {
			}

			@Override
			public void finish() {
			}
		});
		controler.addOverridingModule(module);

		Throwable cause = findIllegalArgumentException(Assertions.assertThrows(Exception.class, controler::run));
		Assertions.assertTrue(cause.getMessage().contains("personBased=true requires all data listeners to implement PersonDataExchangeInterface"),
			cause.getMessage());
	}

	@Test
	void testGridWithPersonListenerFailsEarly() {
		final Config config = createPersonBasedConfig(Modes4Accessibility.teleportedWalk);
		ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class).setPersonBased(false);
		final Scenario scenario = createTestScenario(config);
		addPerson(scenario, 100, 100, "a", 30);

		Controler controler = new Controler(scenario);
		AccessibilityModule module = new AccessibilityModule();
		module.addFacilityDataExchangeListener(new PersonBasedResultsComparator());
		controler.addOverridingModule(module);

		Throwable cause = findIllegalArgumentException(Assertions.assertThrows(Exception.class, controler::run));
		Assertions.assertTrue(cause.getMessage().contains("personBased=false requires all data listeners to implement FacilityDataExchangeInterface"),
			cause.getMessage());
	}

	@Test
	void testPersonsWithoutHomeAreSkipped() throws IOException {
		final Config config = createPersonBasedConfig(Modes4Accessibility.freespeed);
		final Scenario scenario = createTestScenario(config);
		addGridCentroidPersons(scenario);
		addPersonWithoutHome(scenario, "homeless1");
		addPersonWithoutHome(scenario, "homeless2");

		Map<String, Double> freespeed = valuesForMode(runFromEvents(scenario, null), FREESPEED);

		Assertions.assertEquals(Set.of("testPerson_west1", "testPerson_west2", "testPerson_eastSouth", "testPerson_eastNorth"), freespeed.keySet());
		Assertions.assertEquals(FREESPEED_X50, freespeed.get("testPerson_west1"), MatsimTestUtils.EPSILON);
		Assertions.assertEquals(FREESPEED_X150, freespeed.get("testPerson_eastNorth"), MatsimTestUtils.EPSILON);

		List<String> lines = readCsv();
		Assertions.assertEquals(5, lines.size(), "header and one row per person with a home");
		Assertions.assertTrue(lines.stream().noneMatch(line -> line.startsWith("testPerson_homeless")));
	}

	@Test
	void testNoPersonWithHomeFails() {
		final Config config = createPersonBasedConfig(Modes4Accessibility.teleportedWalk);
		final Scenario scenario = createTestScenario(config);
		addPersonWithoutHome(scenario, "homeless1");
		addPersonWithoutHome(scenario, "homeless2");

		Controler controler = new Controler(scenario);
		controler.addOverridingModule(new AccessibilityModule());

		Throwable cause = findIllegalArgumentException(Assertions.assertThrows(Exception.class, controler::run));
		Assertions.assertTrue(cause.getMessage().contains("none of the 2 persons has the attributes home_x and home_y"), cause.getMessage());
	}

	@Test
	void testNonNumericHomeFails() {
		final Config config = createPersonBasedConfig(Modes4Accessibility.teleportedWalk);
		final Scenario scenario = createTestScenario(config);
		addPerson(scenario, 100, 100, "a", 30);
		addPersonWithoutHome(scenario, "textHome");
		Person textHome = scenario.getPopulation().getPersons().get(Id.createPersonId("testPerson_textHome"));
		textHome.getAttributes().putAttribute("home_x", "100");
		textHome.getAttributes().putAttribute("home_y", "100");

		Controler controler = new Controler(scenario);
		controler.addOverridingModule(new AccessibilityModule());

		Throwable cause = findIllegalArgumentException(Assertions.assertThrows(Exception.class, controler::run));
		Assertions.assertTrue(cause.getMessage().startsWith("Person testPerson_textHome needs numeric attributes home_x and home_y"), cause.getMessage());
	}

	/**
	 * fromPopulation without personBased: the usual measure-point CSV (id, coordinates, time), with one row per person's home,
	 * also where several persons share a home.
	 */
	/**
	 * Person-based accessibility uses each person's scoring parameters. Here, the marginal utility of money depends on income
	 * (core taste variations, incomeExponent=1), so persons with the same home but different incomes get different car and pt
	 * accessibilities: car through the monetary distance rate, pt through the daily monetary constant. A person without income
	 * gets the default marginal utility of money.
	 */
	@Test
	void testIncomeDependentScoringParameters() throws IOException {
		Map<String, Double> car = new HashMap<>();
		Map<String, Double> pt = new HashMap<>();
		runIncomeDependentScenario(true, 0., car, pt);
		LOG.info("income-dependent car accessibilities: " + car);
		LOG.info("income-dependent pt accessibilities: " + pt);

		// average income 2500: marginal utility of money 0.625 (rich), 1 (no income), 2.5 (poor)
		Assertions.assertTrue(car.get("testPerson_rich") > car.get("testPerson_noIncome"), "car: costs weigh less for a richer person");
		Assertions.assertTrue(car.get("testPerson_noIncome") > car.get("testPerson_poor"), "car: costs weigh more for a poorer person");
		Assertions.assertTrue(pt.get("testPerson_rich") > pt.get("testPerson_noIncome"), "pt: costs weigh less for a richer person");
		Assertions.assertTrue(pt.get("testPerson_noIncome") > pt.get("testPerson_poor"), "pt: costs weigh more for a poorer person");

		// without the daily monetary constant, pt has no monetary costs, so income does not matter for pt
		Map<String, Double> carWithoutDaily = new HashMap<>();
		Map<String, Double> ptWithoutDaily = new HashMap<>();
		runIncomeDependentScenario(false, 0., carWithoutDaily, ptWithoutDaily);
		Assertions.assertEquals(ptWithoutDaily.get("testPerson_rich"), ptWithoutDaily.get("testPerson_poor"), MatsimTestUtils.EPSILON);
		Assertions.assertTrue(carWithoutDaily.get("testPerson_rich") > carWithoutDaily.get("testPerson_poor"));
		// the daily monetary constant lowers every accessibility
		Assertions.assertTrue(car.get("testPerson_rich") < carWithoutDaily.get("testPerson_rich"));
		Assertions.assertTrue(pt.get("testPerson_rich") < ptWithoutDaily.get("testPerson_rich"));
	}

	@Test
	void testPtMonetaryDistanceRate() throws IOException {
		Map<String, Double> car = new HashMap<>();
		Map<String, Double> ptWithoutRate = new HashMap<>();
		runIncomeDependentScenario(false, 0., car, ptWithoutRate);
		Map<String, Double> ptWithRate = new HashMap<>();
		runIncomeDependentScenario(false, -0.002, new HashMap<>(), ptWithRate);
		LOG.info("pt accessibilities without / with monetary distance rate: " + ptWithoutRate + " / " + ptWithRate);

		// the monetary distance rate is charged on the in-vehicle distance, valued with the person's marginal utility of money
		for (String person : List.of("testPerson_rich", "testPerson_noIncome", "testPerson_poor")) {
			Assertions.assertTrue(ptWithRate.get(person) < ptWithoutRate.get(person), "pt distance costs lower the accessibility of " + person);
		}
		Assertions.assertTrue(ptWithRate.get("testPerson_rich") > ptWithRate.get("testPerson_noIncome"));
		Assertions.assertTrue(ptWithRate.get("testPerson_noIncome") > ptWithRate.get("testPerson_poor"));
		double lossRich = ptWithoutRate.get("testPerson_rich") - ptWithRate.get("testPerson_rich");
		double lossPoor = ptWithoutRate.get("testPerson_poor") - ptWithRate.get("testPerson_poor");
		Assertions.assertTrue(lossPoor > lossRich, "distance costs weigh more for a poorer person");
	}

	private void runIncomeDependentScenario(boolean includeDailyMonetaryConstant, double ptMonetaryDistanceRate, Map<String, Double> car,
											Map<String, Double> pt) {
		final Config config = createPersonBasedConfig(Modes4Accessibility.car, Modes4Accessibility.pt);
		ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class).setIncludeDailyMonetaryConstant(includeDailyMonetaryConstant);
		config.scoring().getOrCreateDefaultModeParams(TransportMode.car).setMonetaryDistanceRate(-0.002);
		config.scoring().getOrCreateDefaultModeParams(TransportMode.car).setDailyMonetaryConstant(-5.);
		config.scoring().getOrCreateDefaultModeParams(TransportMode.pt).setDailyMonetaryConstant(-3.);
		config.scoring().getOrCreateDefaultModeParams(TransportMode.pt).setMonetaryDistanceRate(ptMonetaryDistanceRate);
		// make walking unattractive, so that pt (short access and egress walks) is better than walking directly to the opportunities
		config.scoring().getOrCreateDefaultModeParams(TransportMode.walk).setMarginalUtilityOfTraveling(-100.);
		TasteVariationsConfigParameterSet tasteVariations = new TasteVariationsConfigParameterSet();
		tasteVariations.setIncomeExponent(1.);
		config.scoring().getScoringParameters(null).setTasteVariationsParams(tasteVariations);

		MutableScenario scenario = (MutableScenario) ScenarioUtils.loadScenario(config);
		scenario.setNetwork(TinyMultimodalAccessibilityTest.createLessSymmetricMultimodalTestNetwork(scenario));
		TinyMultimodalAccessibilityTest.createTransitSchedule(scenario);
		ActivityFacilities opportunities = scenario.getActivityFacilities();
		opportunities.addActivityFacility(opportunities.getFactory().createActivityFacility(Id.create("1", ActivityFacility.class), new Coord(200, 0)));
		opportunities.addActivityFacility(opportunities.getFactory().createActivityFacility(Id.create("2", ActivityFacility.class), new Coord(200, 200)));
		config.facilities().setFacilitiesSource(FacilitiesConfigGroup.FacilitiesSource.setInScenario);

		addPerson(scenario, 50, 50, "rich", 40);
		addPerson(scenario, 50, 50, "poor", 40);
		addPerson(scenario, 50, 50, "noIncome", 40);
		PersonUtils.setIncome(scenario.getPopulation().getPersons().get(Id.createPersonId("testPerson_rich")), 4000.);
		PersonUtils.setIncome(scenario.getPopulation().getPersons().get(Id.createPersonId("testPerson_poor")), 1000.);

		final String eventsFile = utils.getPackageInputDirectory() + "TinyAccessibilityTest/output_events.xml.gz";
		AccessibilityFromEvents.Builder builder = new AccessibilityFromEvents.Builder(scenario, eventsFile);
		builder.setScoringParametersForPerson(IndividualPersonScoringParameters.class);
		PersonBasedResultsComparator dataListener = new PersonBasedResultsComparator();
		builder.addDataListener(dataListener);
		builder.build().run();

		dataListener.getAccessibilitiesMap().forEach((key, values) -> {
			car.put(key.getFirst().getId().toString(), values.get(CAR));
			pt.put(key.getFirst().getId().toString(), values.get(TransportMode.pt));
		});
		Assertions.assertEquals(3, car.size());
		car.values().forEach(Assertions::assertNotNull);
		pt.values().forEach(Assertions::assertNotNull);
	}

	@Test
	void testFromPopulationWithoutPersonBased() throws IOException {
		final Config config = createPersonBasedConfig(Modes4Accessibility.freespeed);
		ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class).setPersonBased(false);
		final Scenario scenario = createTestScenario(config);
		addGridCentroidPersons(scenario);

		final String eventsFile = utils.getPackageInputDirectory() + "TinyAccessibilityTest/output_events.xml.gz";
		new AccessibilityFromEvents.Builder(scenario, eventsFile).build().run();

		List<String> lines = readCsv();
		Assertions.assertEquals("id,xcoord,ycoord,time,freespeed_accessibility", lines.get(0));
		// sorted by y, then x, then id
		Assertions.assertEquals(List.of(
			"testPerson_west1,50.0,50.0", "testPerson_west2,50.0,50.0", "testPerson_eastSouth,150.0,50.0", "testPerson_eastNorth,150.0,150.0"),
			lines.stream().skip(1).map(line -> String.join(",", Arrays.asList(line.split(",")).subList(0, 3))).toList());
		for (String line : lines.subList(1, lines.size())) {
			String[] fields = line.split(",");
			double expected = Double.parseDouble(fields[1]) == 50. ? FREESPEED_X50 : FREESPEED_X150;
			Assertions.assertEquals(28800., Double.parseDouble(fields[3]), MatsimTestUtils.EPSILON, line);
			Assertions.assertEquals(expected, Double.parseDouble(fields[4]), MatsimTestUtils.EPSILON, line);
		}
	}

	// ---- helpers ----

	private static Throwable findIllegalArgumentException(Exception exception) {
		Throwable cause = exception;
		while (cause != null && !(cause instanceof IllegalArgumentException)) {
			cause = cause.getCause();
		}
		Assertions.assertNotNull(cause, "expected an IllegalArgumentException, got " + exception);
		return cause;
	}

	/**
	 * Two persons sharing a home at the centroid of grid cell (50,50), and one person each at the centroids (150,50) and (150,150).
	 */
	private static void addGridCentroidPersons(Scenario scenario) {
		addPerson(scenario, 50, 50, "west1", 20);
		addPerson(scenario, 50, 50, "west2", 70);
		addPerson(scenario, 150, 50, "eastSouth", 30);
		addPerson(scenario, 150, 150, "eastNorth", 30);
	}

	/**
	 * Runs the accessibility computation from the (empty) events file of {@link TinyAccessibilityTest}.
	 *
	 * @return (person id, time) -> (mode -> accessibility)
	 */
	private Map<Tuple<String, Double>, Map<String, Double>> runFromEvents(Scenario scenario, DrtEstimator drtEstimator) {
		final String eventsFile = utils.getPackageInputDirectory() + "TinyAccessibilityTest/output_events.xml.gz";
		AccessibilityFromEvents.Builder builder = new AccessibilityFromEvents.Builder(scenario, eventsFile);
		PersonBasedResultsComparator dataListener = new PersonBasedResultsComparator();
		builder.addDataListener(dataListener);
		if (drtEstimator != null) {
			builder.setDrtEstimator(drtEstimator);
		}
		builder.build().run();

		Map<Tuple<String, Double>, Map<String, Double>> results = new HashMap<>();
		dataListener.getAccessibilitiesMap().forEach((key, values) ->
			results.put(new Tuple<>(key.getFirst().getId().toString(), key.getSecond()), new HashMap<>(values)));
		return results;
	}

	/** Values of one mode per person id; only for runs with a single time slice. */
	private static Map<String, Double> valuesForMode(Map<Tuple<String, Double>, Map<String, Double>> results, String mode) {
		return results.entrySet().stream().collect(Collectors.toMap(e -> e.getKey().getFirst(), e -> e.getValue().get(mode)));
	}

	private List<String> readCsv() throws IOException {
		Path csv;
		try (Stream<Path> files = Files.walk(Path.of(utils.getOutputDirectory()))) {
			csv = files.filter(p -> p.getFileName().toString().equals(CSVWriter.FILE_NAME)).findFirst()
				.orElseThrow(() -> new AssertionError("no " + CSVWriter.FILE_NAME + " written"));
		}
		return Files.readAllLines(csv);
	}

	/** Each data row of the CSV holds the values computed for its person and time, in the column order of the header. */
	private static void assertCsvMatches(List<String> lines, Map<Tuple<String, Double>, Map<String, Double>> results, List<String> modes) {
		Assertions.assertEquals("id,time," + modes.stream().map(m -> m + "_accessibility").collect(Collectors.joining(",")), lines.get(0));
		for (String line : lines.subList(1, lines.size())) {
			String[] fields = line.split(",");
			Assertions.assertEquals(2 + modes.size(), fields.length, line);
			Map<String, Double> values = results.get(new Tuple<>(fields[0], Double.parseDouble(fields[1])));
			Assertions.assertNotNull(values, "CSV row without computed result: " + line);
			for (int i = 0; i < modes.size(); i++) {
				Assertions.assertEquals(values.get(modes.get(i)), Double.parseDouble(fields[2 + i]), MatsimTestUtils.EPSILON, line);
			}
		}
	}

	private Config createPersonBasedConfig(Modes4Accessibility... modes) {
		final Config config = ConfigUtils.createConfig();

		final AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class);
		acg.setPersonBased(true);
		acg.setTileSize_m(100);
		List<Modes4Accessibility> accModes = List.of(modes);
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

	/** Same DRT setup as {@link TinyAccessibilityTest}, re-using its stops file. */
	private void addDrtParamsToConfig(Config config) {
		config.scoring().addDefaultModeParams(new ScoringConfigGroup.ModeParams(TransportMode.drt));
		ConfigUtils.addOrGetModule(config, DvrpConfigGroup.class);

		DrtConfigGroup drtConfigGroup = new DrtConfigGroup();
		drtConfigGroup.setOperationalScheme(DrtConfigGroup.OperationalScheme.stopbased);
		drtConfigGroup.setTransitStopFile(utils.getPackageInputDirectory() + "TinyAccessibilityTest/drtStops.xml");
		drtConfigGroup.addOrGetDrtOptimizationConstraintsParams().addOrGetDefaultDrtOptimizationConstraintsSet().setMaxWalkDistance(200);

		MultiModeDrtConfigGroup multiModeDrtConfigGroup = new MultiModeDrtConfigGroup();
		multiModeDrtConfigGroup.addParameterSet(drtConfigGroup);
		config.addModule(multiModeDrtConfigGroup);
		config.addModule(drtConfigGroup);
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

	private static void addPersonWithoutHome(Scenario scenario, String personId) {
		Person person = scenario.getPopulation().getFactory().createPerson(Id.createPersonId("testPerson_" + personId));
		Plan plan = scenario.getPopulation().getFactory().createPlan();
		plan.addActivity(scenario.getPopulation().getFactory().createActivityFromCoord("home", new Coord(100, 100)));
		person.addPlan(plan);
		person.setSelectedPlan(plan);
		scenario.getPopulation().addPerson(person);
	}

	/** Thread safe, since it is fed from several threads when useParallelization=true. */
	private static class PersonBasedResultsComparator implements PersonDataExchangeInterface {
		private final Map<Tuple<Person, Double>, Map<String, Double>> accessibilitiesMap = new ConcurrentHashMap<>();

		@Override
		public void setPersonAccessibilities(Person person, Double timeOfDay, String mode, double accessibility) {
			accessibilitiesMap.computeIfAbsent(new Tuple<>(person, timeOfDay), k -> new ConcurrentHashMap<>()).put(mode, accessibility);
		}

		Map<Tuple<Person, Double>, Map<String, Double>> getAccessibilitiesMap() {
			return accessibilitiesMap;
		}

		@Override
		public void finish() {
		}
	}
}
