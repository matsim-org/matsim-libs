/* *********************************************************************** *
 * project: org.matsim.*												   *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2008 by the members listed in the COPYING,        *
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
package org.matsim.contrib.accessibility;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.core.utils.collections.Tuple;
import org.matsim.facilities.ActivityFacility;

/**
 * @author dziemke
 */
class AccessibilityAggregator implements FacilityDataExchangeInterface {
	private final Logger LOG = LogManager.getLogger(AccessibilityAggregator.class);

	// ((measurePoint, timeOfDay),(mode -> accessibility))
	// Thread safe: with useParallelization=true, several threads report results concurrently.
	private final Map<Tuple<ActivityFacility, Double>, Map<String,Double>> accessibilitiesMap = new ConcurrentHashMap<>();

	@Override
	public void setFacilityAccessibilities(ActivityFacility measurePoint, Double timeOfDay, String mode, double accessibility) {
		accessibilitiesMap.computeIfAbsent(new Tuple<>(measurePoint, timeOfDay), k -> new ConcurrentHashMap<>()).put(mode, accessibility);
	}

	@Override
	public void finish() {
	}

	public Map<Tuple<ActivityFacility, Double>, Map<String,Double>> getAccessibilitiesMap() {
		Map<Tuple<ActivityFacility, Double>, Map<String, Double>> accessibilitiesMap2 = sortMeasurePointsByYAndXCoord();
		return accessibilitiesMap2;
	}

	/**
	 * Returns the entries sorted by y coordinate, then x coordinate (as before), and, for measure points
	 * with the same coordinate, by facility id and time of day. The result therefore does not depend on the
	 * (possibly parallel) order in which the results were reported.
	 */
	private Map<Tuple<ActivityFacility, Double>, Map<String, Double>> sortMeasurePointsByYAndXCoord() {
		LOG.info("Start sorting measure points.");
		List<Tuple<ActivityFacility, Double>> keys = new ArrayList<>(accessibilitiesMap.keySet());
		keys.sort(Comparator
			.comparingDouble((Tuple<ActivityFacility, Double> t) -> t.getFirst().getCoord().getY())
			.thenComparingDouble(t -> t.getFirst().getCoord().getX())
			.thenComparing(t -> t.getFirst().getId())
			.thenComparing(Tuple::getSecond, Comparator.nullsFirst(Comparator.naturalOrder())));

		Map<Tuple<ActivityFacility, Double>, Map<String,Double>> accessibilitiesMap2 = new LinkedHashMap<>();
		for (Tuple<ActivityFacility, Double> key : keys) {
			accessibilitiesMap2.put(key, accessibilitiesMap.get(key));
		}
		LOG.info("Finish sorting measure points.");
		return accessibilitiesMap2;
	}
}
