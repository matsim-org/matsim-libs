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
import org.matsim.contrib.roadpricing.LinkTolls.LinkToll;
import org.matsim.contrib.roadpricing.LinkTolls.TollType;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.events.algorithms.Vehicle2DriverEventHandler;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

/**
 * Calculates the tolls of all toll schemes and creates a {@link PersonMoneyEvent}
 * for the driver whenever a toll has to be paid. The event contains the id of the toll scheme as transaction partner.
 * <ul>
 *   <li><b>distance</b>: The amount multiplied by the link length is paid for every tolled link that is entered.</li>
 *   <li><b>link</b>: The amount is paid for every tolled link that is entered.</li>
 *   <li><b>area</b>: The amount is paid once per vehicle and simulation, the first time the vehicle is on a tolled link
 *   	at a time when its amount is not zero. Contrary to the other types, this includes the link where a vehicle departs.</li>
 * </ul>
 * If a link is part of multiple toll schemes, the tolls of all of them have to be paid.
 * Transit vehicles do not pay any tolls, unless specified otherwise in the {@link RoadPricingConfigGroup}.
 *
 * @author mrieser
 */
public final class RoadPricingTollCalculator implements LinkEnterEventHandler, VehicleEntersTrafficEventHandler,
	VehicleLeavesTrafficEventHandler, PersonArrivalEventHandler {

	private final Scenario scenario;
	private final Network network;
	private final EventsManager events;
	private final LinkTolls linkTolls;
	private final boolean exemptTransitVehicles;

	private final Vehicle2DriverEventHandler vehicle2Driver = new Vehicle2DriverEventHandler();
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
	RoadPricingTollCalculator(Scenario scenario, LinkTolls linkTolls, EventsManager events) {
		this.scenario = scenario;
		this.network = scenario.getNetwork();
		this.events = events;
		this.linkTolls = linkTolls;
		this.exemptTransitVehicles = ConfigUtils.addOrGetModule(scenario.getConfig(), RoadPricingConfigGroup.class).isExemptTransitVehiclesFromTolls();
		events.addHandler(this);
	}

	@Override
	public void reset(int iteration) {
		this.vehicle2Driver.reset(iteration);
		this.paidAreaTolls.clear();
		this.totalTolls.clear();
		this.payers.clear();
		this.tolledDistanceOfCurrentTrip.clear();
		this.totalTolledDistance = 0.0;
		this.numberOfTolledTrips = 0;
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
		handleTolls(event.getTime(), event.getVehicleId(), event.getLinkId(), true);
	}

	@Override
	public void handleEvent(LinkEnterEvent event) {
		handleTolls(event.getTime(), event.getVehicleId(), event.getLinkId(), false);
	}

	@Override
	public void handleEvent(VehicleLeavesTrafficEvent event) {
		this.vehicle2Driver.handleEvent(event);
	}

	private void handleTolls(double time, Id<Vehicle> vehicleId, Id<Link> linkId, boolean isDeparture) {
		if (this.exemptTransitVehicles && this.scenario.getTransitVehicles().getVehicles().containsKey(vehicleId)) {
			return;
		}
		Link link = this.network.getLinks().get(linkId);
		Id<Person> driverId = this.vehicle2Driver.getDriverOfVehicle(vehicleId);
		boolean isTolled = false;
		for (LinkToll linkToll : this.linkTolls.get(linkId)) {
			if (isDeparture && linkToll.type() != TollType.AREA) {
				// the vehicle likely already paid for this link when it arrived there
				continue;
			}
			Id<VehicleType> vehicleTypeId = linkToll.dependsOnVehicleType() ? getVehicleTypeId(linkToll, vehicleId) : null;
			double amount = linkToll.getPayment(link, time, driverId, vehicleId, vehicleTypeId);
			if (amount == 0.0) {
				// do not create unnecessary events. This also must not count as payment for an area toll:
				// a vehicle that is in the area before the toll starts has to pay if it is still there afterwards.
				continue;
			}
			isTolled = true;

			if (linkToll.type() == TollType.AREA
				&& !this.paidAreaTolls.computeIfAbsent(linkToll.tollSchemeId(), k -> new HashSet<>()).add(vehicleId)) {
				continue; // already paid
			}
			this.totalTolls.merge(linkToll.tollSchemeId(), amount, Double::sum);
			this.payers.computeIfAbsent(linkToll.tollSchemeId(), k -> new HashSet<>()).add(driverId);
			this.events.processEvent(new PersonMoneyEvent(time, driverId, -amount, "toll", linkToll.tollSchemeId(), null));
		}
		if (isTolled && !isDeparture) {
			this.tolledDistanceOfCurrentTrip.merge(driverId, link.getLength(), Double::sum);
		}
	}

	private Id<VehicleType> getVehicleTypeId(LinkToll linkToll, Id<Vehicle> vehicleId) {
		Vehicle vehicle = VehicleUtils.findVehicle(vehicleId, this.scenario);
		if (vehicle == null) {
			throw new IllegalStateException("The toll of tollScheme \"" + linkToll.tollSchemeId()
				+ "\" depends on the vehicle type, but vehicle \"" + vehicleId + "\" is not part of the scenario.");
		}
		return vehicle.getType().getId();
	}

}
