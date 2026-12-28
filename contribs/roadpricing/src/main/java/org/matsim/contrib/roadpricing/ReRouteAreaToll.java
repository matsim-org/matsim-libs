/*
 *  *********************************************************************** *
 *  * project: org.matsim.*
 *  * ReRouteAreaToll.java
 *  *                                                                         *
 *  * *********************************************************************** *
 *  *                                                                         *
 *  * copyright       : (C) 2015 by the members listed in the COPYING, *
 *  *                   LICENSE and WARRANTY file.                            *
 *  * email           : info at matsim dot org                                *
 *  *                                                                         *
 *  * *********************************************************************** *
 *  *                                                                         *
 *  *   This program is free software; you can redistribute it and/or modify  *
 *  *   it under the terms of the GNU General Public License as published by  *
 *  *   the Free Software Foundation; either version 2 of the License, or     *
 *  *   (at your option) any later version.                                   *
 *  *   See also COPYING, LICENSE and WARRANTY file                           *
 *  *                                                                         *
 *  * ***********************************************************************
 */

package org.matsim.contrib.roadpricing;

import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.population.algorithms.PlanAlgorithm;
import org.matsim.core.replanning.PlanStrategy;
import org.matsim.core.replanning.PlanStrategyImpl;
import org.matsim.core.replanning.modules.AbstractMultithreadedModule;
import org.matsim.core.replanning.selectors.RandomPlanSelector;
import org.matsim.core.router.TripRouter;
import org.matsim.core.utils.timing.TimeInterpretation;

import com.google.inject.Inject;
import com.google.inject.Provider;

 class ReRouteAreaToll implements Provider<PlanStrategy> {

	private final Config config;
	private final TollCosts tollCosts;
	private final Scenario scenario;
	private Provider<TripRouter> tripRouterFactory;
	private final TimeInterpretation timeInterpretation;
//	private final Provider<PlansCalcRouteWithTollOrNot> factory;

	@Inject ReRouteAreaToll(Config config, TollCosts tollCosts, Scenario scenario, Provider<TripRouter> tripRouterFactory, TimeInterpretation timeInterpretation) {
		this.config = config;
//		this.factory = factory;
		this.tollCosts = tollCosts;
		this.scenario = scenario;
		this.tripRouterFactory = tripRouterFactory;
		this.timeInterpretation = timeInterpretation;
	}

	@Override
	public PlanStrategy get() {
		PlanStrategyImpl.Builder builder = new PlanStrategyImpl.Builder(new RandomPlanSelector<>());
		builder.addStrategyModule(new AbstractMultithreadedModule(config.global()) {
			@Override
			public PlanAlgorithm getPlanAlgoInstance() {
				return new PlansCalcRouteWithTollOrNot(tollCosts, scenario, tripRouterFactory, timeInterpretation) ;
			}
		});
		return builder.build();
	}
}
