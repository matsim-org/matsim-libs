/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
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

package org.matsim.analysis.pt.stats;

import jakarta.annotation.Nullable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.NetworkCleaner;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * Distance of the fastest car path between two links, the PT counterpart of DRT's unshared ride distance. Paths are routed
 * at the start of the departure's travel time bin and cached per (from link, to link, bin).
 * <p>
 * distance = Σ length of the path links + length of the destination link; 0 if origin and destination are the same link.
 * Routing uses the largest strongly connected part of the car network; links outside it are replaced by the link of that
 * part nearest to their end node.
 */
public final class CarDirectDistance {

	private static final Logger log = LogManager.getLogger(CarDirectDistance.class);

	private final Network network;
	private final Network carNetwork;
	private final LeastCostPathCalculator router;
	private final double timeBinSize;
	private final Map<Id<Link>, Link> carLinks = new HashMap<>();
	private final Map<Key, Double> distances = new HashMap<>();

	private record Key(Id<Link> from, Id<Link> to, int bin) {
	}

	/**
	 * @param carNetwork  from {@link #carNetwork(Network)}, not empty
	 * @param timeBinSize the travel time calculator's bin size, so paths within one bin see the same travel times
	 */
	CarDirectDistance(Network network, Network carNetwork, TravelTime travelTime, LeastCostPathCalculatorFactory routerFactory,
					  double timeBinSize) {
		if (carNetwork.getLinks().isEmpty()) {
			throw new IllegalArgumentException("The network has no car links to route the direct distance on");
		}
		this.network = network;
		this.carNetwork = carNetwork;
		this.router = routerFactory.createPathCalculator(carNetwork, new OnlyTimeDependentTravelDisutility(travelTime), travelTime);
		this.timeBinSize = timeBinSize;
	}

	/**
	 * The largest strongly connected part of the car network, so that every pair of its links has a path. Build it once per
	 * run and reuse it: router factories cache their graph and landmarks per network instance.
	 */
	public static Network carNetwork(Network network) {
		Network carNetwork = NetworkUtils.createNetwork();
		new TransportModeNetworkFilter(network).filter(carNetwork, Set.of(TransportMode.car));
		new NetworkCleaner().run(carNetwork);
		return carNetwork;
	}

	/** What is missing to route the direct distance ("travel time" or "network"), or null if nothing. */
	@Nullable
	static String missingInput(Network carNetwork, @Nullable TravelTime carTravelTime) {
		if (carTravelTime == null) {
			return "travel time";
		}
		return carNetwork.getLinks().isEmpty() ? "network" : null;
	}

	/** Logs a warning that the direct distance is NaN; callers that run every iteration call it once per run. */
	static void warnMissingInput(String missingInput) {
		log.warn("No car {} to route the direct distance of PT trips on; directDistance_m_mean and l_det are NaN", missingInput);
	}

	/**
	 * Direct distance of completed trips, or NaN for every trip if there is no car travel time or no car network to route on
	 * ({@link #missingInput}; the caller logs it).
	 */
	static ToDoubleFunction<PtTripRecord> forTrips(Network network, Network carNetwork, @Nullable TravelTime carTravelTime,
												   LeastCostPathCalculatorFactory routerFactory, double timeBinSize) {
		if (missingInput(carNetwork, carTravelTime) != null) {
			return trip -> Double.NaN;
		}
		CarDirectDistance directDistance = new CarDirectDistance(network, carNetwork, carTravelTime, routerFactory, timeBinSize);
		return trip -> directDistance.distance(trip.fromLinkId(), trip.toLinkId(), trip.departureTime());
	}

	double distance(Id<Link> fromLinkId, Id<Link> toLinkId, double departureTime) {
		Link from = carLink(fromLinkId);
		Link to = carLink(toLinkId);
		int bin = (int) (departureTime / timeBinSize);
		return distances.computeIfAbsent(new Key(from.getId(), to.getId(), bin), key -> route(from, to, bin * timeBinSize));
	}

	private double route(Link from, Link to, double time) {
		if (from == to) {
			return 0;
		}
		LeastCostPathCalculator.Path path = router.calcLeastCostPath(from, to, time, null, null);
		if (path == null) {
			throw new IllegalStateException("No car path from link " + from.getId() + " to link " + to.getId());
		}
		return path.links.stream().mapToDouble(Link::getLength).sum() + to.getLength();
	}

	private Link carLink(Id<Link> linkId) {
		return carLinks.computeIfAbsent(linkId, id -> {
			Link car = carNetwork.getLinks().get(id);
			if (car != null) {
				return car;
			}
			Link link = network.getLinks().get(id);
			if (link == null) {
				throw new IllegalStateException("Link " + id + " is not in the network");
			}
			return NetworkUtils.getNearestLink(carNetwork, link.getToNode().getCoord());
		});
	}
}
