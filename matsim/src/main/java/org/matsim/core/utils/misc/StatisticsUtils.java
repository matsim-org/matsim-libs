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

package org.matsim.core.utils.misc;

import org.apache.commons.math3.stat.descriptive.DescriptiveStatistics;

import java.util.Arrays;

public final class StatisticsUtils {

	private StatisticsUtils() {
	}

	/**
	 * Share of values strictly below {@code threshold}, in percent (0..100). NaN without values, consistent with
	 * {@link DescriptiveStatistics}.
	 */
	public static double percentageBelow(DescriptiveStatistics stats, double threshold) {
		double[] values = stats.getValues();
		if (values.length == 0) {
			return Double.NaN;
		}
		double count = Arrays.stream(values).filter(v -> v < threshold).count();
		return count * 100 / values.length;
	}
}
