/* *********************************************************************** *
 * project: org.matsim.*
 * RoadPricingTollCalculator.java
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

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.PersonMoneyEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.events.handler.LinkEnterEventHandler;
import org.matsim.api.core.v01.events.handler.PersonArrivalEventHandler;
import org.matsim.api.core.v01.events.handler.VehicleEntersTrafficEventHandler;
import org.matsim.api.core.v01.events.handler.VehicleLeavesTrafficEventHandler;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.TollCosts.Toll;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.events.algorithms.Vehicle2DriverEventHandler;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;

/**
 * Lets the drivers pay the {@link TollCosts} of each link they enter, by creating a {@link PersonMoneyEvent}. The event contains
 * the id of the toll scheme as transaction partner.
 * <p>
 * Tolls that have to be paid once per vehicle, i.e. area tolls, are paid the first time the vehicle is on a link with such a toll.
 * Contrary to the other ones, this includes the link where a vehicle departs.
 * <p>
 * Transit vehicles do not pay any tolls, unless specified otherwise in the {@link RoadPricingConfigGroup}.
 *
 * @author mrieser
 */
public final class RoadPricingTollCalculator implements LinkEnterEventHandler, VehicleEntersTrafficEventHandler,
	VehicleLeavesTrafficEventHandler, PersonArrivalEventHandler {

	private final Scenario scenario;
	private final Network network;
	private final EventsManager events;
	private final TollCosts tollCosts;
	private final boolean exemptTransitVehicles;

	private final Vehicle2DriverEventHandler vehicle2Driver = new Vehicle2DriverEventHandler();
	/** The vehicles that are currently in traffic. The value is <code>null</code> if a vehicle is not part of the scenario. */
	private final Map<Id<Vehicle>, Vehicle> vehicles = new HashMap<>();
	/** The vehicles that already paid, per area toll scheme. */
	private final Map<String, Set<Id<Vehicle>>> paidAreaTolls = new HashMap<>();

	// statistics per toll scheme
	private final Map<String, Double> totalTolls = new HashMap<>();
	private final Map<String, Set<Id<Person>>> payers = new HashMap<>();

	// statistics about the distance on tolled links
	private final Map<Id<Person>, Double> tolledDistanceOfCurrentTrip = new HashMap<>();
	private double totalTolledDistance = 0.0;
	private int numberOfTolledTrips = 0;

	/** The calculator registers itself as event handler. */
	RoadPricingTollCalculator(Scenario scenario, TollCosts tollCosts, EventsManager events) {
		this.scenario = scenario;
		this.network = scenario.getNetwork();
		this.events = events;
		this.tollCosts = tollCosts;
		this.exemptTransitVehicles = ConfigUtils.addOrGetModule(scenario.getConfig(), RoadPricingConfigGroup.class).isExemptTransitVehiclesFromTolls();
		events.addHandler(this);
	}

	@Override
	public void reset(int iteration) {
		this.vehicle2Driver.reset(iteration);
		this.vehicles.clear();
		this.paidAreaTolls.clear();
		this.totalTolls.clear();
		this.payers.clear();
		this.tolledDistanceOfCurrentTrip.clear();
		this.totalTolledDistance = 0.0;
		this.numberOfTolledTrips = 0;
	}

	/** @return the ids of the toll schemes for which at least one toll was paid in the current iteration */
	Set<String> getTollSchemeIds() {
		return new TreeSet<>(this.totalTolls.keySet());
	}

	/** @return the sum of all tolls paid in the current iteration for the given toll scheme */
	double getTotalToll(String tollSchemeId) {
		return this.totalTolls.getOrDefault(tollSchemeId, 0.0);
	}

	/** @return the number of people who paid a toll in the current iteration for the given toll scheme */
	int getNumberOfPayers(String tollSchemeId) {
		return this.payers.getOrDefault(tollSchemeId, Set.of()).size();
	}

	/** @return the sum of all tolls paid in the current iteration */
	double getTotalToll() {
		return this.totalTolls.values().stream().mapToDouble(Double::doubleValue).sum();
	}

	/** @return the number of people who paid at least one toll in the current iteration */
	int getNumberOfPayers() {
		Set<Id<Person>> allPayers = new HashSet<>();
		this.payers.values().forEach(allPayers::addAll);
		return allPayers.size();
	}

	/** @return the average distance on tolled links per trip leg, only considering the ones with at least one tolled link */
	double getAverageTolledDistance() {
		return this.numberOfTolledTrips == 0 ? 0.0 : this.totalTolledDistance / this.numberOfTolledTrips;
	}

	@Override
	public void handleEvent(PersonArrivalEvent event) {
		Double distance = this.tolledDistanceOfCurrentTrip.remove(event.getPersonId());
		if (distance != null) {
			this.totalTolledDistance += distance;
			this.numberOfTolledTrips++;
		}
	}

	@Override
	public void handleEvent(VehicleEntersTrafficEvent event) {
		this.vehicle2Driver.handleEvent(event);
		this.vehicles.put(event.getVehicleId(), VehicleUtils.findVehicle(event.getVehicleId(), this.scenario));
		handleTolls(event.getTime(), event.getVehicleId(), event.getLinkId(), true);
	}

	@Override
	public void handleEvent(LinkEnterEvent event) {
		handleTolls(event.getTime(), event.getVehicleId(), event.getLinkId(), false);
	}

	@Override
	public void handleEvent(VehicleLeavesTrafficEvent event) {
		this.vehicle2Driver.handleEvent(event);
		this.vehicles.remove(event.getVehicleId());
	}

	private void handleTolls(double time, Id<Vehicle> vehicleId, Id<Link> linkId, boolean isDeparture) {
		if (this.exemptTransitVehicles && this.scenario.getTransitVehicles().getVehicles().containsKey(vehicleId)) {
			return;
		}
		Link link = this.network.getLinks().get(linkId);
		Id<Person> driverId = this.vehicle2Driver.getDriverOfVehicle(vehicleId);
		Person driver = this.scenario.getPopulation().getPersons().get(driverId);
		boolean isTolled = false;
		for (Toll toll : this.tollCosts.getTolls(link, time, driver, this.vehicles.get(vehicleId))) {
			if (isDeparture && !toll.oncePerVehicle()) {
				// the vehicle likely already paid for this link when it arrived there
				continue;
			}
			if (toll.amount() == 0.0) {
				// do not create unnecessary events. This also must not count as payment for an area toll:
				// a vehicle that is in the area before the toll starts has to pay if it is still there afterwards.
				continue;
			}
			isTolled = true;

			if (toll.oncePerVehicle()
				&& !this.paidAreaTolls.computeIfAbsent(toll.tollSchemeId(), k -> new HashSet<>()).add(vehicleId)) {
				continue; // already paid
			}
			this.totalTolls.merge(toll.tollSchemeId(), toll.amount(), Double::sum);
			this.payers.computeIfAbsent(toll.tollSchemeId(), k -> new HashSet<>()).add(driverId);
			this.events.processEvent(new PersonMoneyEvent(time, driverId, -toll.amount(), "toll", toll.tollSchemeId(), null));
		}
		if (isTolled && !isDeparture) {
			this.tolledDistanceOfCurrentTrip.merge(driverId, link.getLength(), Double::sum);
		}
	}

}
