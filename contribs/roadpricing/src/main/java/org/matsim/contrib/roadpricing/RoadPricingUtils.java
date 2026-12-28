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

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.MutableScenario;
import org.matsim.vehicles.Vehicle;

/**
 * Utility to access the road pricing schemes of a scenario.
 * <p>
 * All schemes are stored in the {@link RoadPricingSchemes} of the scenario. Use {@link #setTollCosts(Scenario, TollCosts)} to customize
 * the tolls.
 *
 * @author jwjoubert
 */
public class RoadPricingUtils {

	private static final String TOLL_COSTS = "tollCosts";

	/** Remembers the scheme for code that does not support {@link TollCosts}. */
	private record TollCostsOfScheme(RoadPricingScheme scheme, TollCosts delegate) implements TollCosts {
		@Override
		public List<Toll> getTolls(Link link, double time, Person driver, Vehicle vehicle) {
			return this.delegate.getTolls(link, time, driver, vehicle);
		}
	}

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
				+ " Please use RoadPricingUtils.addOrGetRoadPricingSchemes(scenario), or RoadPricingUtils.setTollCosts(scenario, tollCosts) for custom tolls.");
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
	 * @return the scheme added with {@link #addRoadPricingScheme}, otherwise the only toll scheme of the {@link RoadPricingSchemes}
	 * @throws IllegalStateException if the scenario contains no toll scheme, or more than one
	 */
	@Deprecated(since = "2026.12")
	public static RoadPricingScheme getRoadPricingScheme(Scenario sc) {
		if (sc.getScenarioElement(TOLL_COSTS) instanceof TollCostsOfScheme tollCosts) {
			return tollCosts.scheme;
		}
		RoadPricingSchemes schemes = addOrGetRoadPricingSchemes(sc);
		if (schemes.getTollSchemes().isEmpty()) {
			throw new IllegalStateException("The scenario does not contain a road pricing scheme. Typical ways to resolve this are to call"
				+ " RoadPricingUtils.loadRoadPricingSchemesAccordingToRoadPricingConfig or to add toll schemes to"
				+ " RoadPricingUtils.addOrGetRoadPricingSchemes early enough.");
		}
		return getSingleTollScheme(schemes);
	}

	/**
	 * @return the same as {@link #getRoadPricingScheme(Scenario)}, or empty if there is no toll scheme
	 * @throws IllegalStateException if the scenario contains more than one toll scheme
	 * @deprecated since 2026.12, a scenario can contain multiple toll schemes. Use {@link #addOrGetRoadPricingSchemes(Scenario)}
	 * 	and {@link RoadPricingSchemes#getTollSchemes()} instead.
	 */
	@Deprecated(since = "2026.12")
	public static Optional<RoadPricingScheme> findRoadPricingScheme(Scenario sc) {
		boolean hasScheme = sc.getScenarioElement(TOLL_COSTS) instanceof TollCostsOfScheme || !addOrGetRoadPricingSchemes(sc).getTollSchemes().isEmpty();
		return hasScheme ? Optional.of(getRoadPricingScheme(sc)) : Optional.empty();
	}

	/**
	 * Uses the tolls of this scheme instead of the {@link RoadPricingSchemes} of the scenario.
	 *
	 * @deprecated since 2026.12, use {@link #addOrGetRoadPricingSchemes(Scenario)} to add toll schemes, or
	 * 	{@link #setTollCosts(Scenario, TollCosts)} for custom tolls.
	 */
	@Deprecated(since = "2026.12")
	public static void addRoadPricingScheme(Scenario scenario, RoadPricingScheme roadPricingScheme) {
		scenario.addScenarioElement(TOLL_COSTS, new TollCostsOfScheme(roadPricingScheme, asTollCosts(roadPricingScheme)));
	}

	/** Uses custom tolls instead of the ones of the {@link RoadPricingSchemes} in the scenario. */
	public static void setTollCosts(Scenario scenario, TollCosts tollCosts) {
		if (hasCustomTollCosts(scenario)) {
			((MutableScenario) scenario).removeScenarioElement(TOLL_COSTS);
		}
		scenario.addScenarioElement(TOLL_COSTS, tollCosts);
	}

	/** @return whether custom tolls are used, see {@link #setTollCosts(Scenario, TollCosts)} */
	public static boolean hasCustomTollCosts(Scenario scenario) {
		return scenario.getScenarioElement(TOLL_COSTS) != null;
	}

	/**
	 * @return the custom toll costs of the scenario, or by default the ones of its current {@link RoadPricingSchemes}. The file
	 * 	specified in the {@link RoadPricingConfigGroup} is not read, see {@link #loadRoadPricingSchemesAccordingToRoadPricingConfig(Scenario)}.
	 */
	public static TollCosts getTollCosts(Scenario scenario) {
		return hasCustomTollCosts(scenario) ? (TollCosts) scenario.getScenarioElement(TOLL_COSTS)
			: new SchemeTollCosts(addOrGetRoadPricingSchemes(scenario));
	}

	/**
	 * Converts custom implementations of {@link RoadPricingScheme}. They only get the ids of persons that are part of the population and
	 * of vehicles that are part of the scenario.
	 *
	 * @throws IllegalArgumentException if the type of the scheme is not supported
	 */
	@Deprecated(since = "2026.12")
	public static TollCosts asTollCosts(RoadPricingScheme scheme) {
		if (scheme instanceof TollScheme tollScheme) {
			return new SchemeTollCosts(List.of(tollScheme));
		}
		SchemeTollCosts.checkType(scheme);
		return (link, time, driver, vehicle) -> {
			Cost cost = scheme.getLinkCostInfo(link.getId(), time, driver == null ? null : driver.getId(), vehicle == null ? null : vehicle.getId());
			return cost == null ? List.of() : List.of(SchemeTollCosts.createToll(scheme, cost.amount, link));
		};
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

}
