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

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/** The values of one stats row: one for every column of {@code C}. */
public final class StatsRow<C extends Enum<C> & StatsColumn> {

	private final EnumMap<C, Double> values;

	private StatsRow(EnumMap<C, Double> values) {
		this.values = values;
	}

	/** Fails unless {@code values} has every column of {@code type}. */
	public static <C extends Enum<C> & StatsColumn> StatsRow<C> of(Class<C> type, Map<C, Double> values) {
		EnumMap<C, Double> copy = new EnumMap<>(type);
		copy.putAll(values);
		if (copy.size() != type.getEnumConstants().length) {
			throw new IllegalArgumentException("Missing " + type.getSimpleName() + " columns: only " + copy.keySet());
		}
		return new StatsRow<>(copy);
	}

	public double get(C column) {
		return values.get(column);
	}

	@Override
	public boolean equals(Object o) {
		// Double.equals: NaN equals NaN, so rows with empty means compare equal
		return o instanceof StatsRow<?> other && values.equals(other.values);
	}

	@Override
	public int hashCode() {
		return Objects.hashCode(values);
	}

	@Override
	public String toString() {
		return values.toString();
	}
}
