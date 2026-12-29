/*
 *  *********************************************************************** *
 *  * project: org.matsim.*
 *  * Builder.java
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

import org.matsim.core.config.Config;
import org.matsim.core.config.groups.ControllerConfigGroup.RoutingAlgorithmType;
import org.matsim.core.router.costcalculators.RandomizingTimeDistanceTravelDisutilityFactory;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;

/**
 * Creates a {@link TravelDisutilityIncludingToll}, which adds the tolls of all toll schemes to another travel disutility.
 * <p>
 * An area toll is paid only once, so its costs cannot be assigned to single links. Instead, links with an area toll get a very
 * high disutility, so that they are only used if there is no other way. The strategy {@link ReRouteAreaToll} compares the resulting
 * route to the one where the area toll is paid.
 * <p>
 * If the other travel disutility is a randomizing one, the tolls are randomized with the same value per person.
 */
public final class RoadPricingTravelDisutilityFactory implements TravelDisutilityFactory {

	private final TravelDisutilityFactory delegate;
	private final TollCosts tollCosts;
	private final double marginalUtilityOfMoney;
	private final boolean avoidAreaTolls;
	private double sigma = 3.0;

	/**
	 * Adds the tolls of all toll schemes.
	 *
	 * @param delegate creates the travel disutility the tolls are added to
	 */
	public RoadPricingTravelDisutilityFactory(TravelDisutilityFactory delegate, RoadPricingSchemes schemes, double marginalUtilityOfMoney) {
		this(delegate, new SchemeTollCosts(schemes), marginalUtilityOfMoney, true);
	}

	/**
	 * Adds the tolls of all toll schemes.
	 *
	 * @param delegate creates the travel disutility the tolls are added to
	 */
	public RoadPricingTravelDisutilityFactory(TravelDisutilityFactory delegate, RoadPricingSchemes schemes, Config config) {
		this(delegate, schemes, config.scoring().getDefaultMarginalUtilityOfMoney());
		checkConfig(config);
	}

	/** @param delegate creates the travel disutility the tolls are added to */
	public RoadPricingTravelDisutilityFactory(TravelDisutilityFactory delegate, TollCosts tollCosts, double marginalUtilityOfMoney) {
		this(delegate, tollCosts, marginalUtilityOfMoney, true);
	}

	/**
	 * Uses the randomness specified in the config, if the delegate is randomized.
	 *
	 * @param delegate creates the travel disutility the tolls are added to
	 * @param avoidAreaTolls whether areas with a toll should be avoided. If <code>false</code>, the area tolls are not considered at all.
	 * @throws IllegalArgumentException if the routing algorithm or link-to-link routing is not supported
	 */
	RoadPricingTravelDisutilityFactory(TravelDisutilityFactory delegate, TollCosts tollCosts, Config config, boolean avoidAreaTolls) {
		this(delegate, tollCosts, config.scoring().getMarginalUtilityOfMoney(), avoidAreaTolls);
		checkConfig(config);
		this.sigma = delegate instanceof RandomizingTimeDistanceTravelDisutilityFactory ? config.routing().getRoutingRandomness() : 0.0;
	}

	private RoadPricingTravelDisutilityFactory(TravelDisutilityFactory delegate, TollCosts tollCosts, double marginalUtilityOfMoney, boolean avoidAreaTolls) {
		this.delegate = delegate;
		this.tollCosts = tollCosts;
		this.marginalUtilityOfMoney = marginalUtilityOfMoney;
		this.avoidAreaTolls = avoidAreaTolls;
	}

	/** Set this to 0 if the other travel disutility is not randomized. */
	public void setSigma(double sigma) {
		this.sigma = sigma;
	}

	private static void checkConfig(Config config) {
		if (config.controller().getRoutingAlgorithmType() == RoutingAlgorithmType.CHRouter) {
			throw new IllegalArgumentException("The routing algorithm " + RoutingAlgorithmType.CHRouter
				+ " only considers travel times and would ignore all tolls. Please use another one, e.g. " + RoutingAlgorithmType.SpeedyALT + ".");
		}
		if (config.controller().isLinkToLinkRoutingEnabled()) {
			throw new IllegalArgumentException("Link-to-link routing uses an inverted network with different link ids, so the tolls cannot be assigned to the links."
				+ " Please disable it (enableLinkToLinkRouting) to use road pricing.");
		}
	}

	@Override
	public TravelDisutility createTravelDisutility(TravelTime timeCalculator) {
		if (this.sigma != 0.0 && !(this.delegate instanceof RandomizingTimeDistanceTravelDisutilityFactory)) {
			throw new IllegalStateException("The tolls can only be randomized if the other travel disutility is randomized as well. Please use setSigma(0).");
		}
		return new TravelDisutilityIncludingToll(this.delegate.createTravelDisutility(timeCalculator), this.tollCosts,
			this.marginalUtilityOfMoney, this.sigma, this.avoidAreaTolls);
	}

}
