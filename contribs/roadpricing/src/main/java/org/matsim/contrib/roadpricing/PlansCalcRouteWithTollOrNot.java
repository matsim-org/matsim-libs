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
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.roadpricing.TollCosts.Toll;
import org.matsim.core.population.algorithms.PlanAlgorithm;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.PlanRouter;
import org.matsim.core.router.TripRouter;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;

import com.google.inject.Provider;

/**
 * Calculates the routes of a plan twice, once paying the area tolls and once avoiding the areas, and keeps the better option.
 * If there are multiple area tolls, either all or none of them are avoided. Without area tolls, this is an ordinary re-routing.
 */
class PlansCalcRouteWithTollOrNot implements PlanAlgorithm {

	private static final String PAID_TOLL_SUFFIX = "_with_payed_area_toll";

	private final TollCosts tollCosts;
	private final Scenario scenario;
	private final PlanRouter planRouter;

	PlansCalcRouteWithTollOrNot(TollCosts tollCosts, Scenario scenario, Provider<TripRouter> tripRouterProvider, TimeInterpretation timeInterpretation) {
		this.tollCosts = tollCosts;
		this.scenario = scenario;
		this.planRouter = new PlanRouter(tripRouterProvider.get(), timeInterpretation);
	}

	/** @return the routing mode that does not avoid the area tolls */
	static String getModeWithPaidToll(String networkMode) {
		return networkMode + PAID_TOLL_SUFFIX;
	}

	@Override
	public void run(final Plan plan) {
		// This calculates a best-response plan from the two options, paying area toll or not.
		// From what I understand, it may be simpler/better to just throw a coin and produce
		// one of the two options.
		replaceModesWithPaidTollModes(plan);
		this.planRouter.run(plan);
		double areaTolls = getAreaTolls(plan);
		double routeCostWithAreaToll = sumNetworkModeCosts(plan) + areaTolls * this.scenario.getConfig().scoring().getMarginalUtilityOfMoney();
		replacePaidTollModesWithModes(plan);
		if (areaTolls == 0.0) {
			return; // there is nothing to avoid
		}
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
		return TripStructureUtils.getLegs(plan).stream()
			.map(Leg::getRoute).filter(NetworkRoute.class::isInstance).map(NetworkRoute.class::cast)
			.mapToDouble(NetworkRoute::getTravelCost).sum();
	}

	/** @return the sum of the area tolls for the current routes of the plan, with each area being paid once per vehicle */
	private double getAreaTolls(Plan plan) {
		record AreaPerVehicle(String tollSchemeId, Id<Vehicle> vehicleId) {
		}
		Map<AreaPerVehicle, Double> tolls = new HashMap<>();
		for (Leg leg : TripStructureUtils.getLegs(plan)) {
			if (!(leg.getRoute() instanceof NetworkRoute route)) {
				continue;
			}
			// the time the vehicle gets to each link is not known, so use the higher toll of departure and arrival
			double departure = leg.getDepartureTime().seconds();
			double arrival = departure + route.getTravelTime().orElse(0.0);
			Vehicle vehicle = route.getVehicleId() == null ? null : VehicleUtils.findVehicle(route.getVehicleId(), this.scenario);
			Stream.concat(Stream.of(route.getStartLinkId(), route.getEndLinkId()), route.getLinkIds().stream()).forEach((Id<Link> linkId) -> {
				Link link = this.scenario.getNetwork().getLinks().get(linkId);
				for (double time : new double[]{departure, arrival}) {
					for (Toll toll : this.tollCosts.getTolls(link, time, plan.getPerson(), vehicle)) {
						if (toll.oncePerVehicle()) {
							tolls.merge(new AreaPerVehicle(toll.tollSchemeId(), route.getVehicleId()), toll.amount(), Math::max);
						}
					}
				}
			});
		}
		return tolls.values().stream().mapToDouble(Double::doubleValue).sum();
	}

}
