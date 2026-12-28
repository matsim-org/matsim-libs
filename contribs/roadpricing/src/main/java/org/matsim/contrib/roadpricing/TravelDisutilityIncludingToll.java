/* *********************************************************************** *
 * project: org.matsim.*
 * TollTravelCostCalculator.java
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
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.LinkTolls.LinkToll;
import org.matsim.contrib.roadpricing.LinkTolls.TollType;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostRef;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.config.Config;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;

/**
 * Calculates the travel disutility for links, including tolls. This is another travel disutility plus the tolls, considering
 * the type of the vehicle.
 * <p>
 * An area toll is paid only once, so its costs cannot be assigned to single links. Instead, links with an area toll get a very
 * high disutility, so that they are only used if there is no other way.
 *
 * @author mrieser
 * @see RoadPricingTravelDisutilityFactory
 */
class TravelDisutilityIncludingToll implements TravelDisutility {

	private static final Logger log = LogManager.getLogger(TravelDisutilityIncludingToll.class);

	/** In monetary units per link. It is finite, as there might be no other way than through the area. */
	private static final double AREA_TOLL_PENALTY = 1000.0;

	private final TravelDisutility normalTravelDisutility;
	private final LinkTolls linkTolls;
	private final double marginalUtilityOfMoney;
	private final double sigma;
	private final boolean avoidAreaTolls;

	private boolean warnedAboutMissingVehicle = false;

	/**
	 * The tolls are not randomized.
	 *
	 * @param normalTravelDisutility the travel disutility the tolls are added to
	 * @throws IllegalArgumentException if the type of the scheme is not supported, or if there are negative tolls
	 */
	public TravelDisutilityIncludingToll(TravelDisutility normalTravelDisutility, RoadPricingScheme scheme, Config config) {
		this(normalTravelDisutility, scheme, config.scoring().getMarginalUtilityOfMoney(), 0.0);
	}

	/**
	 * @param normalTravelDisutility the travel disutility the tolls are added to
	 * @param sigma if it is not 0, the tolls are multiplied with the random value the normal travel disutility uses for the person.
	 * 	So it must be 0 if the normal travel disutility is not randomized.
	 * @throws IllegalArgumentException if the type of the scheme is not supported, or if there are negative tolls
	 */
	public TravelDisutilityIncludingToll(TravelDisutility normalTravelDisutility, RoadPricingScheme scheme, double marginalUtilityOfMoney, double sigma) {
		this(normalTravelDisutility, LinkTolls.of(scheme), marginalUtilityOfMoney, sigma, true);
		checkSchemes(this.linkTolls.getSchemes());
	}

	/**
	 * Adds the tolls of all toll schemes. The tolls are not randomized.
	 *
	 * @param normalTravelDisutility the travel disutility the tolls are added to
	 * @throws IllegalArgumentException if the type of a toll scheme is not supported, or if there are negative tolls
	 */
	public TravelDisutilityIncludingToll(TravelDisutility normalTravelDisutility, RoadPricingSchemes schemes, Config config) {
		this(normalTravelDisutility, schemes, config.scoring().getMarginalUtilityOfMoney(), 0.0);
	}

	/**
	 * Adds the tolls of all toll schemes.
	 *
	 * @param normalTravelDisutility the travel disutility the tolls are added to
	 * @param sigma if it is not 0, the tolls are multiplied with the random value the normal travel disutility uses for the person.
	 * 	So it must be 0 if the normal travel disutility is not randomized.
	 * @throws IllegalArgumentException if the type of a toll scheme is not supported, or if there are negative tolls
	 */
	public TravelDisutilityIncludingToll(TravelDisutility normalTravelDisutility, RoadPricingSchemes schemes, double marginalUtilityOfMoney, double sigma) {
		this(normalTravelDisutility, new LinkTolls(schemes), marginalUtilityOfMoney, sigma, true);
		checkSchemes(schemes);
	}

	/**
	 * Does not check the schemes, as this would be repeated for every router. Call {@link #checkSchemes(RoadPricingSchemes)} once instead.
	 *
	 * @param avoidAreaTolls whether areas with a toll should be avoided. If <code>false</code>, the area tolls are not considered at all.
	 */
	TravelDisutilityIncludingToll(TravelDisutility normalTravelDisutility, LinkTolls linkTolls, double marginalUtilityOfMoney, double sigma, boolean avoidAreaTolls) {
		this.normalTravelDisutility = normalTravelDisutility;
		this.linkTolls = linkTolls;
		this.marginalUtilityOfMoney = marginalUtilityOfMoney;
		this.sigma = sigma;
		this.avoidAreaTolls = avoidAreaTolls;
	}

	/** @throws IllegalArgumentException if there are negative tolls */
	static void checkSchemes(RoadPricingSchemes schemes) {
		for (TollScheme tollScheme : schemes.getTollSchemes().values()) {
			for (LinkGroup linkGroup : tollScheme.getLinkGroups()) {
				for (CostRef costRef : linkGroup.getCostRefs()) {
					for (Cost cost : costRef.costScheme().getCosts()) {
						if (cost.amount * costRef.factor() < 0) {
							// the minimum travel disutility would be too high, resulting in wrong routes
							throw new IllegalArgumentException("The routing does not support negative tolls, but tollScheme \""
								+ tollScheme.getId() + "\" contains one: " + cost + " factor: " + costRef.factor());
						}
					}
				}
			}
		}
	}

	@Override
	public double getLinkTravelDisutility(Link link, double time, Person person, Vehicle vehicle) {
		// must be called first, as it sets the random value for the person
		double disutility = this.normalTravelDisutility.getLinkTravelDisutility(link, time, person, vehicle);

		double toll = 0.0;
		double penalty = 0.0;
		for (LinkToll linkToll : this.linkTolls.get(link.getId())) {
			if (linkToll.type() == TollType.AREA && !this.avoidAreaTolls) {
				continue;
			}
			if (vehicle == null && linkToll.dependsOnVehicleType()) {
				warnAboutMissingVehicle(linkToll);
			}
			Id<VehicleType> vehicleTypeId = vehicle == null ? null : vehicle.getType().getId();
			double amount = linkToll.getTypicalAmount(link, time, vehicleTypeId);
			if (linkToll.type() != TollType.AREA) {
				toll += amount;
			} else if (amount != 0.0) {
				penalty = AREA_TOLL_PENALTY;
			}
		}
		// the penalty is not randomized, as small random values would make it ineffective
		disutility += penalty * this.marginalUtilityOfMoney;
		if (toll == 0.0) {
			return disutility;
		}

		double randomFactor = this.sigma != 0.0 ? (double) person.getCustomAttributes().get("logNormalRnd") : 1.0;
		return disutility + toll * this.marginalUtilityOfMoney * randomFactor;
	}

	@Override
	public double getLinkMinimumTravelDisutility(Link link) {
		// tolls are never negative, and there might be times or vehicle types without a toll
		return this.normalTravelDisutility.getLinkMinimumTravelDisutility(link);
	}

	private void warnAboutMissingVehicle(LinkToll linkToll) {
		if (!this.warnedAboutMissingVehicle) {
			this.warnedAboutMissingVehicle = true;
			log.warn("Routing without a vehicle, although the toll of tollScheme \"{}\" depends on the vehicle type. "
				+ "Using the default costs where available, otherwise no toll is considered. "
				+ "This message is only shown once, other toll schemes might be affected as well.", linkToll.tollSchemeId());
		}
	}

}
