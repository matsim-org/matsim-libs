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

package org.matsim.contrib.drt.extension;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams.StopFlexibility;
import org.matsim.contrib.drt.run.DrtConfigGroup.OperationalScheme;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A flexible transit mode reads its lines from the transitStopFile, so it must be stopbased. */
class DrtWithExtensionsConfigGroupFlexTest {

	@Test
	void flexTransitWithDoor2door_isRejected() {
		DrtWithExtensionsConfigGroup drt = flexDrt(OperationalScheme.door2door);
		assertThatThrownBy(() -> drt.checkConsistency(config())).hasMessageContaining("door2door");
	}

	@Test
	void flexTransitWithServiceAreaBased_isRejected() {
		DrtWithExtensionsConfigGroup drt = flexDrt(OperationalScheme.serviceAreaBased);
		assertThatThrownBy(() -> drt.checkConsistency(config())).hasMessageContaining("stopbased")
				.hasMessageContaining("serviceAreaBased");
	}

	@Test
	void flexTransitWithStopbased_isAccepted() {
		DrtWithExtensionsConfigGroup drt = flexDrt(OperationalScheme.stopbased);
		drt.setTransitStopFile("stops.xml");
		assertThatCode(() -> drt.checkConsistency(config())).doesNotThrowAnyException();
	}

	private static DrtWithExtensionsConfigGroup flexDrt(OperationalScheme scheme) {
		DrtWithExtensionsConfigGroup drt = new DrtWithExtensionsConfigGroup();
		drt.setOperationalScheme(scheme);
		drt.addParameterSet(new FlexibleTransitParams().setStopFlexibility(StopFlexibility.none));
		return drt;
	}

	private static Config config() {
		return ConfigUtils.createConfig();
	}
}
