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

import com.google.inject.Inject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.Config;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;

import java.util.Map;

/** Appends one row per iteration to {@code pt_customer_stats.csv} and {@code pt_vehicle_stats.csv}. */
final class PtStatsControllerListener implements IterationEndsListener {

	private static final Logger log = LogManager.getLogger(PtStatsControllerListener.class);

	private final PtStatsCollector collector;
	private final Network network;
	/** Built once: the router factory caches its graph and landmarks per network instance. */
	private final Network carNetwork;
	private final Map<String, TravelTime> travelTimes;
	private final LeastCostPathCalculatorFactory routerFactory;
	private final Config config;
	private final OutputDirectoryHierarchy controllerIO;
	/** The missing car input is the same in every iteration, so it is warned about once per run. */
	private boolean warnedMissingInput;

	@Inject
	PtStatsControllerListener(PtStatsCollector collector, Network network, Map<String, TravelTime> travelTimes,
							  LeastCostPathCalculatorFactory routerFactory, Config config, OutputDirectoryHierarchy controllerIO) {
		this.collector = collector;
		this.network = network;
		this.carNetwork = CarDirectDistance.carNetwork(network);
		this.travelTimes = travelTimes;
		this.routerFactory = routerFactory;
		this.config = config;
		this.controllerIO = controllerIO;
	}

	@Override
	public void notifyIterationEnds(IterationEndsEvent event) {
		long start = System.nanoTime();
		String missingInput = CarDirectDistance.missingInput(carNetwork, travelTimes.get(TransportMode.car));
		if (missingInput != null && !warnedMissingInput) {
			CarDirectDistance.warnMissingInput(missingInput);
			warnedMissingInput = true;
		}
		PtStatsData data = collector.getData();
		PtStatsSummaries.Rows rows = PtStatsSummaries.summarize(data, network, carNetwork, travelTimes.get(TransportMode.car),
			routerFactory, config.travelTimeCalculator().getTraveltimeBinSize());
		// the time is almost all routing of the direct distances; logged so the overhead on large scenarios is visible
		log.info("PT stats for {} trips and {} vehicles took {} s", data.trips().size(), data.vehicles().size(),
			(System.nanoTime() - start) / 1e9);
		PtStatsCsv.writeRows(controllerIO.getOutputFilename(PtStatsCsv.CUSTOMER_STATS_FILE),
			controllerIO.getOutputFilename(PtStatsCsv.VEHICLE_STATS_FILE), config.global().getDefaultDelimiter(),
			config.controller().getRunId(), event.getIteration(), event.getIteration() == config.controller().getFirstIteration(), rows);
	}
}
