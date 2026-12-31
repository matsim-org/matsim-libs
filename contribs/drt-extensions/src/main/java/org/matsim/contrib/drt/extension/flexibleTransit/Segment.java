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

/**
 * The part of a flexible line after mandatory stop {@link #fromIndex()} of its route, up to the next mandatory stop. After the
 * last mandatory stop the segment is open: it ends at the first mandatory stop of the chained departure. A segment decides which
 * on-demand stops passengers may use in it; how it is described (a list of stops today, later possibly a stop group or an area)
 * is up to the implementation.
 */
public interface Segment {

	/** Index of the mandatory stop that opens the segment, in {@link FlexRouteSpec#mandatoryStops()}. */
	int fromIndex();

	/** True after the last mandatory stop: the segment ends at the first mandatory stop of the chained departure. */
	boolean isOpenEnd();

	/** Whether passengers may board or alight at this stop in this segment. */
	boolean allows(Id<TransitStopFacility> stopId);

	/** Whether the segment allows any on-demand stop at all; if not, the vehicle drives it like a fixed line. */
	boolean hasOnDemandStops();
}
