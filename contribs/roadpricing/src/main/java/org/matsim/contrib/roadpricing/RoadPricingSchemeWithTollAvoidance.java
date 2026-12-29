/* *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2019 by the members listed in the COPYING,        *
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

import java.util.List;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.vehicles.Vehicle;

/**
 * Tolls that are subject to person-specific avoidance: Drivers with the attribute '<code>toll_evader</code>' set to
 * <code>true</code> do not pay. This is also an example of how to customize {@link TollCosts}:
 * <pre>{@code
 * TollCosts base = RoadPricingUtils.getTollCosts(scenario);
 * RoadPricingUtils.setTollCosts(scenario, new RoadPricingSchemeWithTollAvoidance(base));
 * }</pre>
 */
public class RoadPricingSchemeWithTollAvoidance implements TollCosts {
	public static final String ATTR_AVOIDANCE = "toll_evader";

	private final TollCosts delegate;

	public RoadPricingSchemeWithTollAvoidance(TollCosts delegate) {
		this.delegate = delegate;
	}

	@Override
	public List<Toll> getTolls(Link link, double time, Person driver, Vehicle vehicle) {
		if (driver != null && Boolean.TRUE.equals(driver.getAttributes().getAttribute(ATTR_AVOIDANCE))) {
			return List.of();
		}
		return this.delegate.getTolls(link, time, driver, vehicle);
	}

}
