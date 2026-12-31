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

package org.matsim.application.analysis.pt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.analysis.pt.stats.PtCustomerStats;
import org.matsim.analysis.pt.stats.PtStatsCsv;
import org.matsim.core.config.Config;
import org.matsim.core.controler.Controler;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.testcases.MatsimTestUtils;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PtStatsAnalysisTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	void postProcessing_reproducesTheLastIterationRowOfTheRun() {
		assertReproducesLastIterationRow("pt-tutorial");
	}

	@Test
	void postProcessing_runWithoutRunId_reproducesTheLastIterationRowOfTheRun() {
		assertReproducesLastIterationRow(null);
	}

	private void assertReproducesLastIterationRow(String runId) {
		Config config = utils.loadConfig(IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("pt-tutorial"), "0.config.xml"));
		config.controller().setLastIteration(0);
		config.controller().setRunId(runId);
		config.vspExperimental().setGeneratingBoardingDeniedEvent(true);
		// the run's own pt stats are the reference the command is compared against
		config.transit().setWritePtStats(true);
		// the run routes its last iteration by default and the command is asked to, so the routed columns are compared too
		Controler controler = new Controler(config);
		controler.run();

		Path runDirectory = Path.of(config.controller().getOutputDirectory());
		Path analysis = Path.of(utils.getOutputDirectory(), "analysis");
		Path customerStats = analysis.resolve(PtStatsCsv.CUSTOMER_STATS_FILE);
		Path vehicleStats = analysis.resolve(PtStatsCsv.VEHICLE_STATS_FILE);
		new PtStatsAnalysis().execute("--run-directory", runDirectory.toString(), "--direct-distance",
			"--output-pt-customer-stats", customerStats.toString(),
			"--output-pt-vehicle-stats", vehicleStats.toString());

		String delimiter = config.global().getDefaultDelimiter();
		assertThat(PtStatsCsv.readCustomerStats(customerStats, delimiter).getLast().stats().get(PtCustomerStats.DIRECT_DISTANCE_M_MEAN))
			.isPositive();
		assertThat(PtStatsCsv.readCustomerStats(customerStats, delimiter)).isEqualTo(PtStatsCsv.readCustomerStats(
			Path.of(controler.getControllerIO().getOutputFilename(PtStatsCsv.CUSTOMER_STATS_FILE)), delimiter));
		assertThat(PtStatsCsv.readVehicleStats(vehicleStats, delimiter)).isEqualTo(PtStatsCsv.readVehicleStats(
			Path.of(controler.getControllerIO().getOutputFilename(PtStatsCsv.VEHICLE_STATS_FILE)), delimiter));
	}
}
