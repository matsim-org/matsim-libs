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
package ch.sbb.matsim.routing.pt.raptor;

import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptorCore.PathElement;
import ch.sbb.matsim.routing.pt.raptor.SwissRailRaptorCore.TravelInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdMap;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * The least cost trees of several departure times, see
 * {@link SwissRailRaptorCore#calcLeastCostTreeRange}. Per stop, it stores only the distinct arrivals, each with the
 * range of departure time indices for which it is the least cost arrival at the stop.
 */
public final class RaptorRangeTree {

	private final SwissRailRaptorData data;
	private final double[] departureTimes;
	private final RaptorParameters parameters;
	/** per stop index: the arrivals, in the order they were found (from the latest departure time to the earliest) */
	private final List<PathElement>[] pathsPerStop;
	/** per stop index: for every arrival in {@link #pathsPerStop}, the largest departure time index it is valid for */
	private final int[][] lastIndexPerStop;
	private int[][] tmpIndices;
	private int[] counts;

	@SuppressWarnings("unchecked")
	RaptorRangeTree(SwissRailRaptorData data, double[] departureTimes, RaptorParameters parameters) {
		this.data = data;
		this.departureTimes = departureTimes.clone();
		this.parameters = parameters;
		this.pathsPerStop = new List[data.countStops];
		this.lastIndexPerStop = new int[data.countStops][];
		this.tmpIndices = new int[data.countStops][];
		this.counts = new int[data.countStops];
	}

	void record(int stopIndex, int departureIndex, PathElement path) {
		List<PathElement> paths = this.pathsPerStop[stopIndex];
		if (paths == null) {
			paths = new ArrayList<>(2);
			this.pathsPerStop[stopIndex] = paths;
			this.tmpIndices[stopIndex] = new int[2];
		}
		int n = this.counts[stopIndex];
		if (n == this.tmpIndices[stopIndex].length) {
			this.tmpIndices[stopIndex] = Arrays.copyOf(this.tmpIndices[stopIndex], n * 2);
		}
		paths.add(path);
		this.tmpIndices[stopIndex][n] = departureIndex;
		this.counts[stopIndex] = n + 1;
	}

	void finish() {
		for (int i = 0; i < this.data.countStops; i++) {
			if (this.tmpIndices[i] != null) {
				this.lastIndexPerStop[i] = Arrays.copyOf(this.tmpIndices[i], this.counts[i]);
			}
		}
		this.tmpIndices = null;
		this.counts = null;
	}

	public double[] getDepartureTimes() {
		return this.departureTimes.clone();
	}

	/**
	 * The index into the arrivals of the stop that is valid for the departure time index, or -1 if the stop is not
	 * reached. The arrivals are stored with descending largest valid index; arrival {@code i} is valid for
	 * {@code (last[i + 1], last[i]]}.
	 */
	private int arrivalIndex(int stopIndex, int departureIndex) {
		int[] last = this.lastIndexPerStop[stopIndex];
		if (last == null || departureIndex > last[0]) {
			return -1;
		}
		// find the last i with last[i] >= departureIndex (last is descending)
		int lo = 0;
		int hi = last.length - 1;
		while (lo < hi) {
			int mid = (lo + hi + 1) >>> 1;
			if (last[mid] >= departureIndex) {
				lo = mid;
			} else {
				hi = mid - 1;
			}
		}
		return lo;
	}

	/**
	 * Identifies the arrival at the stop for the departure time with the given index: two departure time indices give
	 * the same value if and only if the least cost arrival at the stop is the same connection. Returns -1 if the stop
	 * is not reached.
	 */
	public int getArrivalIndex(TransitStopFacility stop, int departureIndex) {
		Integer index = this.data.stopFacilityIndices.get(stop);
		return index == null ? -1 : arrivalIndex(index, departureIndex);
	}

	/** The travel info at the stop for the departure time with the given index, or null if the stop is not reached. */
	public TravelInfo getTravelInfo(TransitStopFacility stop, int departureIndex) {
		Integer index = this.data.stopFacilityIndices.get(stop);
		return index == null ? null : getTravelInfo(index, departureIndex);
	}

	private TravelInfo getTravelInfo(int stopIndex, int departureIndex) {
		if (stopIndex < 0) {
			return null;
		}
		int i = arrivalIndex(stopIndex, departureIndex);
		return i < 0 ? null : SwissRailRaptorCore.getTravelInfo(this.pathsPerStop[stopIndex].get(i), this.parameters, this.departureTimes[departureIndex]);
	}

	/** The tree for the departure time with the given index, as {@link SwissRailRaptorCore#calcLeastCostTree} gives it. */
	public Map<Id<TransitStopFacility>, TravelInfo> getTree(int departureIndex) {
		Map<Id<TransitStopFacility>, TravelInfo> result = new IdMap<>(TransitStopFacility.class, this.data.countStops);
		for (int index = 0; index < this.data.countStops; index++) {
			TravelInfo ti = getTravelInfo(index, departureIndex);
			if (ti != null) {
				result.put(this.data.stopFacilities[index].getId(), ti);
			}
		}
		return result;
	}
}
