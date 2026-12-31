/*
 * *********************************************************************** *
 * project: org.matsim.*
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
 * *********************************************************************** *
 */

package org.matsim.core.trafficmonitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.core.config.groups.TravelTimeCalculatorConfigGroup;

public class TimeDiscretizerTest {

	@Test
	void binCountAndTimes() {
		// same count as the travel time calculator: the last bin starts at maxTime
		TimeDiscretizer discretizer = new TimeDiscretizer(3600, 900);
		assertThat(discretizer.getIntervalCount()).isEqualTo(5);
		assertThat(discretizer.getTimes()).containsExactly(0, 900, 1800, 2700, 3600);

		List<String> visited = new ArrayList<>();
		discretizer.forEach((bin, time) -> visited.add(bin + "@" + time));
		assertThat(visited).containsExactly("0@0.0", "1@900.0", "2@1800.0", "3@2700.0", "4@3600.0");

		// maxTime not a multiple of the interval
		assertThat(new TimeDiscretizer(1000, 900).getIntervalCount()).isEqualTo(3);
	}

	@Test
	void indexAndDiscretize() {
		TimeDiscretizer discretizer = new TimeDiscretizer(3600, 900);
		assertThat(discretizer.getIdx(0)).isEqualTo(0);
		assertThat(discretizer.getIdx(899.9)).isEqualTo(0);
		assertThat(discretizer.getIdx(900)).isEqualTo(1);
		assertThat(discretizer.getIdx(3600)).isEqualTo(4);
		assertThat(discretizer.discretize(2000)).isEqualTo(1800);
	}

	@Test
	void timesOutsideTheRangeAreRejected() {
		TimeDiscretizer discretizer = new TimeDiscretizer(3600, 900);
		assertThatThrownBy(() -> discretizer.getIdx(-1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> discretizer.getIdx(3601)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new TimeDiscretizer(3600, 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new TimeDiscretizer(-1, 900)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void fromTravelTimeCalculatorConfig() {
		TravelTimeCalculatorConfigGroup config = new TravelTimeCalculatorConfigGroup();
		config.setMaxTime(7200);
		config.setTraveltimeBinSize(1800);
		TimeDiscretizer discretizer = new TimeDiscretizer(config);
		assertThat(discretizer.getTimeInterval()).isEqualTo(1800);
		assertThat(discretizer.getIntervalCount()).isEqualTo(TimeBinUtils.getTimeBinCount(7200, 1800));
	}
}
