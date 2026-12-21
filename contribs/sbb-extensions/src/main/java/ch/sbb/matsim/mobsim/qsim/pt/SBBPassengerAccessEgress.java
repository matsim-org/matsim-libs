/* *********************************************************************** *
 * project: org.matsim.* 												   *
 *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2023 by the members listed in the COPYING,        *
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
package ch.sbb.matsim.mobsim.qsim.pt;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.PersonContinuesInVehicleEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.BoardingDeniedEvent;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.PassengerAgent;
import org.matsim.core.mobsim.qsim.InternalInterface;
import org.matsim.core.mobsim.qsim.pt.*;
import org.matsim.pt.transitSchedule.api.*;
import org.matsim.vehicles.Vehicle;

import java.util.*;

/**
 * This class contains a lot of code from org.matsim.core.mobsim.qsim.pt.PassengerAccessEgressImpl, some methods with small adaptations, other
 * directly copied. The aforementioned class is package-protected and thus not visible from this package, making it impossible to inherit from it and
 * re-use parts of the code.
 *
 * @author mrieser / SBB
 */
public class SBBPassengerAccessEgress implements PassengerAccessEgress {

	private final InternalInterface internalInterface;
	private final TransitStopAgentTracker agentTracker;
	private final EventsManager eventsManager;
	private final boolean isGeneratingDeniedBoardingEvents;
	private final TransitSchedule transitSchedule;
	private final Map<Id<TransitStopFacility>, List<PTPassengerAgent>> agentRelocating = new LinkedHashMap<>();

	SBBPassengerAccessEgress(InternalInterface internalInterface, TransitStopAgentTracker agentTracker, Scenario scenario,
		EventsManager eventsManager) {
		this.internalInterface = internalInterface;
		this.agentTracker = agentTracker;
		this.eventsManager = eventsManager;
		this.isGeneratingDeniedBoardingEvents = scenario.getConfig().vspExperimental().isGeneratingBoardingDeniedEvents();
		this.transitSchedule = scenario.getTransitSchedule();
	}

	/**
	 * Allows passengers to leave and/or board a vehicle according to the vehicle's accessTime, egressTime and doorOperation mode.
	 * <p>
	 * The code is to a large part a copy of PassengerAccessEgressImpl.calculateStopTimeAndTriggerBoarding. It could not be directly used as the class
	 * itself is package-protected and not visible in our package.
	 *
	 * @return 0.0 (no more agents currently to board or leave), or 1.0 (there were passenger actions this time step, need to recheck next time step
	 * again)
	 */
	double handlePassengersWithPhysicalLimits(TransitStopFacility stop, TransitVehicle vehicle, TransitLine line, TransitRoute route,
		List<TransitRouteStop> upcomingStops, double now) {
		ArrayList<PTPassengerAgent> passengersLeaving = findPassengersLeaving(vehicle, stop);

		// Relocating passengers are only determined at the very last stop.
		List<PTPassengerAgent> passengersRelocating = upcomingStops.isEmpty() ? findPassengersRelocating(vehicle, stop) : List.of();

		int freeCapacity = vehicle.getPassengerCapacity() - vehicle.getPassengers().size() + passengersLeaving.size();
		List<PTPassengerAgent> passengersEntering = findPassengersEntering(route, line, vehicle, stop, upcomingStops, freeCapacity, now);

		TransitStopHandler stopHandler = vehicle.getStopHandler();
		double stopTime = stopHandler.handleTransitStop(stop, now, passengersLeaving, passengersEntering, passengersRelocating, this, vehicle);
		if (stopTime == 0.0) { // (de-)boarding is complete when the additional stopTime is 0.0
			if (this.isGeneratingDeniedBoardingEvents) {
				List<PTPassengerAgent> stillWaiting = findAllPassengersWaiting(route, line, vehicle, stop, upcomingStops, now);
				this.fireBoardingDeniedEvents(vehicle, now, stillWaiting);
			}
		}
		return stopTime;
	}

	/**
	 * Allows all passengers wanting to leave the vehicle to do so immediately in the current time step, not taking constraints like number of doors
	 * and their passenger capacity into account. Allows all passengers wanting to board the vehicle to do so immediately, given there is still some
	 * free capacity left in the vehicle.
	 */
	double handleAllPassengersImmediately(TransitStopFacility stop, TransitVehicle vehicle, TransitLine line, TransitRoute route,
		List<TransitRouteStop> upcomingStops, double now) {
		List<PTPassengerAgent> leavingPassengers = findPassengersLeaving(vehicle, stop);
		for (PTPassengerAgent passenger : leavingPassengers) {
			handlePassengerLeaving(passenger, vehicle, passenger.getDestinationLinkId(), now);
		}

		int freeCapacity = vehicle.getPassengerCapacity() - vehicle.getPassengers().size();

		List<PTPassengerAgent> boardingPassengers = findPassengersEntering(route, line, vehicle, stop, upcomingStops, freeCapacity, now);
		for (PTPassengerAgent passenger : boardingPassengers) {
			handlePassengerEntering(passenger, vehicle, passenger.getDesiredAccessStopId(), now);
		}
		if (this.isGeneratingDeniedBoardingEvents) {
			List<PTPassengerAgent> stillWaiting = findAllPassengersWaiting(route, line, vehicle, stop, upcomingStops, now);
			this.fireBoardingDeniedEvents(vehicle, now, stillWaiting);
		}
		return 0.0;
	}

	@Override
	public boolean handlePassengerLeaving(PTPassengerAgent passenger, TransitVehicle vehicle, Id<Link> toLinkId, double time) {
		boolean removed = vehicle.removePassenger(passenger);
		if (removed) {
			passenger.setVehicle(null);
			var driver = vehicle.getDriver();
			this.eventsManager.processEvent(new PersonLeavesPtVehicleEvent(time, passenger.getId(), vehicle.getId(), driver.getTransitLine().getId(),
				driver.getTransitRoute().getId()));

			MobsimAgent agent = (MobsimAgent) passenger;
			agent.notifyArrivalOnLinkByNonNetworkMode(toLinkId);
			agent.endLegAndComputeNextState(time);
			this.internalInterface.arrangeNextAgentState(agent);
		}
		return removed;
	}

	@Override
	public boolean handlePassengerEntering(PTPassengerAgent passenger, TransitVehicle vehicle, Id<TransitStopFacility> fromStopFacilityId,
		double time) {
		boolean entered = vehicle.addPassenger(passenger);
		if (entered) {
			this.agentTracker.removeAgentFromStop(passenger, fromStopFacilityId);
			this.internalInterface.unregisterAdditionalAgentOnLink(passenger.getId(), passenger.getCurrentLinkId());
			passenger.setVehicle(vehicle);

			var driver = vehicle.getDriver();
			this.eventsManager.processEvent(new PersonEntersPtVehicleEvent(time, passenger.getId(), vehicle.getId(), driver.getTransitLine().getId(),
				driver.getTransitRoute().getId()));
		}
		return entered;
	}

	@Override
	public void handlePassengerRelocating(PTPassengerAgent passenger, TransitVehicle vehicle, Id<TransitStopFacility> stopFacilityId, double time) {

		boolean handled = vehicle.removePassenger(passenger);
		if (handled) {
			// Store passengers wanting to relocate at the stop facility
			agentRelocating.computeIfAbsent(stopFacilityId, k -> new ArrayList<>()).add(passenger);

		} else
			throw new IllegalStateException("Agent " + passenger.getId() + " was not removed from vehicle " + vehicle.getId() + " when relocating.");

	}

	@Override
	public void relocatePassengers(TransitDriverAgentImpl driver, List<ChainedDeparture> departures, double time) {

		TransitRouteStop stop = driver.getTransitRoute().getStops().getLast();
		List<PTPassengerAgent> passengers = agentRelocating.getOrDefault(stop.getStopFacility().getId(), List.of());

		for (ChainedDeparture chain : departures) {
			TransitLine line = transitSchedule.getTransitLines().get(chain.getChainedTransitLineId());
			TransitRoute route = line.getRoutes().get(chain.getChainedRouteId());
			Departure departure = route.getDepartures().get(chain.getChainedDepartureId());

			Id<Person> newDriver = Id.createPersonId("pt_" + SBBTransitEngine.createId(line, route, departure));
			Id<Vehicle> newVehicle = departure.getVehicleId();

			// SAFETY: We expect a TransitDriverAgent, as the SBBTransitQSimEngine which is part of this package has registered an agent with
			//         the 'newDriver' id.
			var nextDriver = (TransitDriverAgent) internalInterface.getMobsim().getAgents().get(newDriver);
			if (nextDriver == null) {
				throw new IllegalStateException("Driver " + newDriver + " of chained departure " + chain.getChainedDepartureId() +
					" could not be found in the mobsim, while handling the end of departure " + driver.getDeparture().getId() +
					". In a distributed simulation, the chained departure must start on the partition where the arriving departure ends.");
			}

			Iterator<PTPassengerAgent> it = passengers.iterator();

			while (it.hasNext()) {

				PTPassengerAgent passenger = it.next();

				// Use the chained departure if it contains a stop the passenger uses as exit stop
				if (route.getStops().stream().map(TransitRouteStop::getStopFacility).noneMatch(passenger::getExitAtStop))
					continue;

				eventsManager.processEvent(new PersonContinuesInVehicleEvent(time, passenger.getId(),
					driver.getVehicle().getId(), newVehicle, route.getStops().getFirst().getStopFacility().getId(),
					nextDriver.getTransitLine().getId(), nextDriver.getTransitRoute().getId()));

				// Passengers were removed from the arriving vehicle in handlePassengerRelocating. Each departure has its own vehicle instance, even
				// if the chained departure uses the same vehicle id, so the passengers always have to be added to the vehicle of the next driver.
				nextDriver.getVehicle().addPassenger(passenger);
				passenger.setVehicle(nextDriver.getVehicle());

				it.remove();
			}
		}

		if (!passengers.isEmpty()) {
			throw new IllegalStateException(
				"There are still passengers at stop " + stop.getStopFacility().getId() + " that were not relocated to the next vehicle: "
					+ passengers);
		}

	}

	private ArrayList<PTPassengerAgent> findPassengersLeaving(TransitVehicle vehicle,
		final TransitStopFacility stop) {
		ArrayList<PTPassengerAgent> passengersLeaving = new ArrayList<>();
		for (PassengerAgent passenger : vehicle.getPassengers()) {
			if (((PTPassengerAgent) passenger).getExitAtStop(stop)) {
				passengersLeaving.add((PTPassengerAgent) passenger);
			}
		}
		return passengersLeaving;
	}

	private List<PTPassengerAgent> findPassengersRelocating(TransitVehicle vehicle, final TransitStopFacility stop) {

		List<PTPassengerAgent> relocatingPassengers = new ArrayList<>();
		for (PassengerAgent passenger : vehicle.getPassengers()) {
			if (((PTPassengerAgent) passenger).getRelocationAtStop(stop)) {
				relocatingPassengers.add((PTPassengerAgent) passenger);
			}
		}

		return relocatingPassengers;
	}

	/**
	 * Finds all agents that want to enter the specified line.
	 */
	private List<PTPassengerAgent> findPassengersEntering(TransitRoute transitRoute, TransitLine transitLine, TransitVehicle vehicle,
		final TransitStopFacility stop, List<TransitRouteStop> stopsToCome, int freeCapacity, double now) {
		List<PTPassengerAgent> passengers = this.agentTracker.getAgentsAtStop().get(stop.getId());
		if (passengers != null) {
			ArrayList<PTPassengerAgent> passengersEntering = new ArrayList<>();
			for (PTPassengerAgent agent : passengers) {
				if (freeCapacity == 0) {
					break;
				}
				if (agent.getEnterTransitRoute(transitLine, transitRoute, stopsToCome, vehicle)) {
					passengersEntering.add(agent);
					freeCapacity--;
				}
			}
			return passengersEntering;
		}
		return Collections.emptyList();
	}

	private List<PTPassengerAgent> findAllPassengersWaiting(TransitRoute transitRoute, TransitLine transitLine, TransitVehicle vehicle,
		final TransitStopFacility stop, List<TransitRouteStop> stopsToCome, double now) {
		List<PTPassengerAgent> passengers = this.agentTracker.getAgentsAtStop().get(stop.getId());
		if (passengers != null) {
			ArrayList<PTPassengerAgent> passengersEntering = new ArrayList<>();
			for (PTPassengerAgent agent : passengers) {
				if (agent.getEnterTransitRoute(transitLine, transitRoute, stopsToCome, vehicle)) {
					passengersEntering.add(agent);
				}
			}
			return passengersEntering;
		}
		return Collections.emptyList();
	}

	private void fireBoardingDeniedEvents(TransitVehicle vehicle, double now, List<PTPassengerAgent> agents) {
		Id<Vehicle> vehicleId = vehicle.getId();
		for (PTPassengerAgent agent : agents) {
			this.eventsManager.processEvent(new BoardingDeniedEvent(now, agent.getId(), vehicleId));
		}
	}

}
