package org.matsim.dsim.simulation.pt;

import com.google.inject.Inject;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.NetworkPartition;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.mobsim.dsim.DistributedDepartureHandler;
import org.matsim.core.mobsim.dsim.DistributedMobsimEngine;
import org.matsim.core.mobsim.dsim.DistributedMobsimVehicle;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.qsim.InternalInterface;
import org.matsim.core.mobsim.qsim.pt.TransitDriverAgent;
import org.matsim.core.mobsim.qsim.pt.TransitQSimEngine;
import org.matsim.dsim.simulation.net.DefaultWait2Link;
import org.matsim.dsim.simulation.net.SimLink;
import org.matsim.dsim.simulation.net.SimNetwork;
import org.matsim.dsim.simulation.net.Wait2Link;
import org.matsim.pt.transitSchedule.api.ChainedDeparture;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.*;
import java.util.stream.Stream;

public class DistributedPtEngine implements DistributedMobsimEngine, DistributedDepartureHandler, Wait2Link {

	private final Scenario scenario;
	private final NetworkPartition partition;
	private final SimNetwork simNetwork;
	private final TransitQSimEngine transitQSimEngine;
	private final Map<Id<Link>, Queue<VehicleAtStop>> activeStops = new HashMap<>();
	private final Map<Id<Link>, Queue<DefaultWait2Link.Waiting>> waitingVehicles = new HashMap<>();
	private final EventsManager em;
	private final Wait2Link vehicleWait2Link;

	private double now;

	@Inject
	public DistributedPtEngine(Scenario scenario, NetworkPartition partition, SimNetwork simNetwork, TransitQSimEngine transitQSimEngine,
							   EventsManager em) {
		this.scenario = scenario;
		this.partition = partition;
		this.simNetwork = simNetwork;
		this.transitQSimEngine = transitQSimEngine;
		this.vehicleWait2Link = new DefaultWait2Link(em);
		this.em = em;
	}

	@Override
	public void beforeMobsim() {

		// find out which links are pt links and hook into the leaveQ handler.
		scenario.getTransitSchedule().getTransitLines().values().stream()
			.flatMap(line -> line.getRoutes().values().stream())
			.map(TransitRoute::getRoute)
			.flatMap(netRoute -> Stream.concat(Stream.of(netRoute.getStartLinkId(), netRoute.getEndLinkId()), netRoute.getLinkIds().stream()))
			.distinct()
			.filter(id -> simNetwork.getLinks().containsKey(id))
			.map(id -> simNetwork.getLinks().get(id))
			.filter(link -> link instanceof SimLink.LocalLink || link instanceof SimLink.SplitInLink)
			.forEach(link -> link.addLeaveHandler(this::onLeaveQueue));

		checkChainedDeparturesArePartitionLocal();

		transitQSimEngine.beforeMobsim();
	}

	/**
	 * When a transit route ends, passengers are handed over to the vehicles of the chained departures, and these vehicles are notified that
	 * they may depart. This requires the vehicles of the chained departures to be on the same partition as the end of the arriving route.
	 * Handing over passengers across partitions is not supported, so we fail early instead of during the simulation.
	 * This should not tyicially occur.
	 */
	private void checkChainedDeparturesArePartitionLocal() {
		var lines = scenario.getTransitSchedule().getTransitLines();
		for (TransitLine line : lines.values()) {
			for (TransitRoute route : line.getRoutes().values()) {
				for (Departure departure : route.getDepartures().values()) {
					// only touch route data if there are chained departures, so that schedules without chains are not affected by this check
					if (departure.getChainedDepartures().isEmpty()) {
						continue;
					}
					Id<Link> endLinkId = route.getRoute().getEndLinkId();
					// only check routes ending on this partition, as only these hand over passengers on this partition
					if (!partition.containsLink(endLinkId)) {
						continue;
					}
					for (ChainedDeparture chain : departure.getChainedDepartures()) {
						TransitRoute chainedRoute = lines.get(chain.getChainedTransitLineId()).getRoutes().get(chain.getChainedRouteId());
						Departure chainedDeparture = chainedRoute.getDepartures().get(chain.getChainedDepartureId());

						// the vehicle continues on its own, which works across partitions
						if (Objects.equals(departure.getVehicleId(), chainedDeparture.getVehicleId())) {
							continue;
						}

						Id<Link> startLinkId = chainedRoute.getRoute().getStartLinkId();
						if (!partition.containsLink(startLinkId)) {
							throw new IllegalStateException(("Departure %s of route %s (line %s) ends on link %s, which is on partition %d. Its chained " +
								"departure %s of route %s (line %s) starts on link %s, which is on partition %d. Chained departures with different " +
								"vehicles across partitions are not supported by the DSim. Use fewer partitions or provide a network partitioning " +
								"(config:dsim.partitioning=none) which puts both links on the same partition.").formatted(
								departure.getId(), route.getId(), line.getId(), endLinkId, partition.getIndex(),
								chainedDeparture.getId(), chainedRoute.getId(), chain.getChainedTransitLineId(), startLinkId,
								scenario.getNetwork().getPartitioning().getPartition(startLinkId)
							));
						}
					}
				}
			}
		}
	}

	@Override
	public void doSimStep(double now) {
		this.now = now;

		var it = activeStops.entrySet().iterator();
		while (it.hasNext()) {
			var entry = it.next();
			while (headVehicleReady(entry.getValue(), now)) {
				var linkVehicle = entry.getValue().remove();
				linkVehicle.link().pushVehicle(linkVehicle.vehicle(), SimLink.LinkPosition.QEnd, now);
			}
			if (entry.getValue().isEmpty()) {
				it.remove();
			}
		}
		transitQSimEngine.doSimStep(now);
	}

	private boolean headVehicleReady(Queue<VehicleAtStop> queue, double now) {
		return !queue.isEmpty() && queue.peek().vehicle().getEarliestLinkExitTime() <= now;
	}

	@Override
	public boolean accept(DistributedMobsimVehicle vehicle, SimLink link, double now) {

		// TODO: Check if this is correct

		if (!(vehicle.getDriver() instanceof TransitDriverAgent)) {
			return vehicleWait2Link.accept(vehicle, link, now);
		}

		waitingVehicles
			.computeIfAbsent(link.getId(), _ -> new ArrayDeque<>())
			.add(new DefaultWait2Link.Waiting(vehicle, link));
		return true;
	}

	@Override
	public void moveWaiting(double now) {
		vehicleWait2Link.moveWaiting(now);

		var it = waitingVehicles.values().iterator();
		while (it.hasNext()) {
			var entry = it.next();
			while (!entry.isEmpty()) {
				var veh = entry.peek().vehicle();
				var link = entry.peek().link();
				if (moveWaitingVehicle(veh, link, now)) {
					entry.remove();
				} else {
					break;
				}
			}
			if (entry.isEmpty()) {
				it.remove();
			}
		}
	}

	@Override
	public boolean handleDeparture(double now, MobsimAgent agent, Id<Link> linkId) {
		return transitQSimEngine.handleDeparture(now, agent, linkId);
	}

	@Override
	public void setInternalInterface(InternalInterface internalInterface) {
		transitQSimEngine.setInternalInterface(internalInterface);
	}

	@Override
	public void afterMobsim() {
		transitQSimEngine.afterMobsim();
		vehicleWait2Link.afterMobsim();

		for (var q : waitingVehicles.values()) {
			for (var waiting : q) {
				dispatchStuckEvents(waiting.vehicle());
			}
		}
		waitingVehicles.clear();

		for (var q : activeStops.values()) {
			for (var vehAtStop : q) {
				dispatchStuckEvents(vehAtStop.vehicle());
			}
		}
		activeStops.clear();
	}

	private void dispatchStuckEvents(DistributedMobsimVehicle veh) {
		var linkId = veh.getCurrentLinkId();
		em.processEvent(new PersonStuckEvent(now, veh.getDriver().getId(), linkId, veh.getDriver().getMode()));
		for (var p : veh.getPassengers()) {
			em.processEvent(new PersonStuckEvent(now, p.getId(), linkId, p.getMode()));
		}
	}

	@Override
	public double getEnginePriority() {
		return 1.;
	}

	private boolean moveWaitingVehicle(DistributedMobsimVehicle vehicle, SimLink link, double now) {

		if (!link.isAccepting(SimLink.LinkPosition.Buffer, now)) {
			return false;
		}

		// let the vehicle enter traffic
		var tda = (TransitDriverAgent) vehicle.getDriver();
		em.processEvent(new VehicleEntersTrafficEvent(
			now, vehicle.getDriver().getId(), link.getId(), vehicle.getId(),
			vehicle.getDriver().getMode(), 1.0)
		);

		// If a vehicle wants to stop on this link, we let it stop. If the stop has a duration of 0, we immediately check whether the
		// next stop is on the same link. The for-loop stops once the next stop is not on the same link. In that case we
		// push the vehicle into the link's buffer.
		for (var stop = tda.getNextTransitStop(); stopOnLink(stop, link); stop = tda.getNextTransitStop()) {
			var delay = tda.handleTransitStop(stop, now);
			if (delay > 0.0) {
				vehicle.setEarliestLinkExitTime(now + delay);
				activeStops
					.computeIfAbsent(link.getId(), _ -> new PriorityQueue<>(new VehAtStopComparator()))
					.add(new VehicleAtStop(vehicle, link));
				return true;
			}
		}
		if (tda.isWantingToArriveOnCurrentLink()) {
			// put the vehicle into the queue so that the network engine can handle the arrival of the vehicle
			link.pushVehicle(vehicle, SimLink.LinkPosition.QEnd, now);
		} else {
			link.pushVehicle(vehicle, SimLink.LinkPosition.Buffer, now);
		}
		return true;
	}

	private static boolean stopOnLink(TransitStopFacility stop, SimLink link) {
		return stop != null && stop.getLinkId().equals(link.getId());
	}

	private SimLink.OnLeaveQueueInstruction onLeaveQueue(DistributedMobsimVehicle vehicle, SimLink link, double now) {

		// we are responsible for TransitDrivers and their vehicles
		if (vehicle.getDriver() instanceof TransitDriverAgent tda) {
			return handleTransitStop(tda, vehicle, link, now);
		} else {
			return SimLink.OnLeaveQueueInstruction.MoveToBuffer;
		}
	}

	private SimLink.OnLeaveQueueInstruction handleTransitStop(
		TransitDriverAgent driver, DistributedMobsimVehicle vehicle, SimLink link, double now) {

		var stop = driver.getNextTransitStop();
		if (stop == null || !stop.getLinkId().equals(link.getId())) {
			// if there is no more stop, or if the next stop is not on this link, keep moving.
			return SimLink.OnLeaveQueueInstruction.MoveToBuffer;
		}

		var delay = driver.handleTransitStop(stop, now);
		if (delay <= 0.) {
			// the vehicle has delivered passengers without delay. Put it back into the queue without adjusting the
			// vehicle's departure time. This causes this handler to be called again immediately. This is necessary
			// for the case of a vehicle having another stop on the same link. If not, the check for the next stop's
			// link-id above will result in a signal to MoveToBuffer and the vehicle can progress on its network route
			return SimLink.OnLeaveQueueInstruction.BlockQueue;
		}

		vehicle.setEarliestLinkExitTime(now + delay);
		if (stop.getIsBlockingLane()) {
			// the vehicle stops on the link and blocks the following vehicles
			return SimLink.OnLeaveQueueInstruction.BlockQueue;
		} else {
			// the vehicle stops outside the link (e.g. inside a booth) and the following vehicles can pass
			activeStops
				.computeIfAbsent(link.getId(), _ -> new PriorityQueue<>(new VehAtStopComparator()))
				.add(new VehicleAtStop(vehicle, link));
			return SimLink.OnLeaveQueueInstruction.RemoveVehicle;
		}
	}

	private record VehicleAtStop(DistributedMobsimVehicle vehicle, SimLink link) {
	}

	private static class VehAtStopComparator implements Comparator<VehicleAtStop> {

		private final Comparator<VehicleAtStop> timeComparator = Comparator.comparingDouble(e -> e.vehicle().getEarliestLinkExitTime());

		@Override
		public int compare(VehicleAtStop o1, VehicleAtStop o2) {
			var timeResult = timeComparator.compare(o1, o2);
			if (timeResult == 0) {
				return o1.vehicle().getId().compareTo(o2.vehicle().getId());
			} else {
				return timeResult;
			}
		}
	}
}
