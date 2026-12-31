/* *********************************************************************** *
 * project: org.matsim.*                                                   *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2013 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

package org.matsim.contrib.accessibility.run;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.*;
import org.matsim.contrib.accessibility.*;
import org.matsim.contrib.accessibility.AccessibilityConfigGroup.AreaOfAccesssibilityComputation;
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
import org.matsim.core.config.groups.*;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.scenario.MutableScenario;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.collections.Tuple;
import org.matsim.facilities.*;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitScheduleWriter;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.testcases.MatsimTestUtils;

/**
 * A small test that enables to easily compare results with hand-computed results.
 *
 * @author dziemke
 */
public class TinyAccessibilityTest {

	private static final Logger LOG = LogManager.getLogger(TinyAccessibilityTest.class);

	@RegisterExtension private static MatsimTestUtils utils = new MatsimTestUtils();

	String emptyEventsFileName;


	String congestedEventsFileName;


	@BeforeEach
	void prepare(){
		emptyEventsFileName = utils.getClassInputDirectory() + "output_events.xml.gz";
		congestedEventsFileName = utils.getClassInputDirectory() + "output_events_congested.xml.gz";

	}

	@Test
	void testWithBoundingBox() {
		final Config config = createTestConfig();

		double min = 0.; // Values for bounding box usually come from a config file
		double max = 200.;

		AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class) ;
		acg.setAreaOfAccessibilityComputation(AreaOfAccesssibilityComputation.fromBoundingBox);
		acg.setBoundingBoxBottom(min);
		acg.setBoundingBoxTop(max);
		acg.setBoundingBoxLeft(min);
		acg.setBoundingBoxRight(max);
		acg.setUseParallelization(false);

		final Scenario sc = createTestScenario(config);

		Controler controler = new Controler(sc);

		final AccessibilityModule module = new AccessibilityModule();
		final ResultsComparator resultsComparator = new ResultsComparator();
		module.addFacilityDataExchangeListener(resultsComparator);
		controler.addOverridingModule(module);

		controler.run();


		Map<Tuple<ActivityFacility, Double>, Map<String, Double>> accessibilitiesMap = resultsComparator.accessibilitiesMap;
		for (Tuple<ActivityFacility, Double> tuple : accessibilitiesMap.keySet()) {
			LOG.warn("CHECK X = " + tuple.getFirst().getCoord().getX() + " -- Y = " + tuple.getFirst().getCoord().getY() + " -- freespeed value = " + accessibilitiesMap.get(tuple).get("freespeed"));
			LOG.warn("CHECK X = " + tuple.getFirst().getCoord().getX() + " -- Y = " + tuple.getFirst().getCoord().getY() + " -- car value = " + accessibilitiesMap.get(tuple).get(TransportMode.car));
			if (tuple.getFirst().getCoord().getX() == 50.) {
				if (tuple.getFirst().getCoord().getY() == 50.) {
					Assertions.assertEquals(-0.017248522428805767, accessibilitiesMap.get(tuple).get(Modes4Accessibility.freespeed.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(-0.017240250823867296, accessibilitiesMap.get(tuple).get(Modes4Accessibility.car.name()), MatsimTestUtils.EPSILON);

				} else if (tuple.getFirst().getCoord().getY() == 150.) {
					Assertions.assertEquals(-0.017248522428805767, accessibilitiesMap.get(tuple).get(Modes4Accessibility.freespeed.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(-0.017240250823867296, accessibilitiesMap.get(tuple).get(Modes4Accessibility.car.name()), MatsimTestUtils.EPSILON);

				}
			}
			if (tuple.getFirst().getCoord().getX() == 150.) {
				if (tuple.getFirst().getCoord().getY() == 50.) {
					Assertions.assertEquals(0.2758252376673665, accessibilitiesMap.get(tuple).get(Modes4Accessibility.freespeed.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(0.27582980607476704, accessibilitiesMap.get(tuple).get(Modes4Accessibility.car.name()), MatsimTestUtils.EPSILON);
				} else if (tuple.getFirst().getCoord().getY() == 150.) {
					Assertions.assertEquals(0.2758252376673665, accessibilitiesMap.get(tuple).get(Modes4Accessibility.freespeed.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(0.27582980607476704, accessibilitiesMap.get(tuple).get(Modes4Accessibility.car.name()), MatsimTestUtils.EPSILON);
				}
			}
		}
	}


	/**
	 * Tests offline accessibility, based on events file. In this case, the events file is empty.
	 */
	@Test
	void runFromEvents() {
		final Config config = createTestConfig();

		double min = 0.; // Values for bounding box usually come from a config file
		double max = 200.;

		AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class) ;
		acg.setAreaOfAccessibilityComputation(AreaOfAccesssibilityComputation.fromBoundingBox);
		acg.setBoundingBoxBottom(min).setBoundingBoxTop(max ).setBoundingBoxLeft(min).setBoundingBoxRight(max );
		acg.setUseParallelization(false);
		acg.setComputingAccessibilityForMode(Modes4Accessibility.estimatedDrt, true);

		addDrtParamsToConfig(config);

		// ---

		final Scenario scenario = createTestScenario(config);

		// ---

		DrtEstimator drtEstimator = new DirectTripBasedDrtEstimator.Builder()
			.setWaitingTimeEstimator(new ConstantWaitingTimeEstimator(300))
			.setWaitingTimeDistributionGenerator(new NoDistribution())
			.setRideDurationEstimator(new ConstantRideDurationEstimator(1, 0))
			.setRideDurationDistributionGenerator(new NoDistribution())
			.build();

		AccessibilityFromEvents.Builder builder = new AccessibilityFromEvents.Builder( scenario , emptyEventsFileName );
		ResultsComparator dataListener = new ResultsComparator();
		builder.addDataListener(dataListener);
		builder.setDrtEstimator(drtEstimator);

		builder.build().run() ;


		// ---
		// Check results
		Map<Tuple<ActivityFacility, Double>, Map<String, Double>> accessibilitiesMap = dataListener.accessibilitiesMap;

		for (Tuple<ActivityFacility, Double> tuple : accessibilitiesMap.keySet()) {
			LOG.warn("CHECK X = " + tuple.getFirst().getCoord().getX() + " -- Y = " + tuple.getFirst().getCoord().getY() + " -- freespeed value = " + accessibilitiesMap.get(tuple).get("freespeed"));
			LOG.warn("CHECK X = " + tuple.getFirst().getCoord().getX() + " -- Y = " + tuple.getFirst().getCoord().getY() + " -- car value = " + accessibilitiesMap.get(tuple).get(TransportMode.car));
			if (tuple.getFirst().getCoord().getX() == 50.) {
				if (tuple.getFirst().getCoord().getY() == 50.) {
					Assertions.assertEquals(-0.017248522428805767, accessibilitiesMap.get(tuple).get(Modes4Accessibility.freespeed.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(-0.017240250823867296, accessibilitiesMap.get(tuple).get(Modes4Accessibility.car.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(-0.2570846664396534, accessibilitiesMap.get(tuple).get(Modes4Accessibility.estimatedDrt.name()), MatsimTestUtils.EPSILON);

				} else if (tuple.getFirst().getCoord().getY() == 150.) {
					Assertions.assertEquals(-0.017248522428805767, accessibilitiesMap.get(tuple).get(Modes4Accessibility.freespeed.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(-0.017240250823867296, accessibilitiesMap.get(tuple).get(Modes4Accessibility.car.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(-0.2570846664396534, accessibilitiesMap.get(tuple).get(Modes4Accessibility.estimatedDrt.name()), MatsimTestUtils.EPSILON);

				}
			}
			if (tuple.getFirst().getCoord().getX() == 150.) {
				if (tuple.getFirst().getCoord().getY() == 50.) {
					Assertions.assertEquals(0.2758252376673665, accessibilitiesMap.get(tuple).get(Modes4Accessibility.freespeed.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(0.27582980607476704, accessibilitiesMap.get(tuple).get(Modes4Accessibility.car.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(0.12528573066844936, accessibilitiesMap.get(tuple).get(Modes4Accessibility.estimatedDrt.name()), MatsimTestUtils.EPSILON);
				} else if (tuple.getFirst().getCoord().getY() == 150.) {
					Assertions.assertEquals(0.2758252376673665, accessibilitiesMap.get(tuple).get(Modes4Accessibility.freespeed.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(0.27582980607476704, accessibilitiesMap.get(tuple).get(Modes4Accessibility.car.name()), MatsimTestUtils.EPSILON);
					Assertions.assertEquals(0.12528573066844936, accessibilitiesMap.get(tuple).get(Modes4Accessibility.estimatedDrt.name()), MatsimTestUtils.EPSILON);
				}
			}
		}
	}

	/**
	 * Tests offline accessibility, based on events file. In this case, the events file contains congestion.
	 */
	/**
	 * With includeDailyMonetaryConstant, the grid (non-person-based) car and freespeed accessibilities include the daily monetary constant
	 * of car, weighted by the marginal utility of money. A constant utility shifts the logsum by exactly that constant.
	 */
	@Test
	void testDailyMonetaryConstantOnGrid() {
		Map<Coord, Map<String, Double>> without = runGridFromEvents(false);
		Map<Coord, Map<String, Double>> with = runGridFromEvents(true);

		double expectedShift = -5. * 2.; // dailyMonetaryConstant * marginalUtilityOfMoney
		Assertions.assertFalse(without.isEmpty());
		Assertions.assertEquals(without.keySet(), with.keySet());
		for (Coord coord : without.keySet()) {
			for (String mode : List.of(Modes4Accessibility.car.name(), Modes4Accessibility.freespeed.name())) {
				Assertions.assertEquals(without.get(coord).get(mode) + expectedShift, with.get(coord).get(mode), MatsimTestUtils.EPSILON,
					mode + " at " + coord);
			}
		}
		// without the switch, the daily monetary constant is ignored: the same car values as in runFromEvents
		for (Map<String, Double> values : without.values()) {
			double car = values.get(Modes4Accessibility.car.name());
			Assertions.assertTrue(Math.abs(car - (-0.017240250823867296)) < MatsimTestUtils.EPSILON
				|| Math.abs(car - 0.27582980607476704) < MatsimTestUtils.EPSILON, "car accessibility " + car);
		}
	}

	private Map<Coord, Map<String, Double>> runGridFromEvents(boolean includeDailyMonetaryConstant) {
		final Config config = createTestConfig();
		AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class);
		acg.setAreaOfAccessibilityComputation(AreaOfAccesssibilityComputation.fromBoundingBox);
		acg.setBoundingBoxBottom(0.).setBoundingBoxTop(200.).setBoundingBoxLeft(0.).setBoundingBoxRight(200.);
		acg.setUseParallelization(false);
		acg.setIncludeDailyMonetaryConstant(includeDailyMonetaryConstant);
		config.scoring().getOrCreateDefaultModeParams(TransportMode.car).setDailyMonetaryConstant(-5.);
		config.scoring().setDefaultMarginalUtilityOfMoney(2.);

		final Scenario scenario = createTestScenario(config);
		AccessibilityFromEvents.Builder builder = new AccessibilityFromEvents.Builder(scenario, emptyEventsFileName);
		ResultsComparator dataListener = new ResultsComparator();
		builder.addDataListener(dataListener);
		builder.build().run();

		Map<Coord, Map<String, Double>> results = new HashMap<>();
		dataListener.getAccessibilitiesMap().forEach((key, values) -> results.put(key.getFirst().getCoord(), values));
		return results;
	}

	@Test
	void runFromEventsCongested() {


		double congestionTime = 10 * 60 * 60;

		final Config config = createTestConfig();


		config.scoring().getDefaultModeParams().get(TransportMode.walk).setConstant(-10);
		double min = 0.; // Values for bounding box usually come from a config file
		double max = 200.;

		AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class) ;
		acg.setAreaOfAccessibilityComputation(AreaOfAccesssibilityComputation.fromBoundingBox);
		acg.setBoundingBoxBottom(min).setBoundingBoxTop(max).setBoundingBoxLeft(min).setBoundingBoxRight(max);
		acg.setTimeOfDay(congestionTime);
		acg.setUseParallelization(false);
		acg.setComputingAccessibilityForMode(Modes4Accessibility.estimatedDrt, true);
		addDrtParamsToConfig(config);

		// ---

		final Scenario scenarioUncongested = createTestScenario(config);
		final Scenario scenarioCongested = createTestScenario(config);


		// ---

		DrtEstimator drtEstimator = new DirectTripBasedDrtEstimator.Builder()
			.setWaitingTimeEstimator(new ConstantWaitingTimeEstimator(300))
			.setWaitingTimeDistributionGenerator(new NoDistribution())
			.setRideDurationEstimator(new ConstantRideDurationEstimator(1, 0))
			.setRideDurationDistributionGenerator(new NoDistribution())
			.build();

		AccessibilityFromEvents.Builder builderUncongested = new AccessibilityFromEvents.Builder( scenarioUncongested , emptyEventsFileName );
		ResultsComparator dataListenerUncongested = new ResultsComparator();
		builderUncongested.addDataListener(dataListenerUncongested);
		builderUncongested.setDrtEstimator(drtEstimator);
		builderUncongested.build().run() ;
		Map<Tuple<ActivityFacility, Double>, Map<String, Double>> accessibilitiesMapUncongested = dataListenerUncongested.accessibilitiesMap;

		AccessibilityFromEvents.Builder builderCongested = new AccessibilityFromEvents.Builder(scenarioCongested, congestedEventsFileName);
		ResultsComparator dataListenerCongested = new ResultsComparator();
		builderCongested.addDataListener(dataListenerCongested);
		builderCongested.setDrtEstimator(drtEstimator);
		builderCongested.build().run() ;
		Map<Tuple<ActivityFacility, Double>, Map<String, Double>> accessibilitiesMapCongested = dataListenerCongested.accessibilitiesMap;

		Coord testCoord = new Coord(150, 50);
		Map<String, Double> uncongestedModeToAccessMap = accessibilitiesMapUncongested.entrySet().stream().filter(entry -> entry.getKey().getFirst().getCoord().equals(testCoord)).map(entry -> entry.getValue()).findFirst().get();
		Map<String, Double> congestedModeToAccessMap = accessibilitiesMapCongested.entrySet().stream().filter(entry -> entry.getKey().getFirst().getCoord().equals(testCoord)).map(entry -> entry.getValue()).findFirst().get();

		// Since freespeed isn't affected by congestion, the accessibilities should be equal
		Assertions.assertEquals(congestedModeToAccessMap.get(Modes4Accessibility.freespeed.name()),uncongestedModeToAccessMap.get(Modes4Accessibility.freespeed.name()),MatsimTestUtils.EPSILON);
		// Since car accessibility is affected by congestion, the accessibilities should NOT be equal
		Assertions.assertTrue(congestedModeToAccessMap.get(Modes4Accessibility.car.name()) < uncongestedModeToAccessMap.get(Modes4Accessibility.car.name()));
		// Since drt accessibility is affected by congestion, the accessibilities should NOT be equal
		Assertions.assertTrue(congestedModeToAccessMap.get(Modes4Accessibility.estimatedDrt.name()) < uncongestedModeToAccessMap.get(Modes4Accessibility.estimatedDrt.name()));

	}


	private void addDrtParamsToConfig(Config config)  {
		String stopsInputFileName = utils.getClassInputDirectory() + "drtStops.xml";

		if (!Files.exists(Path.of(stopsInputFileName))) {
			try {
				createDrtStopsFile(stopsInputFileName);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}


		ScoringConfigGroup.ModeParams drtParams = new ScoringConfigGroup.ModeParams(TransportMode.drt);
//		drtParams.setMarginalUtilityOfTraveling(0);
		config.scoring().addDefaultModeParams(drtParams);

		ConfigUtils.addOrGetModule(config, DvrpConfigGroup.class );

		DrtConfigGroup drtConfigGroup = new DrtConfigGroup();
		drtConfigGroup.setOperationalScheme(DrtConfigGroup.OperationalScheme.stopbased);
		drtConfigGroup.setTransitStopFile( stopsInputFileName);

		drtConfigGroup.addOrGetDrtOptimizationConstraintsParams().addOrGetDefaultDrtOptimizationConstraintsSet().setMaxWalkDistance(200);


		MultiModeDrtConfigGroup multiModeDrtConfigGroup = new MultiModeDrtConfigGroup();
		multiModeDrtConfigGroup.addParameterSet(drtConfigGroup);
		config.addModule(multiModeDrtConfigGroup);
		config.addModule(drtConfigGroup);
	}



	private void createDrtStopsFile(String stopsInputFileName) throws IOException {
		Network network = createLessSymmetricTestNetwork();

		Scenario dummyScenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		TransitScheduleFactory tf = dummyScenario.getTransitSchedule().getFactory();


		for (Link link : network.getLinks().values()) {
			TransitStopFacility stop = tf.createTransitStopFacility(Id.create(link.getId().toString(), TransitStopFacility.class), link.getCoord(), false);
			stop.setLinkId(link.getId());
			dummyScenario.getTransitSchedule().addStopFacility(stop);
		}

//		TransitStopFacility a = tf.createTransitStopFacility(Id.create("a", TransitStopFacility.class), new Coord(120, 100), false);
//		a.setLinkId(Id.createLinkId("7"));
//		dummyScenario.getTransitSchedule().addStopFacility(a);


		if (!Files.exists(Path.of(utils.getInputDirectory()))) {
			Files.createDirectories(Path.of(utils.getInputDirectory()));
		}

		new TransitScheduleWriter(dummyScenario.getTransitSchedule()).writeFile(stopsInputFileName);
	}



	static Config createTestConfig() {
		final Config config = ConfigUtils.createConfig();

		final AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class);
		acg.setTileSize_m(100);
		acg.setComputingAccessibilityForMode(Modes4Accessibility.freespeed, true);
		acg.setComputingAccessibilityForMode(Modes4Accessibility.car, true);

		config.controller().setLastIteration(0);
		config.controller().setOutputDirectory(utils.getOutputDirectory());
		config.controller().setOverwriteFileSetting(OverwriteFileSetting.deleteDirectoryIfExists);

		config.routing().setRoutingRandomness(0.);

		return config;
	}


	static Scenario createTestScenario(final Config config) {
//		final Scenario scenario = ScenarioUtils.loadScenario(config);
		MutableScenario scenario = (MutableScenario) ScenarioUtils.loadScenario(config);
		Network network = createLessSymmetricTestNetwork();
		scenario.setNetwork(network);

		// Creating test opportunities (facilities); one on each link with same ID as link and coord on center of link
		final ActivityFacilities opportunities = scenario.getActivityFacilities();
		ActivityFacility facility1 = opportunities.getFactory().createActivityFacility(Id.create("1", ActivityFacility.class), new Coord(200, 0));
		opportunities.addActivityFacility(facility1);
		ActivityFacility facility2 = opportunities.getFactory().createActivityFacility(Id.create("2", ActivityFacility.class), new Coord(200, 200));
		opportunities.addActivityFacility(facility2);
		scenario.getConfig().facilities().setFacilitiesSource(FacilitiesConfigGroup.FacilitiesSource.setInScenario);
		return scenario;
	}


	/**
	 * This method creates a test network. It is used for example in PtMatrixTest.java to test the pt simulation in MATSim.
	 * The network has 9 nodes and 8 links (see the sketch below).
	 *
	 * @return the created test network
	 *
	 * @author thomas
	 * @author tthunig
	 */
	public static Network createLessSymmetricTestNetwork() {
		/*
		 * (2)		(5)------(8)
		 * 	|		 |
		 * 	|		 |
		 * (1)------(4)------(7)
		 * 	|		 |
		 * 	|		 |
		 * (3)		(6)------(9)
		 */
		double freespeed = 2.7;
		double capacity = 500.;
		double numLanes = 1.;

		MutableScenario scenario = (MutableScenario) ScenarioUtils.createScenario(ConfigUtils.createConfig());

		Network network = (Network) scenario.getNetwork();

		// Nodes
		Node node1 = NetworkUtils.createAndAddNode(network, Id.create(1, Node.class), new Coord((double) 10, (double) 100));
		Node node2 = NetworkUtils.createAndAddNode(network, Id.create(2, Node.class), new Coord((double) 10, (double) 190));
		Node node3 = NetworkUtils.createAndAddNode(network, Id.create(3, Node.class), new Coord((double) 10, (double) 10));
		Node node4 = NetworkUtils.createAndAddNode(network, Id.create(4, Node.class), new Coord((double) 120, (double) 100));
		Node node5 = NetworkUtils.createAndAddNode(network, Id.create(5, Node.class), new Coord((double) 120, (double) 190));
		Node node6 = NetworkUtils.createAndAddNode(network, Id.create(6, Node.class), new Coord((double) 120, (double) 10));
		Node node7 = NetworkUtils.createAndAddNode(network, Id.create(7, Node.class), new Coord((double) 190, (double) 100));
		Node node8 = NetworkUtils.createAndAddNode(network, Id.create(8, Node.class), new Coord((double) 190, (double) 190));
		Node node9 = NetworkUtils.createAndAddNode(network, Id.create(9, Node.class), new Coord((double) 190, (double) 10));

		Set<String> modes = new HashSet<>();
		modes.add("car");

		// Links (bi-directional)
		NetworkUtils.createAndAddLink(network,Id.create(1, Link.class), node1, node2, (double) 90, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(1, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(2, Link.class), node2, node1, (double) 90, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(2, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(3, Link.class), node1, node3, (double) 90, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(3, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(4, Link.class), node3, node1, (double) 90, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(4, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(5, Link.class), node1, node4, (double) 110, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(5, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(6, Link.class), node4, node1, (double) 110, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(6, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(7, Link.class), node4, node5, (double) 90, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(7, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(8, Link.class), node5, node4, (double) 90, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(8, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(9, Link.class), node4, node6, (double) 90, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(9, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(10, Link.class), node6, node4, (double) 90, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(10, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(11, Link.class), node4, node7, (double) 70, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(11, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(12, Link.class), node7, node4, (double) 70, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(12, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(13, Link.class), node5, node8, (double) 70, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(13, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(14, Link.class), node8, node5, (double) 70, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(14, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(15, Link.class), node6, node9, (double) 70, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(15, Link.class)).setAllowedModes(modes);

		NetworkUtils.createAndAddLink(network,Id.create(16, Link.class), node9, node6, (double) 70, freespeed, capacity, numLanes);
		network.getLinks().get(Id.create(16, Link.class)).setAllowedModes(modes);

		return network;
	}


	static class ResultsComparator implements FacilityDataExchangeInterface{
		private final Map<Tuple<ActivityFacility, Double>, Map<String,Double>> accessibilitiesMap = new HashMap<>() ;


		public Map<Tuple<ActivityFacility, Double>, Map<String, Double>> getAccessibilitiesMap() {
			return accessibilitiesMap;
		}

		@Override
		public void setFacilityAccessibilities(ActivityFacility measurePoint, Double timeOfDay, String mode, double accessibility) {
			Tuple<ActivityFacility, Double> key = new Tuple<>(measurePoint, timeOfDay);
			if (!accessibilitiesMap.containsKey(key)) {
				Map<String,Double> accessibilitiesByMode = new HashMap<>();
				accessibilitiesMap.put(key, accessibilitiesByMode);
			}
			accessibilitiesMap.get(key).put(mode, accessibility);
		}

		@Override
		public void finish() {

		}
	}

	void createCongestedEventsFile(String congestedFileName, double congestionTime){
		final Config config = createTestConfig();
		config.controller().setLastIteration(1);
		config.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings().setStrategyName("ChangeExpBeta").setWeight(1.));
		config.scoring().addDefaultActivityParams(new ScoringConfigGroup.ActivityParams("dummy").setTypicalDuration(60));


		final Scenario scenario = createTestScenario(config);

		// ---

		Random rnd = new Random();
		PopulationFactory pf = scenario.getPopulation().getFactory();
		for (int i = 0; i < 1000; i++) {
			Person person = pf.createPerson(Id.createPersonId(i));
			Plan plan = pf.createPlan();
			Activity home = pf.createActivityFromCoord("dummy", new Coord(rnd.nextInt(200), rnd.nextInt(200)));
			home.setEndTime(congestionTime);
			Leg leg = pf.createLeg(TransportMode.car);
			Activity work = pf.createActivityFromCoord("dummy", new Coord(rnd.nextInt(200), rnd.nextInt(200)));
			plan.addActivity(home);
			plan.addLeg(leg);
			plan.addActivity(work);
			person.addPlan(plan);
			scenario.getPopulation().addPerson(person);
		}


		Controler controler = new Controler(scenario);
		controler.run();

		try {
			Files.copy(Path.of(utils.getOutputDirectory() + "output_events.xml.gz"),Path.of(congestedFileName), StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}

	}
}
