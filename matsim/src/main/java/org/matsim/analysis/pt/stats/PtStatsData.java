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

import java.util.List;

/**
 * Everything {@link PtStatsCollector} gathered from the events of one iteration.
 *
 * @param fareSum         sum of the money transferred to transit, refunds included (positive for the operator)
 * @param arrivalDelays   delays of all vehicle arrivals at stops against the schedule
 * @param departureDelays delays of all vehicle departures from stops against the schedule
 */
public record PtStatsData(List<PtTripRecord> trips, List<PtVehicleRecord> vehicles, double fareSum, Delays arrivalDelays,
						  Delays departureDelays) {

	/**
	 * Delays [s] of stop events, undefined (non-finite) ones left out.
	 *
	 * @param sum          Σ delay (signed)
	 * @param count        number of delays
	 * @param positiveSum  Σ max(0, delay)
	 * @param countAbove60  delays strictly above {@link #LATE_THRESHOLD_S}
	 * @param countAbove180 delays strictly above {@link #VERY_LATE_THRESHOLD_S}
	 */
	public record Delays(double sum, long count, double positiveSum, long countAbove60, long countAbove180) {
		/*
		 * Fixed by convention, not taken from a standard: 60 s is late beyond noise, 180 s noticeably late. Operators define
		 * punctuality windows differently; the thresholds are part of the column names, so changing them renames columns.
		 */
		public static final double LATE_THRESHOLD_S = 60;
		public static final double VERY_LATE_THRESHOLD_S = 180;

		public static final Delays NONE = new Delays(0, 0, 0, 0, 0);

		/** mean of the signed delays */
		public double mean() {
			return sum / count;
		}

		/** mean of max(0, delay) */
		public double positiveMean() {
			return positiveSum / count;
		}

		/** countAbove60 / count */
		public double shareAbove60() {
			return (double) countAbove60 / count;
		}

		/** countAbove180 / count */
		public double shareAbove180() {
			return (double) countAbove180 / count;
		}

		/** Mutable accumulator for {@link Delays}. */
		public static final class Tally {
			private double sum;
			private long count;
			private double positiveSum;
			private long countAbove60;
			private long countAbove180;

			public void add(double delay) {
				if (!Double.isFinite(delay)) {
					return;
				}
				sum += delay;
				count++;
				positiveSum += Math.max(0, delay);
				if (delay > LATE_THRESHOLD_S) {
					countAbove60++;
				}
				if (delay > VERY_LATE_THRESHOLD_S) {
					countAbove180++;
				}
			}

			public void clear() {
				sum = 0;
				count = 0;
				positiveSum = 0;
				countAbove60 = 0;
				countAbove180 = 0;
			}

			public Delays toDelays() {
				return new Delays(sum, count, positiveSum, countAbove60, countAbove180);
			}
		}
	}
}
