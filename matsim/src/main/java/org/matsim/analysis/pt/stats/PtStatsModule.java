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

import com.google.inject.Provides;
import com.google.inject.Singleton;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.AnalysisMainModeIdentifier;

/**
 * Writes {@code pt_customer_stats.csv} and {@code pt_vehicle_stats.csv}, the PT counterparts of the DRT stats files.
 * Installed when transit is simulated in the mobsim and {@code transit.writePtStats} is true (off by default).
 */
public final class PtStatsModule extends AbstractModule {

	@Override
	public void install() {
		addEventHandlerBinding().to(PtStatsCollector.class);
		bind(PtStatsControllerListener.class).in(Singleton.class);
		addControllerListenerBinding().to(PtStatsControllerListener.class);
	}

	@Provides
	@Singleton
	PtStatsCollector provideCollector(Scenario scenario, AnalysisMainModeIdentifier mainModeIdentifier) {
		return new PtStatsCollector(scenario.getNetwork(), scenario.getTransitSchedule(), mainModeIdentifier,
			getConfig().transit().getTransitModes(), getConfig().transit().getFarePartners());
	}
}
