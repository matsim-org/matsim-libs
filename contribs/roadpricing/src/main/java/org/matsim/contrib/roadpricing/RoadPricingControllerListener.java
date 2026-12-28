/* *********************************************************************** *
 * project: org.matsim.*
 * RoadPricing.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2007 by the members listed in the COPYING,        *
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

package org.matsim.contrib.roadpricing;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.groups.ReplanningConfigGroup.StrategySettings;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.ShutdownEvent;
import org.matsim.core.controler.events.StartupEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.ShutdownListener;
import org.matsim.core.controler.listener.StartupListener;
import org.matsim.core.gbl.Gbl;

import com.google.inject.Inject;

/**
 * Lets the drivers pay the tolls by means of the {@link RoadPricingTollCalculator}, and writes the toll statistics to the log
 * and the schemes to the output directory.
 *
 * @author mrieser
 */
class RoadPricingControllerListener implements StartupListener, IterationEndsListener, ShutdownListener {

	final static private Logger log = LogManager.getLogger(RoadPricingControllerListener.class);

	private final RoadPricingSchemes schemes;
	private final Scenario scenario;
	private final RoadPricingTollCalculator tollCalculator;
	private final OutputDirectoryHierarchy controllerIO;

	@Inject
	RoadPricingControllerListener(RoadPricingSchemes schemes, TollCosts tollCosts, Scenario scenario, EventsManager events, OutputDirectoryHierarchy controllerIO) {
		this.schemes = schemes;
		this.scenario = scenario;
		this.tollCalculator = new RoadPricingTollCalculator(scenario, tollCosts, events);
		this.controllerIO = controllerIO;
		Gbl.printBuildInfo("RoadPricing", "/org.matsim.contrib/roadpricing/revision.txt");
	}

	@Override
	public void notifyStartup(final StartupEvent event) {
		boolean hasStrategy = this.scenario.getConfig().replanning().getStrategySettings().stream()
			.map(StrategySettings::getStrategyName).anyMatch(RoadPricingModule.RE_ROUTE_AREA_TOLL::equals);
		boolean hasAreaTolls = this.schemes.getTollSchemes().values().stream().anyMatch(s -> RoadPricingScheme.TOLL_TYPE_AREA.equals(s.getType()));
		if (hasAreaTolls && !hasStrategy) {
			log.warn("There is an area toll, but the strategy \"{}\" is not used. The other re-routing strategies always avoid"
				+ " areas with a toll if possible, no matter how low the toll is.", RoadPricingModule.RE_ROUTE_AREA_TOLL);
		}
	}

	@Override
	public void notifyIterationEnds(final IterationEndsEvent event) {
		for (String id : this.tollCalculator.getTollSchemeIds()) {
			log.info("Toll scheme \"{}\": {} people paid a total of {} monetary units.", id,
				this.tollCalculator.getNumberOfPayers(id), this.tollCalculator.getTotalToll(id));
		}
		log.info("The sum of all paid tolls : " + this.tollCalculator.getTotalToll() + " monetary units.");
		log.info("The number of people who paid toll : " + this.tollCalculator.getNumberOfPayers());
		log.info("The average paid trip length : " + this.tollCalculator.getAverageTolledDistance() + " m.");
	}

	@Override
	public void notifyShutdown(ShutdownEvent event) {
		// custom toll costs cannot be written, only the schemes they might be based on
		if (!this.schemes.getTollSchemes().isEmpty()) {
			new RoadPricingWriterXMLv2(this.schemes).writeFile(this.controllerIO.getOutputFilename("output_toll.xml.gz"));
		}
	}

}
