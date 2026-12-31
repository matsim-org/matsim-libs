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
 * The least cost trees of several departure times, see {@link SwissRailRaptorCore#calcLeastCostTreeRange}. Per stop,
 * it stores only the distinct arrivals (connections), each with the departure time indices for which it is the least
 * cost arrival at the stop.
 */
public final class RaptorRangeTree {

	private final SwissRailRaptorData data;
	private final double[] departureTimes;
	private final RaptorParameters parameters;
	/** per stop index: the arrivals, in the order they were found (from the latest departure time to the earliest) */
	private final PathElement[][] pathsPerStop;
	/** per stop index: for every arrival in {@link #pathsPerStop}, the largest departure time index it is valid for */
	private final int[][] lastIndexPerStop;

	private RaptorRangeTree(SwissRailRaptorData data, double[] departureTimes, RaptorParameters parameters, PathElement[][] pathsPerStop, int[][] lastIndexPerStop) {
		this.data = data;
		this.departureTimes = departureTimes;
		this.parameters = parameters;
		this.pathsPerStop = pathsPerStop;
		this.lastIndexPerStop = lastIndexPerStop;
	}

	public double[] getDepartureTimes() {
		return this.departureTimes.clone();
	}

	/**
	 * Identifies the connection to the stop for the departure time with the given index: two departure time indices
	 * give the same value if and only if the least cost arrival at the stop is the same connection (the same rides from
	 * the same start stop, see {@link SwissRailRaptorCore#isSameConnection}). Arrivals by walking from the start stops
	 * start at another time for every departure time and are therefore a new connection for each. Returns -1 if the
	 * stop is not reached.
	 */
	public int getConnectionId(TransitStopFacility stop, int departureIndex) {
		Integer index = this.data.stopFacilityIndices.get(stop);
		return index == null ? -1 : arrivalIndex(index, departureIndex);
	}

	/** The travel info at the stop for the departure time with the given index, or null if the stop is not reached. */
	public TravelInfo getTravelInfo(TransitStopFacility stop, int departureIndex) {
		Integer index = this.data.stopFacilityIndices.get(stop);
		return index == null ? null : getTravelInfo(index, departureIndex);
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

	private TravelInfo getTravelInfo(int stopIndex, int departureIndex) {
		int i = arrivalIndex(stopIndex, departureIndex);
		return i < 0 ? null : SwissRailRaptorCore.getTravelInfo(this.pathsPerStop[stopIndex][i], this.parameters, this.departureTimes[departureIndex]);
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

	/** Collects the arrivals while the range tree is calculated, from the latest departure time to the earliest. */
	static final class Builder {

		private final SwissRailRaptorData data;
		private final double[] departureTimes;
		private final RaptorParameters parameters;
		private final List<PathElement>[] paths;
		private final int[][] indices;
		private final int[] counts;

		@SuppressWarnings("unchecked")
		Builder(SwissRailRaptorData data, double[] departureTimes, RaptorParameters parameters) {
			this.data = data;
			this.departureTimes = departureTimes.clone();
			this.parameters = parameters;
			this.paths = new List[data.countStops];
			this.indices = new int[data.countStops][];
			this.counts = new int[data.countStops];
		}

		/** Records that {@code path} is the arrival at the stop from {@code departureIndex} down to the next recorded index. */
		void record(int stopIndex, int departureIndex, PathElement path) {
			if (this.paths[stopIndex] == null) {
				this.paths[stopIndex] = new ArrayList<>(2);
				this.indices[stopIndex] = new int[2];
			}
			int n = this.counts[stopIndex];
			if (n == this.indices[stopIndex].length) {
				this.indices[stopIndex] = Arrays.copyOf(this.indices[stopIndex], n * 2);
			}
			this.paths[stopIndex].add(path);
			this.indices[stopIndex][n] = departureIndex;
			this.counts[stopIndex] = n + 1;
		}

		RaptorRangeTree build() {
			PathElement[][] pathsPerStop = new PathElement[this.data.countStops][];
			int[][] lastIndexPerStop = new int[this.data.countStops][];
			for (int i = 0; i < this.data.countStops; i++) {
				if (this.paths[i] != null) {
					pathsPerStop[i] = this.paths[i].toArray(new PathElement[0]);
					lastIndexPerStop[i] = Arrays.copyOf(this.indices[i], this.counts[i]);
				}
			}
			return new RaptorRangeTree(this.data, this.departureTimes, this.parameters, pathsPerStop, lastIndexPerStop);
		}
	}
}
