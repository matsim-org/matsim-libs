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

package org.matsim.contrib.drt.extension.flexibleTransit;

import org.matsim.api.core.v01.Id;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.Set;

/** A segment given as a set of on-demand stops, in any order and as often as the insertion chooses. */
record StopSetSegment(int fromIndex, boolean isOpenEnd, Set<Id<TransitStopFacility>> stops) implements Segment {

	StopSetSegment {
		stops = Set.copyOf(stops);
	}

	@Override
	public boolean allows(Id<TransitStopFacility> stopId) {
		return stops.contains(stopId);
	}

	@Override
	public boolean hasOnDemandStops() {
		return !stops.isEmpty();
	}
}
