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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.contrib.drt.extension.DrtWithExtensionsConfigGroup;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.dvrp.load.IntegerLoadType;
import org.matsim.contrib.dvrp.load.IntegersLoadType;
import org.matsim.contrib.dvrp.run.DvrpConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlexibleTransitParamsTest {

	/** Without requiredCapacity any vehicle may run a line service; a value is read with the load type of the mode. */
	@Test
	void requiredCapacity_noneByDefault_elseReadWithTheLoadType() {
		IntegerLoadType passengers = new IntegerLoadType("passengers");
		assertThat(new FlexibleTransitParams().getRequiredCapacity(passengers)).isEqualTo(passengers.getEmptyLoad());
		assertThat(new FlexibleTransitParams().setRequiredCapacity("1").getRequiredCapacity(passengers))
				.isEqualTo(passengers.fromInt(1));

		IntegersLoadType withWheelchairs = new IntegersLoadType("passengers", "wheelchairs");
		assertThat(new FlexibleTransitParams().setRequiredCapacity("1").getRequiredCapacity(withWheelchairs))
				.isEqualTo(withWheelchairs.fromArray(1, 0));
	}

	/** The load type is known only at setup, so a malformed value fails there, naming the parameter. */
	@Test
	void requiredCapacity_malformed_failsNamingTheParameter() {
		FlexibleTransitParams params = new FlexibleTransitParams().setRequiredCapacity("one");
		assertThatThrownBy(() -> params.getRequiredCapacity(new IntegerLoadType("passengers")))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("requiredCapacity").hasMessageContaining("one");
	}

	@Test
	void absentByDefault_soAModeIsOrdinaryDrt() {
		assertThat(new DrtWithExtensionsConfigGroup().getFlexibleTransitParams()).isEmpty();
	}

	@Test
	void writtenAndReadBack(@TempDir Path dir) {
		Config config = config();
		drt(config).addParameterSet(new FlexibleTransitParams()
				.setStopFlexibility(StopFlexibility.none)
				.setLineServiceLeadTime(600)
				.setEnforceMaxWait(false)
				.setLimitTravelTime(true));
		String file = dir.resolve("config.xml").toString();
		ConfigUtils.writeConfig(config, file);

		Config read = ConfigUtils.loadConfig(file, new MultiModeDrtConfigGroup(DrtWithExtensionsConfigGroup::new), new DvrpConfigGroup());

		FlexibleTransitParams params = drt(read).getFlexibleTransitParams().orElseThrow();
		assertThat(params.getStopFlexibility()).isEqualTo(StopFlexibility.none);
		assertThat(params.getLineServiceLeadTime()).isEqualTo(600);
		assertThat(params.isEnforceMaxWait()).isFalse();
		assertThat(params.isLimitTravelTime()).isTrue();
	}

	@Test
	void defaults() {
		FlexibleTransitParams params = new FlexibleTransitParams();
		assertThat(params.getLineServiceLeadTime()).isEqualTo(FlexibleTransitParams.DEFAULT_LINE_SERVICE_LEAD_TIME);
		assertThat(params.isEnforceMaxWait()).isTrue();
		assertThat(params.isLimitTravelTime()).isFalse();
	}

	@Test
	void stopFlexibilityIsRequired() {
		FlexibleTransitParams params = new FlexibleTransitParams();
		assertThatThrownBy(() -> params.checkConsistency(config())).hasMessageContaining("stopFlexibility");
	}

	private static Config config() {
		MultiModeDrtConfigGroup multiModeDrt = new MultiModeDrtConfigGroup(DrtWithExtensionsConfigGroup::new);
		DrtWithExtensionsConfigGroup drt = new DrtWithExtensionsConfigGroup();
		multiModeDrt.addParameterSet(drt);
		return ConfigUtils.createConfig(multiModeDrt, new DvrpConfigGroup());
	}

	private static DrtWithExtensionsConfigGroup drt(Config config) {
		return (DrtWithExtensionsConfigGroup) DrtConfigGroup.getSingleModeDrtConfig(config);
	}
}
