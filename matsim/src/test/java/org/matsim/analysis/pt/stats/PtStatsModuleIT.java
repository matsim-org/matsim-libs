/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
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

package org.matsim.analysis.pt.stats;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.core.config.Config;
import org.matsim.core.controler.Controler;
import org.matsim.core.router.DefaultAnalysisMainModeIdentifier;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.pt.config.TransitConfigGroup;
import org.matsim.testcases.MatsimTestUtils;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Wiring only: the calculations are covered by the unit tests. */
class PtStatsModuleIT {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	void ptTutorial_writesOneRowPerIteration() {
		Config config = ptTutorialConfig();
		config.controller().setLastIteration(1);
		Scenario scenario = ScenarioUtils.loadScenario(config);
		Controler controler = new Controler(scenario);

		controler.run();

		String delimiter = config.global().getDefaultDelimiter();
		List<PtStatsCsv.Line<PtCustomerStats>> customerLines =
			PtStatsCsv.readCustomerStats(Path.of(controler.getControllerIO().getOutputFilename(PtStatsCsv.CUSTOMER_STATS_FILE)), delimiter);
		List<PtStatsCsv.Line<PtVehicleStats>> vehicleLines =
			PtStatsCsv.readVehicleStats(Path.of(controler.getControllerIO().getOutputFilename(PtStatsCsv.VEHICLE_STATS_FILE)), delimiter);

		assertThat(customerLines).extracting(PtStatsCsv.Line::iteration).containsExactly(0, 1);
		assertThat(vehicleLines).extracting(PtStatsCsv.Line::iteration).containsExactly(0, 1);
		// independent of the collector: the selected plans at the end are the ones executed in the last iteration
		DefaultAnalysisMainModeIdentifier mainMode = new DefaultAnalysisMainModeIdentifier();
		long executedPtTrips = scenario.getPopulation().getPersons().values().stream()
			.flatMap(person -> TripStructureUtils.getTrips(person.getSelectedPlan()).stream())
			.filter(trip -> TransportMode.pt.equals(mainMode.identifyMainMode(trip.getTripElements())))
			.count();
		assertThat(customerLines.getLast().stats().get(PtCustomerStats.RIDES)).isEqualTo(executedPtTrips);
		// routed in the last iteration only by default
		assertThat(customerLines.getFirst().stats().get(PtCustomerStats.DIRECT_DISTANCE_M_MEAN)).isNaN();
		assertThat(customerLines.getLast().stats().get(PtCustomerStats.DIRECT_DISTANCE_M_MEAN)).isPositive();
	}

	@Test
	void ptTutorial_directDistanceNever_isNotRouted() {
		Config config = ptTutorialConfig();
		config.controller().setLastIteration(0);
		config.transit().setPtStatsDirectDistance(TransitConfigGroup.PtStatsDirectDistance.never);
		Controler controler = new Controler(config);

		controler.run();

		List<PtStatsCsv.Line<PtCustomerStats>> customerLines = PtStatsCsv.readCustomerStats(
			Path.of(controler.getControllerIO().getOutputFilename(PtStatsCsv.CUSTOMER_STATS_FILE)), config.global().getDefaultDelimiter());
		assertThat(customerLines.getLast().stats().get(PtCustomerStats.DIRECT_DISTANCE_M_MEAN)).isNaN();
	}

	@Test
	void ptTutorial_byDefault_writesNoStats() {
		Config config = loadPtTutorialConfig();
		config.controller().setLastIteration(0);
		Controler controler = new Controler(config);

		controler.run();

		assertThat(Path.of(controler.getControllerIO().getOutputFilename(PtStatsCsv.CUSTOMER_STATS_FILE))).doesNotExist();
		assertThat(Path.of(controler.getControllerIO().getOutputFilename(PtStatsCsv.VEHICLE_STATS_FILE))).doesNotExist();
	}

	/** The pt tutorial with the pt stats switched on. */
	private Config ptTutorialConfig() {
		Config config = loadPtTutorialConfig();
		config.transit().setWritePtStats(true);
		return config;
	}

	private Config loadPtTutorialConfig() {
		return utils.loadConfig(IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("pt-tutorial"), "0.config.xml"));
	}
}
