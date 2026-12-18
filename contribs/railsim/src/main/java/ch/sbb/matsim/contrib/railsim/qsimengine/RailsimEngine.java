/* *********************************************************************** *
 * project: org.matsim.*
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

package ch.sbb.matsim.contrib.railsim.qsimengine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.events.VehicleAbortsEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Route;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.mobsim.framework.MobsimDriverAgent;
import org.matsim.core.mobsim.framework.Steppable;
import org.matsim.core.network.NetworkChangeEvent;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.vehicles.VehicleType;

import ch.sbb.matsim.contrib.railsim.RailsimUtils;
import ch.sbb.matsim.contrib.railsim.config.RailsimConfigGroup;
import ch.sbb.matsim.contrib.railsim.events.RailsimDetourEvent;
import ch.sbb.matsim.contrib.railsim.events.RailsimTrainLeavesLinkEvent;
import ch.sbb.matsim.contrib.railsim.qsimengine.disposition.DispositionResponse;
import ch.sbb.matsim.contrib.railsim.qsimengine.disposition.TrainDisposition;
import ch.sbb.matsim.contrib.railsim.qsimengine.resources.RailLink;
import ch.sbb.matsim.contrib.railsim.qsimengine.resources.RailResourceManager;
import ch.sbb.matsim.contrib.railsim.qsimengine.resources.ResourceType;

/**
 * Engine to simulate train movement.
 */
final class RailsimEngine implements Steppable {

	/**
	 * Additional safety distance in meter that is added to the reservation distance.
	 * Ensure that trains always have enough distance to progress.
	 */
	private static final double SAFETY_DIST = 10;
	/**
	 * Distance in meter before the end of its link up to which the head counts as having reached the link end.
	 * Larger than {@link FuzzyUtils} epsilon on purpose: the position is integrated over many updates, and a
	 * link change that is a few millimetres early must not be rescheduled.
	 */
	private static final double LINK_END_TOLERANCE = 0.01;
	private static final Logger log = LogManager.getLogger(RailsimEngine.class);
	private final EventsManager eventsManager;
	private final RailsimConfigGroup config;
	private final Queue<UpdateEvent> updateQueue = new PriorityQueue<>();
	private final RailResourceManager resources;
	private final TrainManager trainManager;
	private final TrainDisposition disposition;
	private final TrainTimeDistanceHandler ttdHandler;

	RailsimEngine(EventsManager eventsManager, RailsimConfigGroup config, RailResourceManager resources,
				  TrainManager trainManager, TrainDisposition disposition, TrainTimeDistanceHandler ttdHandler) {
		this.eventsManager = eventsManager;
		this.config = config;
		this.resources = resources;
		this.trainManager = trainManager;
		this.disposition = disposition;
		this.ttdHandler = ttdHandler;
	}

	@Override
	public void doSimStep(double time) {

		UpdateEvent update = updateQueue.peek();

		// Update loop over all required state updates
		while (update != null && update.plannedTime <= time) {
			updateQueue.poll();

			// Use planned time here, otherwise there will be inaccuracies
			updateState(update.plannedTime, update);

			// Add the update event again
			if (update.type != UpdateEvent.Type.IDLE) {
				updateQueue.add(update);
			}

			update = updateQueue.peek();
		}

		if (time % config.getUpdateInterval() == 0.) {
			updateAllPositions(time);
		}
	}

	/**
	 * Update the current state of all trains, even if no update would be needed.
	 */
	public void updateAllStates(double time) {

		// Process all waiting events first
		doSimStep(time);

		// Potential duplication of position update events here, if time matches updateInterval
		updateAllPositions(time);
	}

	private List<RailLink> createRoute(Id<Link> currentLinkId, NetworkRoute route) {
		List<RailLink> list = route.getLinkIds().stream()
			.map(resources::getLink)
			.collect(Collectors.toList());

		list.addFirst(resources.getLink(currentLinkId));
		list.add(resources.getLink(route.getEndLinkId()));
		return list;
	}

	/**
	 * Handle the departure of a train.
	 */
	public boolean handleDeparture(double now, MobsimDriverAgent agent, Id<Link> linkId, NetworkRoute route) {

		log.debug("Train {} is departing at {}", agent.getVehicle(), now);

		// Queue the update event
		// NO events can be generated here, or temporal ordering is not guaranteed
		// (departures are handled before event queue is processed)

		List<RailLink> list = createRoute(linkId, route);
		VehicleType type = agent.getVehicle().getVehicle().getType();
		TrainState state = new TrainState(agent, new TrainInfo(type, config), now, linkId, list);

		state.train.checkConsistency();

		trainManager.addActiveTrain(state);

		disposition.onDeparture(now, state.driver, state.route);

		updateQueue.add(new UpdateEvent(state, UpdateEvent.Type.DEPARTURE));

		return true;
	}

	/**
	 * Handle {@link NetworkChangeEvent}. Note that certain changes don't come into effect immediately if the train is already on the link.
	 */
	public void handleNetworkChangeEvent(double time, NetworkChangeEvent event) {

		for (Link link : event.getLinks()) {

			RailLink railLink = resources.getLink(link.getId());
			if (railLink == null)
				continue;

			// Set new free speed
			if (event.getFreespeedChange() != null) {
				railLink.setFreeSpeed(RailsimCalc.calculateChange(event.getFreespeedChange(), railLink.getFreeSpeed()));
			}

			for (NetworkChangeEvent.AttributesChangeValue attributesChange : event.getAttributesChanges()) {
				if (RailsimUtils.LINK_ATTRIBUTE_CAPACITY.equals(attributesChange.getAttribute())) {

					double newCapacity = RailsimCalc.calculateChange(attributesChange, railLink.getResource().getTotalCapacity());
					resources.setCapacity(link.getId(), (int) newCapacity);

				}
			}
		}
	}

	/**
	 * Prepare the departure of a train that has been waiting.
	 */
	private void prepareDeparture(double time, UpdateEvent event) {

		TrainState state = event.state;
		RailsimTransitDriverAgent driver = state.pt;
		assert driver != null : "Train must have a pt driver";

		// Prepares the next route and initializes events
		driver.endActivityAndComputeNextState(time);

		PlanElement el = driver.getCurrentPlanElement();

		if (!(el instanceof Leg leg)) {
			throw new IllegalStateException("Plan element of agent " + driver + " is not a leg.");
		}
		Route route = leg.getRoute();
		if (!(route instanceof NetworkRoute networkRoute)) {
			throw new IllegalStateException("A network route is required for agent " + driver + ".");
		}

		// Free reservations of the old route
		for (RailLink link : state.route) {
			if (resources.isBlockedBy(link, state) && link.getLinkId() != state.headLink) {
				disposition.unblockRailLink(time, state.driver, link);
			}
		}

		// Check the consistency of the route
		if (config.getVehicleCirculation() == RailsimConfigGroup.VehicleCirculation.yes) {
			if (!Objects.equals(state.headLink, networkRoute.getStartLinkId())) {
				throw new IllegalStateException("Train " + driver.getId() + " is not at the start link of its route. Expected: " + networkRoute.getStartLinkId() + ", but was: " + state.getHeadLink());
			}
		}

		state.reset(time, createRoute(networkRoute.getStartLinkId(), networkRoute));

		disposition.onDeparture(time, state.driver, state.route);

		event.plannedTime = time;
		event.type = UpdateEvent.Type.DEPARTURE;
	}

	private void updateAllPositions(double time) {
		for (TrainState train : trainManager.getActiveTrains()) {
			if (train.timestamp < time)
				updateState(time, new UpdateEvent(train, UpdateEvent.Type.POSITION));
		}
	}

	private void createEvent(Event event) {
		// Because of the 1s update interval, events need to be rounded to the current simulation step
		event.setTime(Math.ceil(event.getTime()));
		this.eventsManager.processEvent(event);
	}

	private void updateState(double time, UpdateEvent event) {

		// Do different updates depending on the type
		switch (event.type) {
			case DEPARTURE -> updateDeparture(time, event);
			case POSITION -> {
				updatePosition(time, event);
				decideNextUpdate(event);
			}
			case SPEED_CHANGE -> updateSpeed(time, event);
			case ENTER_LINK, REVERSE_TRAIN -> enterLink(time, event);
			case LEAVE_LINK -> leaveLink(time, event);
			case BLOCK_TRACK -> blockTrack(time, event);
			case WAIT_FOR_RESERVATION -> checkTrackReservation(time, event);
			case UNBLOCK_LINK -> {
				unblockTrack(time, event.state, event.unblockLink);
				// event will be removed
				event.type = UpdateEvent.Type.IDLE;
			}
			case WAIT_DEPARTURE -> prepareDeparture(time, event);
			default -> throw new IllegalStateException("Unhandled update type " + event.type);
		}
	}

	private void updateSpeed(double time, UpdateEvent event) {

		TrainState state = event.state;

		updatePosition(time, event);

		decideTargetSpeed(event, state);

		createEvent(state.asEvent(time));

		decideNextUpdate(event);
	}

	private void blockTrack(double time, UpdateEvent event) {

		TrainState state = event.state;

		updatePosition(time, event);

		if (!blockLinkTracks(time, state)) {
			// train needs to stop
			decideTargetSpeed(event, state);

			event.checkReservation = time + config.getPollInterval();
			decideNextUpdate(event);

		} else {
			event.checkReservation = -1;
			decideNextUpdate(event);
		}
	}

	private void checkTrackReservation(double time, UpdateEvent event) {

		TrainState state = event.state;

		// train might be at the end of route already
		RailLink nextLink = state.isRouteAtEnd() ? null : state.route.get(state.routeIdx);

		boolean allBlocked = blockLinkTracks(time, state);

		// Driver can advance if there is approved distance
		if (allBlocked || FuzzyUtils.greaterThan(state.approvedDist, 0)) {

			if (allBlocked)
				event.checkReservation = -1;
			else {
				event.checkReservation = time + config.getPollInterval();
			}

			// Train already waits at the end of previous link, next link is already blocked
			if (event.waitingForLink &&
				nextLink != null &&
				resources.isBlockedBy(nextLink, state) &&
				FuzzyUtils.equals(resources.getLink(state.headLink).length, state.headPosition)) {

				enterLink(time, event);
				event.waitingForLink = false;

			} else {

				updatePosition(time, event);
				decideTargetSpeed(event, state);
				decideNextUpdate(event);

			}

		} else {

			event.checkReservation = time + config.getPollInterval();

			// If train is already standing still and waiting, there is no update needed.
			if (event.waitingForLink && FuzzyUtils.equals(state.speed, 0)) {
				event.plannedTime = time + config.getPollInterval();
			} else {
				decideNextUpdate(event);
			}
		}
	}

	private void updateDeparture(double time, UpdateEvent event) {

		TrainState state = event.state;
		state.timestamp = time;

		state.allowedMaxSpeed = retrieveAllowedMaxSpeed(state);

		RailLink firstLink = resources.getLink(state.headLink);
		boolean preserveGeometry = shouldPreserveDepartureGeometry(state, firstLink);

		// When a train reverses, it is already correctly positioned even across multiple links
		// Otherwise trains are placed initially on the first link
		// Note that tail position can be negative here when the train is longer than the first link
		if (!preserveGeometry) {
			state.headPosition = firstLink.length;
			state.tailPosition = firstLink.length - state.train.length();
		}

		// reserve links and start if first one is free
		if (blockLinkTracks(time, state) || resources.isBlockedBy(firstLink, state)) {

			createEvent(new PersonEntersVehicleEvent(time, state.driver.getId(), state.driver.getVehicle().getId()));
			createEvent(new VehicleEntersTrafficEvent(time, state.driver.getId(),
				state.headLink, state.driver.getVehicle().getId(), state.driver.getMode(), 1.0));

			state.timestamp = time;

			double stopTime = 0;
			if (state.isStop(state.headLink)) {
				stopTime = handleTransitStop(time, state);
			}

			// Train departs at the very end of the first link
			state.routeIdx = 1;

			createEvent(state.asEvent(time));

			if (stopTime <= 0) {
				// Call enter link logic immediately
				enterLink(time, event);
			} else {
				event.plannedTime = time + stopTime;
				event.type = UpdateEvent.Type.ENTER_LINK;
			}

		} else {
			// vehicle will wait and call departure again
			event.plannedTime += config.getPollInterval();
		}
	}

	private boolean shouldPreserveDepartureGeometry(TrainState state, RailLink firstLink) {
		return Objects.equals(state.headLink, firstLink.getLinkId())
			&& FuzzyUtils.equals(state.headPosition, firstLink.length)
			&& RailsimCalc.checkTrainLength(state);
	}

	/**
	 * Reserve links in advance as necessary.
	 */
	private boolean blockLinkTracks(double time, TrainState state) {

		double reserveDist = RailsimCalc.calcReservationDistance(state, resources.getLink(state.headLink));

		// Request the safety distance on top of the required stopping distance: the train drives up to the end
		// of the window it is granted, so a window ending exactly at the stopping distance leaves no room for
		// the next reservation.
		double requestDist = reserveDist + SAFETY_DIST;

		DispositionResponse response = disposition.requestNextSegment(time, state, requestDist);

		// Disposition assigned a detour
		if (state.pt != null && response.detour() != null) {

			List<RailLink> subRoute = state.route.subList(response.detour().startIdx(), response.detour().endIdx());

			TransitStopFacility newStop = state.pt.addDetour(subRoute, response.detour().newRoute());

			subRoute.clear();
			subRoute.addAll(response.detour().newRoute());

			if (newStop != null) {
				state.nextStop = newStop;
			}

			createEvent(new RailsimDetourEvent(
				time, state.driver.getVehicle().getId(),
				response.detour().startLink(), response.detour().endLink(),
				response.detour().newRoute().stream().map(RailLink::getLinkId).toList(),
				newStop != null ? newStop.getId() : null
			));

			// reserve the assigned links from the detour
			response = disposition.requestNextSegment(time, state, requestDist);
		}

		state.approvedDist = response.approvedDist();

		// The response is negative when the head already stands beyond the reserved part of its link (e.g. a
		// partially reserved moving block). The approved distance is a remaining distance and is used as a
		// distance in RailsimCalc.calcTargetSpeed(), which yields NaN for any negative value, however small.
		if (state.approvedDist < 0)
			state.approvedDist = 0;

		// The disposition returns approved speed 0 exactly when the train has to stop at the end of the window,
		// i.e. when a link of the requested segment is only partially reserved. A stop derived from the granted
		// distance instead fires whenever the window ends less than SAFETY_DIST beyond the required stopping
		// distance, which happens on the open line with short links: the train braked for a stop that does not exist.
		state.approvedSpeed = response.approvedSpeed();

		// Return whether the train has to stop
		return state.approvedSpeed != 0;
	}

	private void enterLink(double time, UpdateEvent event) {

		TrainState state = event.state;

		updatePosition(time, event);

		// The head may only be moved onto the next link once it has reached the end of the current one.
		// Link changes can be scheduled too early, e.g. with an update time that was calculated for the end
		// of a speed change instead of the arrival at the link end.
		RailLink headLink = resources.getLink(state.headLink);
		if (!event.waitingForLink && FuzzyUtils.greaterThan(headLink.length - state.headPosition, LINK_END_TOLERANCE)) {

			if (FuzzyUtils.equals(state.speed, 0)) {
				// Standing before the link end: nothing moves until the next reservation check. The event
				// becomes a plain reservation check (waitingForLink = false), so the retry recomputes speed and
				// next update instead of entering the link directly in checkTrackReservation().
				event.type = UpdateEvent.Type.WAIT_FOR_RESERVATION;
				event.waitingForLink = false;
				event.checkReservation = time + config.getPollInterval();
				event.plannedTime = event.checkReservation;
				return;
			}

			// Still moving: plan the next update again from the current state
			decideTargetSpeed(event, state);
			decideNextUpdate(event);
			return;
		}

		// current head link is the pt stop, which means the train is at the end of the link when this is called
		if (!event.waitingForLink && state.isStop(state.headLink)) {

			double stopTime = handleTransitStop(time, state);

			assert stopTime >= 0 : "Stop time must be positive";
//			assert FuzzyUtils.equals(state.speed, 0) : "Speed must be 0 at pt stop, but was " + state.speed;

			// Keep the original arrival time so repeated dwell checks do not restart the reverse timer.
			event.plannedTime = time + stopTime;
			if (event.lastArrivalTime < 0) {
				event.lastArrivalTime = time;
			}
			state.speed = 0;

			return;
		}

		// Arrival at destination
		if (!event.waitingForLink && state.isRouteAtEnd()) {

//			assert FuzzyUtils.equals(state.speed, 0) : "Speed must be 0 at end, but was " + state.speed;

			state.speed = 0;

			// Close the leg with the counterparts of the departure events, in the same order as the
			// standard QSim: the vehicle leaves traffic, the driver leaves the vehicle, and only then
			// the arrival of the driver is processed in endLegAndComputeNextState.
			createEvent(new VehicleLeavesTrafficEvent(time, state.driver.getId(), state.headLink,
				state.driver.getVehicle().getId(), state.driver.getMode(), 1.0));
			createEvent(new PersonLeavesVehicleEvent(time, state.driver.getId(), state.driver.getVehicle().getId()));

			state.driver.notifyArrivalOnLinkByNonNetworkMode(state.headLink);
			state.driver.endLegAndComputeNextState(Math.ceil(time));

			double nextDeparture = state.driver.getActivityEndTime();

			// Handles the "Umlauf" of pt drivers
			if (state.pt != null && Double.isFinite(nextDeparture)) {

				event.plannedTime = nextDeparture;
				event.type = UpdateEvent.Type.WAIT_DEPARTURE;

			} else {

				// Free all reservations
				for (RailLink link : state.route) {
					if (resources.isBlockedBy(link, state)) {
						disposition.unblockRailLink(time, state.driver, link);
					}
				}

				trainManager.removeActiveTrain(state);
				event.type = UpdateEvent.Type.IDLE;
			}

			return;
		}

		// Train stopped exactly at the end of the link and tries to enter the next link
		if (FuzzyUtils.equals(state.speed, 0) && !blockLinkTracks(time, state)) {

			RailLink currentLink = state.route.get(state.routeIdx);
			// If this linked is blocked the driver can continue
			if (!resources.isBlockedBy(currentLink, state)) {
				event.waitingForLink = true;
				event.type = UpdateEvent.Type.WAIT_FOR_RESERVATION;
				event.plannedTime = time + config.getPollInterval();
				return;
			}
		}

		// Peek next link and only commit the route index once the final post-reverse state is known.
		RailLink nextLink = state.route.get(state.routeIdx);

		if (Objects.equals(nextLink.getLinkId(), state.headLink)) {
			throw new IllegalStateException("Train %s is trying to enter link %s from itself. Such Loop connections are not supported".formatted(state.driver.getId(), state.headLink));
		}

		// Check for disallowed links
		if (state.routeIdx > 0) {
			RailLink currentLink = state.route.get(state.routeIdx - 1);

			if (currentLink.isDisallowedNextLink(nextLink.getLinkId()))
				throw new IllegalStateException("Train " + state.driver.getId() + " is trying to enter the disallowed link " + nextLink.getLinkId() + " from link " + currentLink.getLinkId() + ".");
		}

		// Check if needs to reverse
		if (event.type != UpdateEvent.Type.REVERSE_TRAIN && nextLink.isOppositeLink(state.headLink)) {
			if (state.train.reversible() < 0)
				throw new IllegalStateException("Train " + state.driver.getId() + " is trying to enter the opposite link " + nextLink.getLinkId() + " with a non-reversible train.");

			// Reschedule the event
			if (event.lastArrivalTime > -1) {
				// The time used for stopping is used for reversing
				event.plannedTime = Math.max(time, event.lastArrivalTime + state.train.reversible());
			} else
				event.plannedTime = time + state.train.reversible();

			event.type = UpdateEvent.Type.REVERSE_TRAIN;
			return;
		}

		int nextRouteIdx = state.routeIdx + 1;

		// Reverse-state reconstruction must use the pre-move geometry.
		Id<Link> previousHeadLink = state.headLink;
		Id<Link> previousTailLink = state.tailLink;
		double previousHeadPosition = state.headPosition;
		double previousTailPosition = state.tailPosition;

		// A reversal moves the body onto the departure route, which is only safe when the train already
		// holds that track. Otherwise it keeps standing on its arrival track, asks for the reservation
		// again on every poll and reverses as soon as the departure track under its body is free.
		if (event.type == UpdateEvent.Type.REVERSE_TRAIN) {

			List<RailLink> unheld = unheldReverseBody(state, nextLink, nextRouteIdx, previousHeadLink,
				previousHeadPosition, previousTailLink, previousTailPosition);

			if (!unheld.isEmpty()) {
				log.debug("Train {} waits to reverse, body links not held: {}", state.driver.getId(),
					unheld.stream().map(RailLink::getLinkId).toList());
				event.plannedTime = time + config.getPollInterval();
				return;
			}
		}

		// On route departure the head link is null
		createEvent(new LinkLeaveEvent(time, state.driver.getVehicle().getId(), state.headLink));

		assert resources.isBlockedBy(nextLink, state) : "Link has to be blocked by driver when entered";

		if (event.type == UpdateEvent.Type.REVERSE_TRAIN) {
			reverseTrain(time, state, nextLink, previousHeadLink, previousHeadPosition, previousTailLink, previousTailPosition, nextRouteIdx);
		} else {
			state.headLink = nextLink.getLinkId();
			state.headPosition = 0;
			state.routeIdx = nextRouteIdx;
		}

		assert RailsimCalc.checkTrainLength(state) : String.format("Train %s length incorrect at t=%.2f, link=%s", state.driver.getId(), time, state.headLink);

		// Reset waiting flag
		event.waitingForLink = false;
		event.lastArrivalTime = -1;
		event.type = UpdateEvent.Type.ENTER_LINK;

		state.driver.notifyMoveOverNode(state.headLink);
		createEvent(new LinkEnterEvent(time, state.driver.getVehicle().getId(), state.headLink));

		ttdHandler.writePosition(state, null);

		decideTargetSpeed(event, state);

		createEvent(state.asEvent(time));

		decideNextUpdate(event);
	}

	/**
	 * Reverse the train.
	 */
	private void reverseTrain(double time, TrainState state, RailLink nextLink, Id<Link> previousHeadLink, double previousHeadPosition,
							  Id<Link> previousTailLink, double previousTailPosition, int nextRouteIdx) {

		applyReverseGeometry(state, computeReverseGeometry(state, nextLink, nextRouteIdx, previousHeadLink,
			previousHeadPosition, previousTailLink, previousTailPosition));

		// The approved distance is measured from the head. The reversal moves the head forward along the
		// departure route without driving, so the distance it jumped is no longer ahead of the train.
		double jump = resources.getLink(previousHeadLink).length - previousHeadPosition;
		for (int i = nextRouteIdx - 1; i < state.routeIdx - 1; i++) {
			jump += state.route.get(i).length;
		}
		jump += state.headPosition;
		state.approvedDist = Math.max(0, state.approvedDist - jump);

		// Keep the time-distance head reference aligned when the train flips direction.
		state.cumulativeDistance += state.train.length();

		releaseReverseReservations(time, state);
	}

	/**
	 * Geometry of a reversal, before it is applied to the train state.
	 */
	private record ReverseGeometry(Id<Link> headLink, double headPosition, int routeIdx, Id<Link> tailLink,
								   double tailPosition) {
	}

	/**
	 * Compute the state a reversal produces. {@link #unheldReverseBody} needs the resulting body before
	 * the train is actually moved.
	 */
	private ReverseGeometry computeReverseGeometry(TrainState state, RailLink nextLink, int nextRouteIdx,
												   Id<Link> previousHeadLink, double previousHeadPosition,
												   Id<Link> previousTailLink, double previousTailPosition) {

		// Train is fully contained on the current link. Keep the tail on the current link and flip the head
		// onto the opposite link so routeIdx still means "first link the head has not entered yet".
		if (nextLink.isOppositeLink(previousTailLink)) {

			return new ReverseGeometry(nextLink.getLinkId(), nextLink.length - previousTailPosition, nextRouteIdx,
				previousHeadLink, previousHeadPosition);
		}

		Id<Link> tailLink = nextLink.getLinkId();
		double tailPosition = nextLink.length - previousHeadPosition;

		// Multi-link reverse: find the route element opposite to the old tail.
		RailLink tailReverse = null;
		int tailReverseIdx = nextRouteIdx;
		for (; tailReverseIdx < state.route.size(); tailReverseIdx++) {
			RailLink link = state.route.get(tailReverseIdx);
			if (link.isOppositeLink(previousTailLink)) {
				tailReverse = link;
				break;
			}
		}

		if (tailReverse != null) {
			return new ReverseGeometry(tailReverse.getLinkId(), tailReverse.length - previousTailPosition,
				tailReverseIdx + 1, tailLink, tailPosition);
		}

		// Reconstruct the new head by walking train length along the reversed route.
		double remainingLength = state.train.length();
		RailLink headLink = nextLink;
		double headPosition = tailPosition;
		int headIdx = nextRouteIdx - 1;

		double available = headLink.length - headPosition;
		while (FuzzyUtils.greaterThan(remainingLength, available) || (FuzzyUtils.equals(remainingLength, available) && headIdx + 1 < state.route.size()
			&& !state.isStop(headLink.getLinkId()))) {
			remainingLength -= available;
			headIdx++;

			if (headIdx >= state.route.size()) {
				throw new IllegalStateException(("Train %s is trying to reverse on a route that does not contain enough links for %s. " +
					"Make sure that a single transit line contains all links and stops needed for reversing.")
					.formatted(state.driver.getVehicle().getId(), previousTailLink));
			}

			headLink = state.route.get(headIdx);
			headPosition = 0;
			available = headLink.length;
		}

		return new ReverseGeometry(headLink.getLinkId(), headPosition + remainingLength, headIdx + 1, tailLink,
			tailPosition);
	}

	private void applyReverseGeometry(TrainState state, ReverseGeometry geometry) {
		state.headLink = geometry.headLink();
		state.headPosition = geometry.headPosition();
		state.routeIdx = geometry.routeIdx();
		state.tailLink = geometry.tailLink();
		state.tailPosition = geometry.tailPosition();
	}

	/**
	 * Links of the body a reversal would produce whose physical track the train does not hold, i.e.
	 * resources reserved by another train or by nobody. Holding any direction link of a resource is
	 * enough, since a fixed block resource keeps other trains out as long as the driver holds one of its
	 * links.
	 */
	private List<RailLink> unheldReverseBody(TrainState state, RailLink nextLink, int nextRouteIdx,
											 Id<Link> previousHeadLink, double previousHeadPosition,
											 Id<Link> previousTailLink, double previousTailPosition) {

		ReverseGeometry geometry = computeReverseGeometry(state, nextLink, nextRouteIdx, previousHeadLink,
			previousHeadPosition, previousTailLink, previousTailPosition);

		List<RailLink> unheld = new ArrayList<>();
		List<RailLink> body = bodyLinks(state.route, geometry.routeIdx(), geometry.headPosition(), state.train.length());
		for (int i = 0; i < body.size(); i++) {
			RailLink link = body.get(i);
			double occupiedEnd = i == 0 ? geometry.headPosition() : link.length;
			if (!isHeld(state, link, occupiedEnd)) {
				unheld.add(link);
			}
		}

		return unheld;
	}

	/**
	 * Whether the physical track of a link is reserved by the train. A fixed block resource is reserved per
	 * driver: once the driver holds one of its links, it holds the resource in any direction. A moving block
	 * reserves a distance on each link, which must cover the body up to its furthest occupied position.
	 */
	private boolean isHeld(TrainState state, RailLink link, double occupiedEnd) {
		if (link.getResource().getType() != ResourceType.fixedBlock) {
			return FuzzyUtils.greaterEqualThan(link.getReservedDistance(state), occupiedEnd);
		}
		for (RailLink other : link.getResource().getLinks()) {
			if (resources.isBlockedBy(other, state)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Release the reservations on arrival links that the new body no longer covers.
	 * <p>
	 * A reversal re-defines the train body without passing through {@link #leaveLink}, which only ever
	 * releases {@link TrainState#tailLink}. After the reversal the tail walks along the *departure*
	 * links, so the reservations of the arrival links behind the body are never released. Since a
	 * resource is only freed once the driver holds none of its links, the whole track section would stay
	 * blocked while physically empty.
	 */
	private void releaseReverseReservations(double time, TrainState state) {

		List<RailLink> body = bodyLinks(state);
		Set<Id<Link>> bodyIds = new HashSet<>();
		for (RailLink link : body) {
			bodyIds.add(link.getLinkId());
		}

		// A route may visit a link twice: never touch a reservation that is still ahead of the head.
		Set<Id<Link>> ahead = new HashSet<>();
		for (int i = Math.max(0, state.routeIdx); i < state.route.size(); i++) {
			ahead.add(state.route.get(i).getLinkId());
		}

		for (int i = Math.max(0, state.routeIdx - 1); i >= 0; i--) {
			RailLink link = state.route.get(i);

			if (bodyIds.contains(link.getLinkId()) || ahead.contains(link.getLinkId()))
				continue;

			if (!resources.isBlockedBy(link, state))
				continue;

			// Do not free a resource that the body still occupies: its link in the body has to be
			// reserved, otherwise the release would open the track below the train.
			boolean covered = true;
			for (RailLink bodyLink : body) {
				if (bodyLink.getResource() == link.getResource() && !resources.isBlockedBy(bodyLink, state)) {
					covered = false;
					break;
				}
			}

			if (covered) {
				// Same headway rule as when the tail leaves a link.
				if (link.minimumHeadwayTime == 0)
					disposition.unblockRailLink(time, state.driver, link);
				else
					updateQueue.add(new UpdateEvent(state, link, time));
			}
		}
	}

	private void leaveLink(double time, UpdateEvent event) {

		TrainState state = event.state;

		updatePosition(time, event);

		RailLink tailLink = resources.getLink(state.tailLink);

		// Forced position updates can make a queued leave-link event stale, i.e. the tail may be before or
		// beyond the end of its link. While it is beyond, the distance past the boundary is its position on
		// the next link, and every link that is really left has to be released.
		List<RailLink> released = new ArrayList<>(1);
		while (!FuzzyUtils.lessThan(state.tailPosition, tailLink.length)) {

			RailLink nextTailLink = nextTailLink(state);
			Objects.requireNonNull(nextTailLink, () -> "Could not find next link in route " + state.tailLink);

			createEvent(new RailsimTrainLeavesLinkEvent(time, state.driver.getVehicle().getId(), state.tailLink));

			// Positions within the tolerance of the boundary are the boundary (see FuzzyUtils), everything
			// beyond it is the tail's position on the next link.
			double overshoot = FuzzyUtils.greaterThan(state.tailPosition, tailLink.length)
				? state.tailPosition - tailLink.length : 0;
			state.tailLink = nextTailLink.getLinkId();
			state.tailPosition = overshoot;

			released.add(tailLink);

			// The next tail link can be the same link: a new route usually starts on the link where the previous
			// one ended (see nextTailLink). Its position has been reduced above, so the loop has to stop here.
			if (Objects.equals(state.tailLink, tailLink.getLinkId()))
				break;

			tailLink = nextTailLink;
		}

		assert RailsimCalc.checkTrainLength(state) : String.format("Train %s length incorrect at t=%.2f, link=%s", state.driver.getId(), time, state.headLink);

		decideTargetSpeed(event, state);

		decideNextUpdate(event);

		for (RailLink link : released) {
			if (link.minimumHeadwayTime == 0)
				unblockTrack(time, state, link);
			else
				updateQueue.add(new UpdateEvent(state, link, time));
		}
	}

	/**
	 * Next link of the tail in the route, or in the previous route across a circulation boundary.
	 */
	private RailLink nextTailLink(TrainState state) {

		RailLink nextTailLink = null;
		// Find the next link in the route. The tail is at most one train length behind the head, so the
		// nearest occurrence of the tail link is the one the tail is on, unless the route returns to that
		// link within less than one train length.
		for (int i = state.routeIdx; i >= 1; i--) {
			if (state.route.get(i - 1).getLinkId().equals(state.tailLink)) {
				nextTailLink = state.route.get(i);
				break;
			}
		}

		// Check element of previous route as well
		if (nextTailLink == null)
			for (int i = state.previousRoute.size() - 1; i >= 0; i--) {
				if (state.previousRoute.get(i).getLinkId().equals(state.tailLink)) {
					// Use next link from current route if it is the last
					nextTailLink = i == state.previousRoute.size() - 1 ? state.route.getFirst() : state.previousRoute.get(i + 1);
					break;
				}
			}

		return nextTailLink;
	}

	/**
	 * Unblocks a link.
	 */
	private void unblockTrack(double time, TrainState state, RailLink unblockLink) {
		disposition.unblockRailLink(time, state.driver, unblockLink);
		releaseResourceSiblings(time, state, unblockLink);
	}

	/**
	 * Release the train's reservations on the other links of the resource of {@code released}, except
	 * the links the body still stands on and the links that are still ahead of the head. A resource
	 * stays blocked as long as the driver holds any of its links, so leaving it in one direction is not
	 * enough once the train does not occupy it any more.
	 */
	private void releaseResourceSiblings(double time, TrainState state, RailLink released) {

		// A moving block reservation is kept per link and distance and is released link by link when
		// the tail leaves it. Only a fixed block resource blocks all of its links together.
		if (released.getResource().getType() != ResourceType.fixedBlock)
			return;

		// Usually the train holds no other link of the resource; skip the route scans below then.
		boolean holdsSibling = false;
		for (RailLink other : released.getResource().getLinks()) {
			if (other != released && resources.isBlockedBy(other, state)) {
				holdsSibling = true;
				break;
			}
		}
		if (!holdsSibling)
			return;

		Set<Id<Link>> bodyIds = new HashSet<>();
		for (RailLink link : bodyLinks(state)) {
			bodyIds.add(link.getLinkId());
		}

		Set<Id<Link>> ahead = new HashSet<>();
		for (int i = Math.max(0, state.routeIdx); i < state.route.size(); i++) {
			ahead.add(state.route.get(i).getLinkId());
		}

		for (RailLink other : released.getResource().getLinks()) {
			if (other == released || bodyIds.contains(other.getLinkId()) || ahead.contains(other.getLinkId())) {
				continue;
			}
			if (resources.isBlockedBy(other, state)) {
				disposition.unblockRailLink(time, state.driver, other);
			}
		}
	}

	/**
	 * Links physically covered by the train body, walking back from the head by the train length. The
	 * recorded tail is deliberately not used, so that a stale tail cannot hide track the train has
	 * already left.
	 */
	private List<RailLink> bodyLinks(TrainState state) {
		return bodyLinks(state.route, state.routeIdx, state.headPosition, state.train.length());
	}

	/**
	 * Links physically covered by a body on the given route geometry.
	 */
	private static List<RailLink> bodyLinks(List<RailLink> route, int routeIdx, double headPosition, double length) {

		List<RailLink> body = new ArrayList<>();
		double remaining = length;

		for (int i = routeIdx - 1; i >= 0; i--) {
			RailLink link = route.get(i);
			body.add(link);
			// The head covers its link up to the head position, every link behind it completely.
			double covered = i == routeIdx - 1 ? headPosition : link.length;
			if (FuzzyUtils.lessEqualThan(remaining, covered)) {
				break;
			}
			remaining -= covered;
		}

		return body;
	}

	/**
	 * Update position within a link and decides on next update.
	 */
	private void updatePosition(double time, UpdateEvent event) {

		TrainState state = event.state;

		double elapsed = time - state.timestamp;

		if (elapsed == 0)
			return;

		double accelTime = (state.targetSpeed - state.speed) / state.acceleration;

		double dist;
		if (state.acceleration == 0) {
			dist = state.speed * elapsed;

		} else if (accelTime < elapsed) {

			// Travelled distance under constant acceleration
			dist = RailsimCalc.calcTraveledDist(state.speed, accelTime, state.acceleration);

			// Remaining time at constant speed
			if (state.acceleration > 0)
				dist += RailsimCalc.calcTraveledDist(state.targetSpeed, elapsed - accelTime, 0);

			// Target speed was reached
			state.speed = state.targetSpeed;
			state.acceleration = 0;

		} else {

			// Acceleration was constant the whole time
			dist = RailsimCalc.calcTraveledDist(state.speed, elapsed, state.acceleration);
			state.speed = state.speed + elapsed * state.acceleration;

			if (FuzzyUtils.equals(state.speed, state.targetSpeed)) {
				state.speed = state.targetSpeed;
				state.acceleration = 0;
			}

		}

		assert FuzzyUtils.greaterEqualThan(dist, 0) : "Travel distance must be positive, but was" + dist;

		// This corrects inaccuracy happening when the train is at the end of the link
		// Should very rarely be necessary
		if (FuzzyUtils.greaterThan(state.headPosition + dist, resources.getLink(state.headLink).length)) {
			// Dist will be dist to end of link
			dist = resources.getLink(state.headLink).length - state.headPosition;
		}
		// In the same way also correct the speed
		if (FuzzyUtils.greaterThan(state.speed, state.allowedMaxSpeed)) {
			state.speed = state.allowedMaxSpeed;
			state.acceleration = 0;
		}

		state.cumulativeDistance += dist;
		state.headPosition += dist;
		state.tailPosition += dist;
		state.approvedDist -= dist;

		// The train always drives to the end of its head link, so it can pass the end of a short approved
		// window, and floating point noise adds to that. A negative approved distance yields NaN as target
		// speed in RailsimCalc.calcTargetSpeed(), after which the train drives backwards.
		if (state.approvedDist < 0)
			state.approvedDist = 0;

		if (Double.isFinite(state.targetDecelDist)) {
			state.targetDecelDist -= dist;
		}

		// When trains are put into the network their tail may be longer than the current link
		// this assertion may not hold depending on the network
//		assert state.routeIdx <= 2 || FuzzyUtils.greaterEqualThan(state.tailPosition, 0) : "Illegal state update. Tail position should not be negative";

		assert FuzzyUtils.greaterEqualThan(state.headPosition, 0) : "Head position must be positive";
		assert FuzzyUtils.lessEqualThan(state.speed, state.allowedMaxSpeed) : "Speed must be less equal than the allowed speed";
		assert FuzzyUtils.greaterEqualThan(state.approvedDist, 0) : "Approved distance must be positive";

		state.timestamp = time;

		ttdHandler.calculateDelay(state);

		// Only emit events on certain occasions
		if (event.type == UpdateEvent.Type.ENTER_LINK || event.type == UpdateEvent.Type.LEAVE_LINK || event.type == UpdateEvent.Type.POSITION || event.type == UpdateEvent.Type.SPEED_CHANGE)
			createEvent(state.asEvent(time));
	}

	/**
	 * Handle transit stop and update the state.
	 *
	 * @return stop time
	 */
	private double handleTransitStop(double time, TrainState state) {

		assert state.pt != null : "Pt driver must be present";

		ttdHandler.writePosition(state, state.nextStop);

		// Time needs to be rounded to current sim step
		double stopTime = state.pt.handleTransitStop(state.nextStop, Math.ceil(time));
		// If stop time > 0, train has not yet departed
		if (stopTime <= 0)
			state.nextStop = state.pt.getNextTransitStop();

		return stopTime;
	}

	/**
	 * Decide which update is the earliest and needs to be the next.
	 */
	private void decideNextUpdate(UpdateEvent event) {

		TrainState state = event.state;
		RailLink currentLink = resources.getLink(state.headLink);

		// (1) max speed reached
		double accelDist = Double.POSITIVE_INFINITY;
		if (state.acceleration > 0 && FuzzyUtils.greaterThan(state.targetSpeed, state.speed)) {
			accelDist = RailsimCalc.calcTraveledDist(state.speed, (state.targetSpeed - state.speed) / state.acceleration, state.acceleration);
		}

		// (2) start deceleration
		double decelDist = state.targetDecelDist;

		assert FuzzyUtils.greaterEqualThan(decelDist, 0) : "Deceleration distance must be larger than 0, but was " + decelDist;

		// (3) next link needs reservation
		double reserveDist = Double.POSITIVE_INFINITY;
		if (!state.isRouteAtEnd() && !event.isAwaitingReservation()) {

			// Check first if more distance than for the next stop is needed
			double nextStop = distToNextStop(state);

			if (!FuzzyUtils.equals(state.approvedDist, nextStop)) {
				double requiredDist = RailsimCalc.calcReservationDistance(state, currentLink);
				// when the approved distance is equal to the required distance, new reservation needs to be made
				reserveDist = state.approvedDist - requiredDist;
			}

			// With moving blocks the reserve distance might not be set to 0, but rather the accel or decel distance
			if (reserveDist < 0)
				reserveDist = 0;

			// Outside of block track the reserve distance is always greater 0
			// infinite loops would occur otherwise
			if (!(event.type != UpdateEvent.Type.BLOCK_TRACK || FuzzyUtils.greaterThan(reserveDist, 0))) {
				throw new AssertionError("Reserve distance must be positive, but was " + reserveDist);
			}
		}

		// (4) tail link changes
		double tailDist = resources.getLink(state.tailLink).length - state.tailPosition;

		// (5) head link changes
		double headDist = currentLink.length - state.headPosition;

		assert FuzzyUtils.greaterEqualThan(tailDist, 0) : "Tail distance must be positive";
		assert FuzzyUtils.greaterEqualThan(headDist, 0) : "Head distance must be positive";

		// Find the earliest required update

		double dist;
		if (FuzzyUtils.lessEqualThan(tailDist, decelDist) &&
			FuzzyUtils.lessEqualThan(tailDist, reserveDist) &&
			FuzzyUtils.lessEqualThan(tailDist, headDist) &&
			FuzzyUtils.lessEqualThan(tailDist, accelDist)) {

			// leave link has priority, and is ensured to be executed before others at same time step
			// otherwise train might block links of same length as itself

			dist = tailDist;
			event.type = UpdateEvent.Type.LEAVE_LINK;

		} else if (reserveDist <= accelDist && reserveDist <= decelDist && reserveDist <= tailDist && reserveDist <= headDist) {
			dist = reserveDist;
			event.type = UpdateEvent.Type.BLOCK_TRACK;
		} else if (accelDist <= decelDist && accelDist <= reserveDist && accelDist <= tailDist && accelDist <= headDist) {
			dist = accelDist;
			event.type = UpdateEvent.Type.SPEED_CHANGE;
		} else if (decelDist <= accelDist && decelDist <= reserveDist && decelDist <= tailDist && decelDist <= headDist) {
			dist = decelDist;
			event.type = UpdateEvent.Type.SPEED_CHANGE;
		} else {
			dist = headDist;
			event.type = UpdateEvent.Type.ENTER_LINK;
		}

		assert FuzzyUtils.greaterEqualThan(dist, 0) : "Distance for next update must be positive";

		// dist is the minimum of all supplied distances
		event.plannedTime = state.timestamp + RailsimCalc.calcRequiredTime(state, dist);

		// There could be old reservations events that need to be checked first
		if (event.isAwaitingReservation() && event.checkReservation < state.timestamp) {
			event.checkReservation = state.timestamp;
		}

		// insert reservation event if necessary
		if (event.isAwaitingReservation() && event.plannedTime > event.checkReservation) {

			event.type = UpdateEvent.Type.WAIT_FOR_RESERVATION;
			event.plannedTime = event.checkReservation;
		}

		assert Double.isFinite(event.plannedTime) : "Planned update time must be finite, but was " + event.plannedTime;
		assert event.plannedTime >= state.timestamp : "Planned time must be after current time";

	}

	/**
	 * Distance from the head to the end of the next stop link. {@link RailsimCalc#calcDistToNextStop} only
	 * looks ahead of the head link, so a train that is already running along its stop link reports the stop
	 * after that one instead.
	 */
	private double distToNextStop(TrainState state) {
		RailLink head = resources.getLink(state.headLink);
		if (state.isStop(state.headLink))
			return head.length - state.headPosition;
		return RailsimCalc.calcDistToNextStop(state, head);
	}

	/**
	 * Calculates possible target speed, consequential acceleration depending on current state.
	 */
	private void decideTargetSpeed(UpdateEvent event, TrainState state) {

		// Distance to next link
		RailLink currentLink = resources.getLink(state.headLink);

		double dist = currentLink.length - state.headPosition;
		state.allowedMaxSpeed = retrieveAllowedMaxSpeed(state);

		// Lookahead window
		double window = RailsimCalc.calcTraveledDist(state.allowedMaxSpeed, state.allowedMaxSpeed / state.train.deceleration(),
			-state.train.deceleration()) + currentLink.length;

		double advisedSpeed = state.approvedSpeed != 0 ? Math.min(state.approvedSpeed, state.allowedMaxSpeed) : state.allowedMaxSpeed;
		double minAllowed = advisedSpeed;

		state.targetSpeed = advisedSpeed;
		state.targetDecelDist = Double.POSITIVE_INFINITY;

		boolean stop = false;

		// Set speed approved by disposition
		if (state.approvedSpeed < minAllowed) {

			RailsimCalc.SpeedTarget target = RailsimCalc.calcTargetSpeed(state.approvedDist,
				state.train.acceleration(), state.train.deceleration(),
				state.speed, state.allowedMaxSpeed, state.approvedSpeed);

//			assert FuzzyUtils.greaterEqualThan(target.decelDist(), 0) : "Decel dist is " + target.decelDist() + ", stopping is not possible";

			// Because of numerical inaccuracies, the decel dist might be slightly negative
			if (FuzzyUtils.lessEqualThan(target.decelDist(), 0)) {
				state.targetSpeed = state.approvedSpeed;
				state.targetDecelDist = Double.POSITIVE_INFINITY;
				stop = true;
			} else {
				state.targetSpeed = target.targetSpeed();
				state.targetDecelDist = target.decelDist();
			}
		}

		for (int i = state.routeIdx; i <= state.route.size() && !stop; i++) {

			RailLink link;
			double allowed;
			if (i == state.route.size()) {
				link = null;
				allowed = 0;
			} else {
				link = state.route.get(i);

				// If the previous link is a transit stop the speed needs to be 0 at the next link
				// train stops at the very end of a link
				if (i > 0 && state.isStop(state.route.get(i - 1).getLinkId()))
					allowed = 0;
				else
					allowed = link.getAllowedFreespeed(state.driver);
			}

			// Only need to consider if speed is lower than the allowed speed
			if (!FuzzyUtils.equals(dist, 0) && allowed <= minAllowed) {
				RailsimCalc.SpeedTarget target = RailsimCalc.calcTargetSpeed(dist, state.train.acceleration(), state.train.deceleration(),
					state.speed, advisedSpeed, Math.min(state.allowedMaxSpeed, allowed));

				// This assertion does not hold when the max speed on links is adjusted by network changes
				// assert FuzzyUtils.greaterEqualThan(target.decelDist(), 0) : "Decel dist must be greater than 0, or stopping is not possible";

				if (FuzzyUtils.lessEqualThan(target.decelDist(), 0)) {
					// Need to decelerate now
					state.targetSpeed = allowed;
					state.targetDecelDist = Double.POSITIVE_INFINITY;
					break;
				} else if (target.decelDist() < state.targetDecelDist && target.targetSpeed() <= state.targetSpeed) {

					// Decelerate later
					state.targetSpeed = target.targetSpeed();
					state.targetDecelDist = target.decelDist();

				} else if (target.targetSpeed() > state.targetSpeed && !Double.isFinite(state.targetDecelDist)) {
					// Acceleration is required
					state.targetSpeed = target.targetSpeed();
					state.targetDecelDist = target.decelDist();
				}
			}

			if (link != null)
				dist += link.length;

			if (FuzzyUtils.greaterEqualThan(dist, window))
				break;

			minAllowed = allowed;
		}

		// Calc accel depending on target
		if (FuzzyUtils.equals(state.speed, state.targetSpeed)) {
			state.acceleration = 0;
		} else if (FuzzyUtils.lessThan(state.speed, state.targetSpeed)) {
			state.acceleration = state.train.acceleration();
		} else {
			state.acceleration = -state.train.deceleration();
		}

		assert FuzzyUtils.equals(state.targetSpeed, state.speed) || state.acceleration != 0 : "Acceleration must be set if target speed is different than current";
		assert FuzzyUtils.greaterThan(state.targetDecelDist, 0) : "Target decel must be greater than 0 after updating";

	}

	/**
	 * Allowed speed for the train.
	 */
	private double retrieveAllowedMaxSpeed(TrainState state) {

		double maxSpeed = resources.getLink(state.headLink).getAllowedFreespeed(state.driver);

		// get minium allowed speed on all links occupied by the train, i.e. the vehicle length measured
		// back from the head. The tail link is only bookkeeping and can lag behind the real tail.
		double back = state.headPosition;
		for (int i = state.routeIdx - 2; i >= 0 && FuzzyUtils.lessThan(back, state.train.length()); i--) {
			RailLink link = state.route.get(i);
			maxSpeed = Math.min(maxSpeed, link.getAllowedFreespeed(state.driver));
			back += link.length;
		}

		return maxSpeed;
	}

	/**
	 * Remove all trains from simulation and generate events at the end of the day.
	 *
	 * @param now end of daytime
	 */
	void clearTrains(double now) {

		for (TrainState train : trainManager.getActiveTrains()) {
			eventsManager.processEvent(new VehicleAbortsEvent(now, train.driver.getVehicle().getId(), train.headLink));
			eventsManager.processEvent(new PersonStuckEvent(now, train.driver.getId(), train.headLink, train.driver.getMode()));
		}
	}
}
