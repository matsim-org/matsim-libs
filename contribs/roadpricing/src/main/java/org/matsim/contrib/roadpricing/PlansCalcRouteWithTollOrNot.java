/*
 *  *********************************************************************** *
 *  * project: org.matsim.*
 *  * PlansCalcRouteWithTollOrNot.java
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.roadpricing.LinkTolls.LinkToll;
import org.matsim.contrib.roadpricing.LinkTolls.TollType;
import org.matsim.core.population.algorithms.PlanAlgorithm;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.PlanRouter;
import org.matsim.core.router.TripRouter;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import com.google.inject.Provider;

/**
 * Calculates the routes of a plan twice, once paying the area tolls and once avoiding the areas, and keeps the better option.
 * If there are multiple area tolls, either all or none of them are avoided. Without area tolls, this is an ordinary re-routing.
 */
class PlansCalcRouteWithTollOrNot implements PlanAlgorithm {

	private static final String PAID_TOLL_SUFFIX = "_with_payed_area_toll";

	private final LinkTolls linkTolls;
	private final Scenario scenario;
	private final PlanRouter planRouter;

	PlansCalcRouteWithTollOrNot(LinkTolls linkTolls, Scenario scenario, Provider<TripRouter> tripRouterProvider, TimeInterpretation timeInterpretation) {
		this.linkTolls = linkTolls;
		this.scenario = scenario;
		this.planRouter = new PlanRouter(tripRouterProvider.get(), timeInterpretation);
	}

	/** @return the routing mode that does not avoid the area tolls */
	static String getModeWithPaidToll(String networkMode) {
		return networkMode + PAID_TOLL_SUFFIX;
	}

	@Override
	public void run(final Plan plan) {
		if (!this.linkTolls.hasAreaTolls()) {
			this.planRouter.run(plan);
			return;
		}

		// This calculates a best-response plan from the two options, paying area toll or not.
		// From what I understand, it may be simpler/better to just throw a coin and produce
		// one of the two options.
		replaceModesWithPaidTollModes(plan);
		this.planRouter.run(plan);
		double routeCostWithAreaToll = sumNetworkModeCosts(plan)
			+ getAreaTolls(plan) * this.scenario.getConfig().scoring().getMarginalUtilityOfMoney();
		replacePaidTollModesWithModes(plan);
		this.planRouter.run(plan);
		double routeCostWithoutAreaToll = sumNetworkModeCosts(plan);
		if (routeCostWithAreaToll < routeCostWithoutAreaToll) {
			replaceModesWithPaidTollModes(plan);
			this.planRouter.run(plan);
		}
	}

	// This most likely will not work for intermodal setups with car e.g. as access mode to pt and routing mode of the trip
	// something else than car.
	// However, it did not work before the switch to routing mode either. - gl-nov'19
	private void replaceModesWithPaidTollModes(Plan plan) {
		replaceRoutingModes(plan, mode ->
			this.scenario.getConfig().routing().getNetworkModes().contains(mode) ? getModeWithPaidToll(mode) : mode);
	}

	private static void replacePaidTollModesWithModes(Plan plan) {
		replaceRoutingModes(plan, mode ->
			mode.endsWith(PAID_TOLL_SUFFIX) ? mode.substring(0, mode.length() - PAID_TOLL_SUFFIX.length()) : mode);
	}

	private static void replaceRoutingModes(Plan plan, UnaryOperator<String> replacement) {
		for (Leg leg : TripStructureUtils.getLegs(plan)) {
			TripStructureUtils.setRoutingMode(leg, replacement.apply(TripStructureUtils.getRoutingMode(leg)));
		}
	}

	private static double sumNetworkModeCosts(Plan plan) {
		return getNetworkRoutes(plan).stream().mapToDouble(NetworkRoute::getTravelCost).sum();
	}

	/** @return the sum of the area tolls for the current routes of the plan, with each area being paid once per vehicle */
	private double getAreaTolls(Plan plan) {
		record AreaPerVehicle(String tollSchemeId, Id<Vehicle> vehicleId) {
		}
		Map<AreaPerVehicle, Double> tolls = new HashMap<>();
		for (NetworkRoute route : getNetworkRoutes(plan)) {
			Vehicle vehicle = route.getVehicleId() == null ? null : VehicleUtils.findVehicle(route.getVehicleId(), this.scenario);
			Id<VehicleType> vehicleTypeId = vehicle == null ? null : vehicle.getType().getId();
			Stream.concat(Stream.of(route.getStartLinkId(), route.getEndLinkId()), route.getLinkIds().stream()).forEach((Id<Link> linkId) -> {
				for (LinkToll linkToll : this.linkTolls.get(linkId)) {
					if (linkToll.type() == TollType.AREA) {
						tolls.merge(new AreaPerVehicle(linkToll.tollSchemeId(), route.getVehicleId()), linkToll.getMaximumAmount(linkId, vehicleTypeId), Math::max);
					}
				}
			});
		}
		return tolls.values().stream().mapToDouble(Double::doubleValue).sum();
	}

	private static List<NetworkRoute> getNetworkRoutes(Plan plan) {
		return TripStructureUtils.getLegs(plan).stream()
			.map(Leg::getRoute).filter(NetworkRoute.class::isInstance).map(NetworkRoute.class::cast).toList();
	}

}
