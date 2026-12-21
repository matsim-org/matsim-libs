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
import org.matsim.core.router.SingleModeNetworksCache;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.TravelTimeCalculator;
import picocli.CommandLine;

import java.nio.file.Path;

/**
 * Computes {@code pt_customer_stats.csv} and {@code pt_vehicle_stats.csv} for the last iteration of a finished run, from its
 * output events. Uses the same collector and summaries as the per-iteration {@link org.matsim.analysis.pt.stats.PtStatsModule},
 * with car travel times rebuilt from the events and the {@link DefaultAnalysisMainModeIdentifier}.
 * <p>
 * The identifier is always the default one, whereas the in-run listener uses the identifier bound in the run. With a custom
 * identifier, the two can classify trips differently and give different customer rows. (A command option was not added: the
 * bound identifier is a Guice binding of the run's controller, which the command, working on output files, does not have.)
 */
@CommandLine.Command(
	name = "pt-stats", description = "PT counterparts of drt_customer_stats and drt_vehicle_stats. Trips are classified with the " +
		"DefaultAnalysisMainModeIdentifier, which can differ from the one bound in the run.",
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

	/*
	 * A flag rather than the run's transit.ptStatsDirectDistance: the command runs once after the run, which is where the
	 * routing cost is cheap to pay, also for runs that kept it off during the iterations.
	 */
	@CommandLine.Option(names = "--direct-distance", defaultValue = "false",
		description = "Route the car direct distance of every trip (directDistance_m_mean, l_det) on global.numberOfThreads " +
			"threads of the run's config; NaN if off.")
	private boolean directDistance;

	public static void main(String[] args) {
		new PtStatsAnalysis().execute(args);
	}

	@Override
	public Integer call() throws Exception {
		Config config = PublicTransitAnalysis.prepareConfig(input.getRunDirectory());
		Scenario scenario = ScenarioUtils.loadScenario(config);

		PtStatsCollector collector = new PtStatsCollector(scenario.getNetwork(), scenario.getTransitSchedule(),
			new DefaultAnalysisMainModeIdentifier(), config.transit().getTransitModes(), config.transit().getFarePartners());
		// car travel times are only used by the direct distance, so car events are not processed without it
		TravelTimeCalculator carTravelTimes = directDistance
			? TravelTimeCalculator.createAsBoundForMode(scenario.getNetwork(), config.travelTimeCalculator(), TransportMode.car)
			: null;

		EventsManager eventsManager = EventsUtils.createEventsManager();
		eventsManager.addHandler(collector);
		if (carTravelTimes != null) {
			eventsManager.addHandler(carTravelTimes);
		}
		eventsManager.initProcessing();
		new MatsimEventsReader(eventsManager).readFile(ApplicationUtils.matchInput("events", input.getRunDirectory()).toString());
		eventsManager.finishProcessing();

		CarDirectDistance carDirectDistance = directDistance
			? new CarDirectDistance(scenario.getNetwork(),
			new SingleModeNetworksCache(scenario.getNetwork(), config.network()).getOrCreateSingleModeNetwork(TransportMode.car),
			new SpeedyALTFactory(config.global(), config.routing()), config.travelTimeCalculator().getTraveltimeBinSize(),
			config.global().getNumberOfThreads())
			: null;
		PtStatsSummaries.Rows rows = PtStatsSummaries.summarize(collector.getData(), carDirectDistance,
			carTravelTimes == null ? null : carTravelTimes.getLinkTravelTimes(),
			config.vspExperimental().isGeneratingBoardingDeniedEvents());

		Path customerStats = output.getPath(PtStatsCsv.CUSTOMER_STATS_FILE);
		Path vehicleStats = output.getPath(PtStatsCsv.VEHICLE_STATS_FILE);
		// a rerun replaces the single row
		new PtStatsCsv.Writer(customerStats.toString(), vehicleStats.toString(), config.global().getDefaultDelimiter(),
			config.controller().getRunId()).write(config.controller().getLastIteration(), rows);
		return 0;
	}
}
