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

package org.matsim.contrib.drt.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.contrib.drt.routing.DrtPickupDropoffRestriction;
import org.matsim.contrib.drt.run.DrtPickupDropoffRestrictionParams.Combination;
import org.matsim.contrib.drt.run.DrtPickupDropoffRestrictionParams.RequiredInArea;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;

import com.google.common.base.VerifyException;

class DrtPickupDropoffRestrictionParamsTest {

	@TempDir
	private Path temporaryDirectory;

	@Test
	void testRestrictionIsOptional() {
		assertThat(new DrtConfigGroup().getPickupDropoffRestrictionParams()).isEmpty();
	}

	@Test
	void testDefaultIsPickupOrDropoff() {
		assertThat(new DrtPickupDropoffRestrictionParams().getRequiredInArea()).isEqualTo(RequiredInArea.pickupOrDropoff);
	}

	@Test
	void testWriteAndRead() {
		DrtConfigGroup drtConfig = new DrtConfigGroup();
		DrtPickupDropoffRestrictionParams params = new DrtPickupDropoffRestrictionParams();
		params.setAreaFile("area.shp");
		params.setRequiredInArea(RequiredInArea.dropoff);
		drtConfig.addParameterSet(params);

		Config config = ConfigUtils.createConfig();
		ConfigUtils.addOrGetModule(config, MultiModeDrtConfigGroup.class).addParameterSet(drtConfig);
		Path configFile = temporaryDirectory.resolve("config.xml");
		ConfigUtils.writeConfig(config, configFile.toString());

		Config reloadedConfig = ConfigUtils.loadConfig(configFile.toString(), new MultiModeDrtConfigGroup());
		DrtPickupDropoffRestrictionParams reloaded = MultiModeDrtConfigGroup.get(reloadedConfig)
				.getModalElements()
				.iterator()
				.next()
				.getPickupDropoffRestrictionParams()
				.orElseThrow();
		assertThat(reloaded.getAreaFile()).isEqualTo("area.shp");
		assertThat(reloaded.getRequiredInArea()).isEqualTo(RequiredInArea.dropoff);
	}

	@Test
	void testDefaultCombinationIsAnd() {
		assertThat(new DrtPickupDropoffRestrictionParams().getCombination()).isEqualTo(Combination.and);
	}

	@Test
	void testNestedRestrictionsWriteAndRead() {
		// (pickup or dropoff in A) or (pickup and dropoff in B)
		DrtPickupDropoffRestrictionParams combined = new DrtPickupDropoffRestrictionParams();
		combined.setCombination(Combination.or);
		combined.addNestedRestriction(area("A.shp", RequiredInArea.pickupOrDropoff));
		combined.addNestedRestriction(area("B.shp", RequiredInArea.pickupAndDropoff));

		DrtPickupDropoffRestrictionParams reloaded = writeAndReload(combined);

		assertThat(reloaded.isArea()).isFalse();
		assertThat(reloaded.getCombination()).isEqualTo(Combination.or);
		assertThat(reloaded.getNestedRestrictions()).hasSize(2);
		assertThat(reloaded.getNestedRestrictions().get(0).getAreaFile()).isEqualTo("A.shp");
		assertThat(reloaded.getNestedRestrictions().get(0).getRequiredInArea()).isEqualTo(RequiredInArea.pickupOrDropoff);
		assertThat(reloaded.getNestedRestrictions().get(1).getAreaFile()).isEqualTo("B.shp");
		assertThat(reloaded.getNestedRestrictions().get(1).getRequiredInArea()).isEqualTo(RequiredInArea.pickupAndDropoff);
	}

	@Test
	void testNestingCanBeDeeperThanOneLevel() {
		DrtPickupDropoffRestrictionParams inner = new DrtPickupDropoffRestrictionParams();
		inner.setCombination(Combination.or);
		inner.addNestedRestriction(area("A.shp", RequiredInArea.pickup));
		inner.addNestedRestriction(area("B.shp", RequiredInArea.pickup));
		DrtPickupDropoffRestrictionParams outer = new DrtPickupDropoffRestrictionParams();
		outer.setCombination(Combination.and);
		outer.addNestedRestriction(inner);
		outer.addNestedRestriction(area("C.shp", RequiredInArea.dropoff));

		DrtPickupDropoffRestrictionParams reloaded = writeAndReload(outer);

		assertThat(reloaded.getCombination()).isEqualTo(Combination.and);
		assertThat(reloaded.getNestedRestrictions()).hasSize(2);
		DrtPickupDropoffRestrictionParams reloadedInner = reloaded.getNestedRestrictions().get(0);
		assertThat(reloadedInner.getCombination()).isEqualTo(Combination.or);
		assertThat(reloadedInner.getNestedRestrictions()).extracting(DrtPickupDropoffRestrictionParams::getAreaFile)
				.containsExactly("A.shp", "B.shp");
		assertThat(reloaded.getNestedRestrictions().get(1).getAreaFile()).isEqualTo("C.shp");
	}

	@Test
	void testEitherAnAreaFileOrNestedRestrictions() {
		Config config = ConfigUtils.createConfig();

		assertThatCode(() -> area("A.shp", RequiredInArea.pickup).checkConsistency(config)).doesNotThrowAnyException();

		DrtPickupDropoffRestrictionParams combined = new DrtPickupDropoffRestrictionParams();
		combined.addNestedRestriction(area("A.shp", RequiredInArea.pickup));
		assertThatCode(() -> combined.checkConsistency(config)).doesNotThrowAnyException();

		DrtPickupDropoffRestrictionParams both = area("A.shp", RequiredInArea.pickup);
		both.addNestedRestriction(area("B.shp", RequiredInArea.pickup));
		assertThatThrownBy(() -> both.checkConsistency(config)).isInstanceOf(VerifyException.class);
		assertThatThrownBy(() -> DrtPickupDropoffRestriction.create(config, both)).isInstanceOf(VerifyException.class);

		DrtPickupDropoffRestrictionParams none = new DrtPickupDropoffRestrictionParams();
		assertThatThrownBy(() -> none.checkConsistency(config)).isInstanceOf(VerifyException.class);
		assertThatThrownBy(() -> DrtPickupDropoffRestriction.create(config, none)).isInstanceOf(VerifyException.class);
	}

	private static DrtPickupDropoffRestrictionParams area(String areaFile, RequiredInArea requiredInArea) {
		DrtPickupDropoffRestrictionParams params = new DrtPickupDropoffRestrictionParams();
		params.setAreaFile(areaFile);
		params.setRequiredInArea(requiredInArea);
		return params;
	}

	private DrtPickupDropoffRestrictionParams writeAndReload(DrtPickupDropoffRestrictionParams params) {
		DrtConfigGroup drtConfig = new DrtConfigGroup();
		drtConfig.addParameterSet(params);

		Config config = ConfigUtils.createConfig();
		ConfigUtils.addOrGetModule(config, MultiModeDrtConfigGroup.class).addParameterSet(drtConfig);
		Path configFile = temporaryDirectory.resolve("config.xml");
		ConfigUtils.writeConfig(config, configFile.toString());

		Config reloadedConfig = ConfigUtils.loadConfig(configFile.toString(), new MultiModeDrtConfigGroup());
		return MultiModeDrtConfigGroup.get(reloadedConfig)
				.getModalElements()
				.iterator()
				.next()
				.getPickupDropoffRestrictionParams()
				.orElseThrow();
	}
}
