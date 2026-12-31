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
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.SingleModeNetworksCache;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Distance of the fastest car path between two links, the PT counterpart of DRT's unshared ride distance (DRT routes it by
 * travel time only, too). Paths are routed at the start of the departure's travel time bin, once per distinct
 * (from link, to link, bin).
 * <p>
 * distance = Σ length of the path links + length of the destination link; 0 if origin and destination are the same link.
 * Routing runs on the car network of the car router ({@link SingleModeNetworksCache}), which the router's consistency check
 * keeps strongly connected unless it is disabled; pairs without a car path get no distance. Links not on it are replaced by
 * the car link nearest to their end node.
 */
public final class CarDirectDistance {

	private static final Logger log = LogManager.getLogger(CarDirectDistance.class);

	private final Network network;
	private final Network carNetwork;
	private final LeastCostPathCalculatorFactory routerFactory;
	private final double timeBinSize;
	private final int threads;
	/** Only used on the calling thread: the nearest-link search builds the network's quad tree lazily. */
	private final Map<Id<Link>, Link> carLinks = new HashMap<>();

	private record Key(Link from, Link to, int bin) {
	}

	/**
	 * @param carNetwork  the car router's network, e.g. {@code singleModeNetworksCache.getOrCreateSingleModeNetwork(car)}
	 * @param routerFactory must not be shared with routers of other travel disutilities: {@code SpeedyALTFactory} caches the
	 *                    landmarks of the first one per network, which makes the routing slow or wrong for the others
	 * @param timeBinSize the travel time calculator's bin size, so paths within one bin see the same travel times
	 * @param threads     worker threads to route on, e.g. {@code global.numberOfThreads}; at least 1 is used
	 */
	public CarDirectDistance(Network network, Network carNetwork, LeastCostPathCalculatorFactory routerFactory, double timeBinSize,
							 int threads) {
		this.network = network;
		this.carNetwork = carNetwork;
		this.routerFactory = routerFactory;
		this.timeBinSize = timeBinSize;
		this.threads = Math.max(1, threads);
	}

	/** What is missing to route the direct distance ("travel time" or "network"), or null if nothing. */
	@Nullable
	String missingInput(@Nullable TravelTime carTravelTime) {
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
	 * Routes the direct distance of the completed trips and returns it per trip; only those trips can be looked up. Empty
	 * for every trip if there is no car travel time or no car network to route on ({@link #missingInput}; the caller logs
	 * it), and for a trip whose links no car path connects (counted and logged once).
	 */
	Function<PtTripRecord, OptionalDouble> forTrips(Collection<PtTripRecord> trips, @Nullable TravelTime carTravelTime) {
		if (missingInput(carTravelTime) != null) {
			return trip -> OptionalDouble.empty();
		}
		Set<Key> keys = new LinkedHashSet<>();
		for (PtTripRecord trip : trips) {
			if (trip.completed()) {
				keys.add(key(trip));
			}
		}
		Map<Key, OptionalDouble> distances = route(keys, carTravelTime);
		return trip -> {
			OptionalDouble distance = distances.get(key(trip));
			if (distance == null) {
				throw new IllegalStateException("No direct distance routed for the trip of " + trip.personId() + " at "
					+ trip.departureTime());
			}
			return distance;
		};
	}

	private Key key(PtTripRecord trip) {
		return new Key(carLink(trip.fromLinkId()), carLink(trip.toLinkId()), (int) (trip.departureTime() / timeBinSize));
	}

	/** Routes all keys on {@link #threads} workers; routers are not thread-safe, so each worker thread creates its own. */
	private Map<Key, OptionalDouble> route(Set<Key> keys, TravelTime travelTime) {
		ThreadLocal<LeastCostPathCalculator> routers = ThreadLocal.withInitial(
			() -> routerFactory.createPathCalculator(carNetwork, new OnlyTimeDependentTravelDisutility(travelTime), travelTime));
		AtomicInteger unroutable = new AtomicInteger();
		Map<Key, OptionalDouble> distances;
		try (ForkJoinPool pool = new ForkJoinPool(threads)) {
			distances = pool.submit(() -> keys.parallelStream()
				.collect(Collectors.toMap(key -> key, key -> distance(routers.get(), key, unroutable)))).join();
		}
		if (unroutable.get() > 0) {
			log.warn("{} of {} distinct PT trip link pairs have no car path (is routing.networkRouteConsistencyCheck disabled for " +
				"a car network that is not strongly connected?); they are left out of directDistance_m_mean and l_det",
				unroutable.get(), keys.size());
		}
		return distances;
	}

	/** Empty if no car path connects the links; counted in {@code unroutable}. */
	private OptionalDouble distance(LeastCostPathCalculator router, Key key, AtomicInteger unroutable) {
		if (key.from() == key.to()) {
			return OptionalDouble.of(0);
		}
		LeastCostPathCalculator.Path path = router.calcLeastCostPath(key.from(), key.to(), key.bin() * timeBinSize, null, null);
		if (path == null) {
			unroutable.incrementAndGet();
			return OptionalDouble.empty();
		}
		return OptionalDouble.of(RouteUtils.calcDistance(path) + key.to().getLength());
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
