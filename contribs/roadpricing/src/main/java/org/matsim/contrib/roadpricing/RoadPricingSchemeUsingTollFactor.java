/* *********************************************************************** *
 * project: kai
 * GautengRoadPricingScheme.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2012 by the members listed in the COPYING,        *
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
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.vehicles.Vehicle;

import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @author nagel
 * @deprecated since 2026.12, implement {@link TollCosts} instead. See {@link org.matsim.contrib.roadpricing.run.RunRoadPricingUsingTollFactorExample}.
 */
@Deprecated(since = "2026.12")
public final class RoadPricingSchemeUsingTollFactor implements RoadPricingScheme {
	// needs to be public. kai, sep'14

	@SuppressWarnings("unused")
	private static final Logger log = LogManager.getLogger(RoadPricingSchemeUsingTollFactor.class);

	private RoadPricingScheme delegate;
	private final TollFactor tollFactor;

	public RoadPricingSchemeUsingTollFactor(RoadPricingScheme scheme, TollFactor tollFactor) {
		this.delegate = scheme;
		this.tollFactor = tollFactor;

	}

	/**
	 *  @param pricingSchemeFileName the absolute path to the road pricing filename.
	 *                              It is important that this must be <i>absolute</i>
	 *                              as we do not have the {@link org.matsim.core.config.Config}
	 *                              to provide context.
	 * @param tollFactor the implementation instance of toll factors.
	 * @param scenario
	 */
	private RoadPricingSchemeUsingTollFactor(URL pricingSchemeFileName, TollFactor tollFactor, Scenario scenario ) {

		// read the road pricing scheme from file
		RoadPricingSchemes schemes = RoadPricingUtils.addOrGetRoadPricingSchemes(scenario);
		new MatsimRoadPricingReader(schemes).readURL(pricingSchemeFileName);
		this.delegate = RoadPricingUtils.getSingleTollScheme(schemes);
		this.tollFactor = tollFactor;

	}

	public static RoadPricingSchemeUsingTollFactor createAndRegisterRoadPricingSchemeUsingTollFactor(URL pricingSchemeFileName, TollFactor tollFactor,
																																			 Scenario scenario ){
		return new RoadPricingSchemeUsingTollFactor( pricingSchemeFileName, tollFactor, scenario );
		// yy todo: inline constructor. kai, jul'19
	}

	@Override
	public String getDescription() {
		return delegate.getDescription();
	}

	@Override
	public Cost getLinkCostInfo(Id<Link> linkId, double time, Id<Person> personId, Id<Vehicle> vehicleId) {
		Cost baseToll = delegate.getLinkCostInfo(linkId, time, personId, vehicleId);
		if (baseToll == null) {
			return null;
		}
		final double tollFactorVal = tollFactor.getTollFactor(personId, vehicleId, linkId, time);
		return new Cost(baseToll.startTime, baseToll.endTime, baseToll.amount * tollFactorVal);
	}

	@Override
	public Cost getTypicalLinkCostInfo(Id<Link> linkId, double time) {
		return delegate.getTypicalLinkCostInfo(linkId, time);
	}

	@Override
	public Set<Id<Link>> getTolledLinkIds() {
		return delegate.getTolledLinkIds();
	}

	@Override
	public String getName() {
		return delegate.getName();
	}

	@Override
	public String getType() {
		return delegate.getType();
	}

	@Override
	public Iterable<Cost> getTypicalCosts() {
		return delegate.getTypicalCosts();
	}

	@Override
	public Map<Id<Link>, List<Cost>> getTypicalCostsForLink() {
		return delegate.getTypicalCostsForLink();
	}

}
