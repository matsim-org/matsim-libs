/* *********************************************************************** *
 * project: org.matsim.*
 * RoadPricingUtils.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2009 by the members listed in the COPYING,        *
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

import java.util.Map;
import java.util.Optional;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.config.ConfigUtils;
import org.matsim.vehicles.Vehicle;

/**
 * Utility to access the road pricing schemes of a scenario.
 * <p>
 * All schemes are stored in the {@link RoadPricingSchemes} of the scenario. Custom implementations of {@link RoadPricingScheme},
 * e.g. {@link RoadPricingSchemeUsingTollFactor}, can be added with {@link RoadPricingSchemes#addTollScheme(RoadPricingScheme)}.
 *
 * @author jwjoubert
 */
public class RoadPricingUtils {

	private static final Logger log = LogManager.getLogger(RoadPricingUtils.class);

	public static RoadPricingConfigGroup createConfigGroup() {
		return new RoadPricingConfigGroup();
	}

	/**
	 * This method will fail if it is not there.
	 */
	public static RoadPricingSchemes getRoadPricingSchemes( Scenario sc ) {
		if ( sc.getScenarioElement( RoadPricingSchemes.ELEMENT_NAME ) == null ) {
			throw new RuntimeException( "\n\ncannot retrieve RoadPricingSchemes from scenario; typical ways to resolve" +
				"that are to call RoadPricingUtils.loadRoadPricingSchemes... " +
				" or RoadPricingUtils.addOrGetRoadPricingSchemes... " +
				"or RoadPricingUtils.addRoadPricingSchemes... early enough.");
		}
		return (RoadPricingSchemes) sc.getScenarioElement(RoadPricingSchemes.ELEMENT_NAME);
	}

	/** @return the road pricing schemes of the scenario. If there are none, empty ones are added to the scenario first. */
	public static RoadPricingSchemes addOrGetRoadPricingSchemes(Scenario scenario) {
		if (scenario.getScenarioElement(RoadPricingScheme.ELEMENT_NAME) != null) {
			throw new IllegalStateException("The scenario element \"" + RoadPricingScheme.ELEMENT_NAME + "\" is not supported anymore and would be ignored."
				+ " Please use RoadPricingUtils.addOrGetRoadPricingSchemes(scenario).addTollScheme(scheme) to add a scheme to the scenario.");
		}
		RoadPricingSchemes schemes = (RoadPricingSchemes) scenario.getScenarioElement(RoadPricingSchemes.ELEMENT_NAME);
		if (schemes == null) {
			schemes = new RoadPricingSchemes();
			scenario.addScenarioElement(RoadPricingSchemes.ELEMENT_NAME, schemes);
		}
		return schemes;
	}

	public static void addRoadPricingSchemes(Scenario scenario, RoadPricingSchemes roadPricingSchemes) {
		scenario.addScenarioElement(RoadPricingSchemes.ELEMENT_NAME, roadPricingSchemes);
	}

	public static boolean hasRoadPricingSchemes(Scenario scenario) {
		RoadPricingSchemes schemes = (RoadPricingSchemes) scenario.getScenarioElement(RoadPricingSchemes.ELEMENT_NAME);
		if (schemes == null) {
			return false;
		}
		return !schemes.getTollSchemes().isEmpty();
	}

	/**
	 * To be used by code that only supports a single scheme.
	 *
	 * @return the only toll scheme of the {@link RoadPricingSchemes}
	 * @throws IllegalStateException if the scenario contains no toll scheme, or more than one
	 */
	@Deprecated(since = "2026.12")
	public static RoadPricingScheme getRoadPricingScheme(Scenario sc) {
		RoadPricingSchemes schemes = addOrGetRoadPricingSchemes(sc);
		if (schemes.getTollSchemes().isEmpty()) {
			throw new IllegalStateException("The scenario does not contain a road pricing scheme. Typical ways to resolve this are to call"
				+ " RoadPricingUtils.loadRoadPricingSchemesAccordingToRoadPricingConfig or to add toll schemes to"
				+ " RoadPricingUtils.addOrGetRoadPricingSchemes early enough.");
		}
		return getSingleTollScheme(schemes);
	}

	/**
	 * @return the only toll scheme of the {@link RoadPricingSchemes}, or empty if there is none
	 * @throws IllegalStateException if the scenario contains more than one toll scheme
	 * @deprecated since 2026.12, a scenario can contain multiple toll schemes. Use {@link #addOrGetRoadPricingSchemes(Scenario)}
	 * 	and {@link RoadPricingSchemes#getTollSchemes()} instead.
	 */
	@Deprecated(since = "2026.12")
	public static Optional<RoadPricingScheme> findRoadPricingScheme(Scenario sc) {
		return addOrGetRoadPricingSchemes(sc).getTollSchemes().isEmpty() ? Optional.empty() : Optional.of(getRoadPricingScheme(sc));
	}

	/**
	 * Adds the scheme to the {@link RoadPricingSchemes} of the scenario, in addition to the toll schemes that are already there.
	 * Only a toll scheme with the same name is replaced.
	 *
	 * @deprecated since 2026.12, use {@link #addOrGetRoadPricingSchemes(Scenario)} and
	 * 	{@link RoadPricingSchemes#addTollScheme(RoadPricingScheme)} instead.
	 */
	@Deprecated(since = "2026.12")
	public static void addRoadPricingScheme(Scenario scenario, RoadPricingScheme roadPricingScheme) {
		addOrGetRoadPricingSchemes(scenario).addTollScheme(roadPricingScheme);
	}

	/** @return the only toll scheme, to be used where only the default costs of a single scheme are supported. */
	static TollScheme getSingleTollScheme(RoadPricingSchemes schemes) {
		Map<String, TollScheme> tollSchemes = schemes.getTollSchemes();
		if (tollSchemes.size() != 1) {
			throw new IllegalStateException("Exactly one toll scheme is required here, but there are " + tollSchemes.size() + ": "
				+ tollSchemes.keySet() + ". Only the RoadPricingModule supports multiple toll schemes.");
		}
		TollScheme tollScheme = tollSchemes.values().iterator().next();
		if (tollScheme.hasVehicleTypeCosts()) {
			log.warn("The toll scheme \"{}\" has costs for specific vehicle types, but only the default costs are considered here.", tollScheme.getId());
		}
		return tollScheme;
	}

	/** Reads the file specified in the {@link RoadPricingConfigGroup} and adds its contents to the schemes of the scenario. */
	public static RoadPricingSchemes loadRoadPricingSchemesAccordingToRoadPricingConfig(Scenario scenario) {
		RoadPricingSchemes schemes = addOrGetRoadPricingSchemes(scenario);
		RoadPricingConfigGroup rpConfig = ConfigUtils.addOrGetModule(scenario.getConfig(), RoadPricingConfigGroup.class);
		new MatsimRoadPricingReader(schemes).readFile(rpConfig.getTollLinksFile());
		return schemes;
	}

	public static RoadPricingSchemes.Cost getLinkCostInfo(RoadPricingSchemes schemes, Id<Link> linkId, double time, Id<Person> personId, Id<Vehicle> vehicleId) {
		for (RoadPricingScheme scheme : schemes.getTollSchemes().values()) {
			RoadPricingSchemes.Cost cost = scheme.getLinkCostInfo(linkId, time, personId, vehicleId);
			if (cost != null) {
				return cost;
			}
		}
		return null;
	}

}
