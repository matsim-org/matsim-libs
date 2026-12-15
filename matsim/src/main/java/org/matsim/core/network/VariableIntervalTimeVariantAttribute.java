/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2015 by the members listed in the COPYING,        *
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

package org.matsim.core.network;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;

import org.matsim.core.network.NetworkChangeEvent.ChangeValue;

import com.google.common.base.Preconditions;

final class VariableIntervalTimeVariantAttribute
implements TimeVariantAttribute
{
	/**
	 * A dense array is built only if it has at most this many slots per change time (plus {@link #GRID_EXTRA_SLOTS}),
	 * which bounds its memory to a small multiple of {@code times} and {@code values}.
	 */
	private static final int GRID_SLOTS_PER_CHANGE = 4;
	private static final int GRID_EXTRA_SLOTS = 16;

	/**
	 * Times and values, published together. getValue() binary-searches times and indexes values with the result, so
	 * the two arrays must never be read from different recalculations. Reads are lock-free; writers (recalc,
	 * incChangeEvents, clearEvents) are synchronized by the owning link.
	 *
	 * <p>If all change times are non-negative multiples of a common interval, {@code grid} additionally holds the value
	 * for each interval [k * gridInterval, (k + 1) * gridInterval) up to the last change time, so that getValue() can
	 * index it directly instead of searching. Change events generated from binned travel times (one event per link and
	 * time bin) always qualify. Otherwise {@code grid} is null.
	 */
	private record Values(double[] times, double[] values, double gridInterval, double[] grid) {
	}

	private volatile int aEvents = 1;
	private volatile Values current;


	@Override
	public boolean isRecalcRequired()
	{
		Values values = this.current;
		return (values == null) || (values.times().length != this.aEvents);
		// The first condition just says if there is no material, we don't need to do anything.
		// yyyy The second condition is a bit weird.  It essentially checks if the cached data structure (aTimes) has
		// as many entries as it should have (given by aEvents).  This does need, however, an honest calling of
		// incChangeEvents().  Why not just compare aTimes.length to changeEvents.length?
		// Counterargument might be that we may not have changeEvents.length available when we call isRecalcRequired().
		// I do think, however, that this does not happen and also cannot happen, because we need the info anyway for recalculation.
		// If going into this direction, then incChangeEvents(), isRecalcRequired(), recalc(...) might not be necessary
		// as exposed interface methods any more; in contrast, getValue would need more arguments.
		// kai, jul'17
	}


	@Override
	public void recalc(NavigableMap<Double, List<NetworkChangeEvent>> changeEvents,
			ChangeValueGetter valueGetter, double baseValue)
	{
		// Built locally and only published once validated. getValue() binary-searches aTimes and indexes aValues with
		// the result, so a partially filled pair of arrays would be read as if it were complete.
		double[] times = new double[this.aEvents];
		double[] values = new double[this.aEvents];
		times[0] = Double.NEGATIVE_INFINITY;
		values[0] = baseValue;

		int numEvent = 0;
		if (changeEvents != null) {
			// go through all change events in chronological sequence:
			for (Map.Entry<Double, List<NetworkChangeEvent>> entry : changeEvents.entrySet()) {
				// Several events may share a start time. They all apply, in registration order, but they collapse into
				// a single (time, value) pair: aTimes must stay strictly increasing for the binary search in getValue.
				double currentValue = values[numEvent];
				boolean changedHere = false;
				for (NetworkChangeEvent event : entry.getValue()) {
					ChangeValue value = valueGetter.getChangeValue(event);
					if (value == null) {
						continue;
					}
					currentValue = apply(currentValue, value);
					changedHere = true;
				}
				if (changedHere) {
					values[++numEvent] = currentValue;
					times[numEvent] = entry.getKey();
				}
			}
		}

		if (numEvent != this.aEvents - 1) {
			throw new RuntimeException("Expected number of change events (" + (this.aEvents - 1)
					+ ") differs from the number of events found (" + numEvent + ")!");
		}

		this.current = createValues(times, values);
	}

	private static Values createValues(double[] times, double[] values) {
		long interval = 0;
		for (int i = 1; i < times.length; i++) {
			double time = times[i];
			if (time < 0 || time != Math.rint(time) || time > Integer.MAX_VALUE) {
				return new Values(times, values, Double.NaN, null);
			}
			interval = gcd(interval, (long)time);
		}
		if (interval == 0) { // no change, or a single change at time 0
			return new Values(times, values, Double.NaN, null);
		}

		long slots = (long)times[times.length - 1] / interval + 1;
		if (slots > (long)GRID_SLOTS_PER_CHANGE * (times.length - 1) + GRID_EXTRA_SLOTS) {
			return new Values(times, values, Double.NaN, null);
		}

		double[] grid = new double[(int)slots];
		int change = 0;
		for (int slot = 0; slot < grid.length; slot++) {
			double slotStart = slot * (double)interval;
			while (change + 1 < times.length && times[change + 1] <= slotStart) {
				change++;
			}
			grid[slot] = values[change];
		}
		return new Values(times, values, interval, grid);
	}

	private static long gcd(long a, long b) {
		while (b != 0) {
			long t = a % b;
			a = b;
			b = t;
		}
		return a;
	}

	private static double apply(final double currentValue, final ChangeValue value)
	{
		return switch (value.getType()) {
			// here, we just need to replace the value:
			case ABSOLUTE_IN_SI_UNITS -> value.getValue();
			// there, the change event multiplies what we have so far:
			case FACTOR -> currentValue * value.getValue();
			case OFFSET_IN_SI_UNITS -> currentValue + value.getValue();
		};
	}


	@Override
	public double getValue(final double time)
	{
		Preconditions.checkArgument(!Double.isNaN(time), "NaN time is not supported");
		Values current = this.current;
		double[] grid = current.grid();
		if (grid != null) {
			if (time < 0) {
				return current.values()[0];
			}
			double slot = time / current.gridInterval();
			return slot < grid.length ? grid[(int)slot] : grid[grid.length - 1];
		}
		// after we have put everything into an array by recalc, we just need a binary search:
		int key = Arrays.binarySearch(current.times(), time);
		key = key >= 0 ? key : -key - 2;
		return current.values()[key];
	}


	@Override
	public void incChangeEvents()
	{
		aEvents++;
	}


	@Override
	public void clearEvents()
	{
		current = null;
		aEvents = 1;
	}
}
