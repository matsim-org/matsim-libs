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
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SequencedSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToDoubleFunction;

/**
 * Distance of the fastest car path between two links, the PT counterpart of DRT's unshared ride distance. Paths are routed
 * at the start of the departure's travel time bin, once per distinct (from link, to link, bin).
 * <p>
 * distance = Σ length of the path links + length of the destination link; 0 if origin and destination are the same link.
 * Routing uses the largest strongly connected part of the car network; links outside it are replaced by the link of that
 * part nearest to their end node.
 * <p>
 * Build one instance per run: it copies the car network once, and router factories cache their graph and landmarks per
 * network instance. Routing runs on {@code threads} worker threads, each with its own router.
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
	 * @param timeBinSize the travel time calculator's bin size, so paths within one bin see the same travel times
	 * @param threads     worker threads to route on, e.g. {@code global.numberOfThreads}; at least 1 is used
	 */
	public CarDirectDistance(Network network, LeastCostPathCalculatorFactory routerFactory, double timeBinSize, int threads) {
		this.network = network;
		this.carNetwork = carNetwork(network);
		this.routerFactory = routerFactory;
		this.timeBinSize = timeBinSize;
		this.threads = Math.max(1, threads);
	}

	/** The largest strongly connected part of the car network, so that every pair of its links has a path. */
	private static Network carNetwork(Network network) {
		Network carNetwork = NetworkUtils.createNetwork();
		new TransportModeNetworkFilter(network).filter(carNetwork, Set.of(TransportMode.car));
		new NetworkCleaner().run(carNetwork);
		return carNetwork;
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
	 * Routes the direct distance of the completed trips and returns it per trip; only those trips can be looked up. NaN for
	 * every trip if there is no car travel time or no car network to route on ({@link #missingInput}; the caller logs it).
	 */
	ToDoubleFunction<PtTripRecord> forTrips(Collection<PtTripRecord> trips, @Nullable TravelTime carTravelTime) {
		if (missingInput(carTravelTime) != null) {
			return trip -> Double.NaN;
		}
		SequencedSet<Key> keys = new LinkedHashSet<>();
		for (PtTripRecord trip : trips) {
			if (trip.completed()) {
				keys.add(key(trip));
			}
		}
		Map<Key, Double> distances = route(new ArrayList<>(keys), carTravelTime);
		return trip -> {
			Double distance = distances.get(key(trip));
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

	/**
	 * Routes all keys on {@link #threads} workers. Routers are not thread-safe, so each worker gets its own, created here on
	 * the calling thread. Workers take the next unrouted key from a shared counter and write its distance to that key's own
	 * array slot; the result does not depend on which worker routed a key.
	 */
	private Map<Key, Double> route(List<Key> keys, TravelTime travelTime) {
		double[] distances = new double[keys.size()];
		AtomicInteger next = new AtomicInteger();
		int workers = Math.min(threads, Math.max(keys.size(), 1));
		List<LeastCostPathCalculator> routers = new ArrayList<>(workers);
		for (int i = 0; i < workers; i++) {
			routers.add(routerFactory.createPathCalculator(carNetwork, new OnlyTimeDependentTravelDisutility(travelTime), travelTime));
		}
		try (ExecutorService executor = Executors.newFixedThreadPool(workers,
			Thread.ofPlatform().name("pt-stats-direct-distance-", 0).daemon().factory())) {
			List<Future<?>> futures = new ArrayList<>(workers);
			for (LeastCostPathCalculator router : routers) {
				futures.add(executor.submit(() -> {
					for (int i = next.getAndIncrement(); i < keys.size(); i = next.getAndIncrement()) {
						distances[i] = distance(router, keys.get(i));
					}
				}));
			}
			for (Future<?> future : futures) {
				awaitWorker(future);
			}
		}
		Map<Key, Double> byKey = new HashMap<>(keys.size() * 2);
		for (int i = 0; i < keys.size(); i++) {
			byKey.put(keys.get(i), distances[i]);
		}
		return byKey;
	}

	private static void awaitWorker(Future<?> future) {
		try {
			future.get();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while routing the direct distances", e);
		} catch (ExecutionException e) {
			if (e.getCause() instanceof RuntimeException cause) {
				throw cause;
			}
			throw new IllegalStateException("Routing the direct distances failed", e.getCause());
		}
	}

	private double distance(LeastCostPathCalculator router, Key key) {
		if (key.from() == key.to()) {
			return 0;
		}
		LeastCostPathCalculator.Path path = router.calcLeastCostPath(key.from(), key.to(), key.bin() * timeBinSize, null, null);
		if (path == null) {
			throw new IllegalStateException("No car path from link " + key.from().getId() + " to link " + key.to().getId());
		}
		return RouteUtils.calcDistance(path) + key.to().getLength();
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
