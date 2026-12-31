/* *********************************************************************** *
 * project: org.matsim.*												   *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2025 by the members listed in the COPYING,        *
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

import org.matsim.api.core.v01.population.Person;
import org.matsim.core.utils.collections.Tuple;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Collects the accessibilities per (person, time of day) and mode for the CSV output of person-based runs.
 *
 * @author Jakob Rehmann
 */
class AccessibilityAggregatorPersonBased implements PersonDataExchangeInterface {
	// ((Person, timeOfDay),(mode -> accessibility))
	// Thread safe: with useParallelization=true, several threads report results concurrently.
	private final Map<Tuple<Person, Double>, Map<String,Double>> accessibilitiesMap = new ConcurrentHashMap<>();

	@Override
	public void setPersonAccessibilities(Person person, Double timeOfDay, String mode, double accessibility) {
		Objects.requireNonNull(person, "person must not be null; person-based accessibility requires measuring points from the population");
		accessibilitiesMap.computeIfAbsent(new Tuple<>(person, timeOfDay), k -> new ConcurrentHashMap<>()).put(mode, accessibility);
	}

	@Override
	public void finish() {
	}

	public Map<Tuple<Person, Double>, Map<String,Double>> getAccessibilitiesMap() {
		return accessibilitiesMap;
	}
}
