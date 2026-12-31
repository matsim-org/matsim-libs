/*
 * *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2023 by the members listed in the COPYING,        *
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
 * *********************************************************************** *
 */

package org.matsim.contrib.common.timeprofile;

import org.matsim.core.config.groups.TravelTimeCalculatorConfigGroup;

/**
 * @deprecated moved to the core, use {@link org.matsim.core.trafficmonitoring.TimeDiscretizer}.
 */
@Deprecated
public class TimeDiscretizer extends org.matsim.core.trafficmonitoring.TimeDiscretizer {
	public TimeDiscretizer(TravelTimeCalculatorConfigGroup ttcConfig) {
		super(ttcConfig);
	}

	public TimeDiscretizer(int maxTime, double timeInterval) {
		super(maxTime, timeInterval);
	}
}
