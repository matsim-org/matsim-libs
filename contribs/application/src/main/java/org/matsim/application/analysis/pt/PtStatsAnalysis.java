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

import org.matsim.analysis.pt.stats.CarDirectDistance;
import org.matsim.analysis.pt.stats.PtStatsCollector;
import org.matsim.analysis.pt.stats.PtStatsCsv;
import org.matsim.analysis.pt.stats.PtStatsSummaries;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.application.ApplicationUtils;
import org.matsim.application.CommandSpec;
import org.matsim.application.MATSimAppCommand;
import org.matsim.application.options.InputOptions;
import org.matsim.application.options.OutputOptions;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.Config;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.events.MatsimEventsReader;
import org.matsim.core.router.DefaultAnalysisMainModeIdentifier;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.TravelTimeCalculator;
import picocli.CommandLine;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Computes {@code pt_customer_stats.csv} and {@code pt_vehicle_stats.csv} for the last iteration of a finished run, from its
 * output events. Uses the same collector and summaries as the per-iteration {@link org.matsim.analysis.pt.stats.PtStatsModule},
 * with car travel times rebuilt from the events and the {@link DefaultAnalysisMainModeIdentifier}.
 */
@CommandLine.Command(
	name = "pt-stats", description = "PT counterparts of drt_customer_stats and drt_vehicle_stats.",
	mixinStandardHelpOptions = true, showDefaultValues = true
)
@CommandSpec(requireRunDirectory = true,
	produces = {PtStatsCsv.CUSTOMER_STATS_FILE, PtStatsCsv.VEHICLE_STATS_FILE}
)
public class PtStatsAnalysis implements MATSimAppCommand {

	@CommandLine.Mixin
	private final InputOptions input = InputOptions.ofCommand(PtStatsAnalysis.class);

	@CommandLine.Mixin
	private final OutputOptions output = OutputOptions.ofCommand(PtStatsAnalysis.class);

	public static void main(String[] args) {
		new PtStatsAnalysis().execute(args);
	}

	@Override
	public Integer call() throws Exception {
		Config config = PublicTransitAnalysis.prepareConfig(input.getRunDirectory());
		Scenario scenario = ScenarioUtils.loadScenario(config);

		PtStatsCollector collector = new PtStatsCollector(scenario.getNetwork(), scenario.getTransitVehicles(),
			new DefaultAnalysisMainModeIdentifier(), config.transit().getTransitModes(),
			config.transit().getFarePartners());
		TravelTimeCalculator carTravelTimes = TravelTimeCalculator.createAsBoundForMode(scenario.getNetwork(), config.travelTimeCalculator(),
			TransportMode.car);

		EventsManager eventsManager = EventsUtils.createEventsManager();
		eventsManager.addHandler(collector);
		eventsManager.addHandler(carTravelTimes);
		eventsManager.initProcessing();
		new MatsimEventsReader(eventsManager).readFile(ApplicationUtils.matchInput("events", input.getRunDirectory()).toString());
		eventsManager.finishProcessing();

		PtStatsSummaries.Rows rows = PtStatsSummaries.summarize(collector.getData(), scenario.getNetwork(),
			CarDirectDistance.carNetwork(scenario.getNetwork()), carTravelTimes.getLinkTravelTimes(), new SpeedyALTFactory(), config.travelTimeCalculator().getTraveltimeBinSize());

		Path customerStats = output.getPath(PtStatsCsv.CUSTOMER_STATS_FILE);
		Path vehicleStats = output.getPath(PtStatsCsv.VEHICLE_STATS_FILE);
		// the writer appends; a rerun replaces the single row
		Files.deleteIfExists(customerStats);
		Files.deleteIfExists(vehicleStats);
		PtStatsCsv.appendRows(customerStats.toString(), vehicleStats.toString(), config.global().getDefaultDelimiter(),
			config.controller().getRunId(), config.controller().getLastIteration(), rows);
		return 0;
	}
}
