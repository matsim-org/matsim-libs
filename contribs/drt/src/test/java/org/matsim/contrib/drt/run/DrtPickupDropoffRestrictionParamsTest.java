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

import jakarta.annotation.Nullable;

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
	void testNothingIsSetByDefault() {
		var params = new DrtPickupDropoffRestrictionParams();
		assertThat(params.getAreaFile()).isNull();
		assertThat(params.getRequiredInArea()).isNull();
		assertThat(params.getCombination()).isNull();
	}

	@Test
	void testAreaNeedsARequiredInArea() {
		// no default: a forgotten value must not silently fall back to one of the options
		assertRejected(ConfigUtils.createConfig(), area("A.shp", null), "needs a requiredInArea");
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
	void testNestedRestrictionsWriteAndRead() {
		// (pickup or dropoff in A) or (pickup and dropoff in B)
		DrtPickupDropoffRestrictionParams combined = combination(Combination.or);
		combined.addNestedRestriction(area("A.shp", RequiredInArea.pickupOrDropoff));
		combined.addNestedRestriction(area("B.shp", RequiredInArea.pickupAndDropoff));

		DrtPickupDropoffRestrictionParams reloaded = writeAndReload(combined);

		assertThat(reloaded.isArea()).isFalse();
		assertThat(reloaded.getRequiredInArea()).isNull();
		assertThat(reloaded.getCombination()).isEqualTo(Combination.or);
		assertThat(reloaded.getNestedRestrictions()).hasSize(2);
		assertThat(reloaded.getNestedRestrictions().get(0).getAreaFile()).isEqualTo("A.shp");
		assertThat(reloaded.getNestedRestrictions().get(0).getRequiredInArea()).isEqualTo(RequiredInArea.pickupOrDropoff);
		assertThat(reloaded.getNestedRestrictions().get(1).getAreaFile()).isEqualTo("B.shp");
		assertThat(reloaded.getNestedRestrictions().get(1).getRequiredInArea()).isEqualTo(RequiredInArea.pickupAndDropoff);
		assertThat(reloaded.getNestedRestrictions().get(0).getCombination()).isNull();
		assertThatCode(() -> reloaded.validate()).doesNotThrowAnyException();
	}

	@Test
	void testNotWriteAndRead() {
		// no trips entirely within the city center
		DrtPickupDropoffRestrictionParams not = combination(Combination.not);
		not.addNestedRestriction(area("cityCenter.shp", RequiredInArea.pickupAndDropoff));

		DrtPickupDropoffRestrictionParams reloaded = writeAndReload(not);

		assertThat(reloaded.getCombination()).isEqualTo(Combination.not);
		assertThat(reloaded.getNestedRestrictions()).hasSize(1);
		assertThat(reloaded.getNestedRestrictions().getFirst().getAreaFile()).isEqualTo("cityCenter.shp");
		assertThatCode(reloaded::validate).doesNotThrowAnyException();
	}

	@Test
	void testNotNeedsExactlyOneNestedRestriction() {
		Config config = ConfigUtils.createConfig();

		DrtPickupDropoffRestrictionParams one = combination(Combination.not);
		one.addNestedRestriction(area("A.shp", RequiredInArea.pickup));
		assertThatCode(() -> one.checkConsistency(config)).doesNotThrowAnyException();

		DrtPickupDropoffRestrictionParams two = combination(Combination.not);
		two.addNestedRestriction(area("A.shp", RequiredInArea.pickup));
		two.addNestedRestriction(area("B.shp", RequiredInArea.pickup));
		assertRejected(config, two, "needs exactly one nested");

		assertRejected(config, combination(Combination.not), "needs either an areaFile or nested");
	}

	@Test
	void testNestingCanBeDeeperThanOneLevel() {
		DrtPickupDropoffRestrictionParams inner = combination(Combination.or);
		inner.addNestedRestriction(area("A.shp", RequiredInArea.pickup));
		inner.addNestedRestriction(area("B.shp", RequiredInArea.pickup));
		DrtPickupDropoffRestrictionParams outer = combination(Combination.and);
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
	void testValidSets() {
		Config config = ConfigUtils.createConfig();

		for (RequiredInArea requiredInArea : RequiredInArea.values()) {
			assertThatCode(() -> area("A.shp", requiredInArea).checkConsistency(config)).doesNotThrowAnyException();
		}

		DrtPickupDropoffRestrictionParams combined = combination(Combination.or);
		combined.addNestedRestriction(area("A.shp", RequiredInArea.pickup));
		assertThatCode(() -> combined.checkConsistency(config)).doesNotThrowAnyException();
	}

	@Test
	void testEitherAnAreaFileOrNestedRestrictions() {
		Config config = ConfigUtils.createConfig();

		DrtPickupDropoffRestrictionParams both = area("A.shp", RequiredInArea.pickup);
		both.addNestedRestriction(area("B.shp", RequiredInArea.pickup));
		assertRejected(config, both, "must not have nested");

		assertRejected(config, new DrtPickupDropoffRestrictionParams(), "needs either an areaFile or nested");
	}

	@Test
	void testCombinationOnAnAreaIsRejected() {
		DrtPickupDropoffRestrictionParams area = area("A.shp", RequiredInArea.pickupOrDropoff);
		area.setCombination(Combination.or);
		assertRejected(ConfigUtils.createConfig(), area, "combination is only allowed for");
	}

	@Test
	void testRequiredInAreaOnACombinationIsRejected() {
		DrtPickupDropoffRestrictionParams combined = combination(Combination.or);
		combined.setRequiredInArea(RequiredInArea.pickupOrDropoff);
		combined.addNestedRestriction(area("A.shp", RequiredInArea.pickup));
		assertRejected(ConfigUtils.createConfig(), combined, "requiredInArea is only allowed for an area");
	}

	@Test
	void testCombinationNeedsACombinationParameter() {
		// no default: forgetting it would silently restrict (and) or open (or) the service
		DrtPickupDropoffRestrictionParams combined = new DrtPickupDropoffRestrictionParams();
		combined.addNestedRestriction(area("A.shp", RequiredInArea.pickup));
		assertRejected(ConfigUtils.createConfig(), combined, "needs a combination");
	}

	@Test
	void testBlankAreaFileIsRejected() {
		for (String blank : new String[] { "", "  " }) {
			assertRejected(ConfigUtils.createConfig(), area(blank, RequiredInArea.pickup), "must not be blank");
		}
	}

	@Test
	void testParametersThatDoNotBelongToASetAreNotWritten() {
		// not written as "null" either, so every set only shows the parameters that belong to it
		assertThat(area("A.shp", RequiredInArea.pickup).getParams()).containsOnlyKeys(
				DrtPickupDropoffRestrictionParams.AREA_FILE, DrtPickupDropoffRestrictionParams.REQUIRED_IN_AREA);
		assertThat(combination(Combination.and).getParams()).containsOnlyKeys(
				DrtPickupDropoffRestrictionParams.COMBINATION);
	}

	private static void assertRejected(Config config, DrtPickupDropoffRestrictionParams params, String message) {
		assertThatThrownBy(() -> params.checkConsistency(config)).isInstanceOf(VerifyException.class)
				.hasMessageContaining(message);
		// the restriction is not created from malformed params either
		assertThatThrownBy(() -> DrtPickupDropoffRestriction.create(config, params)).isInstanceOf(VerifyException.class)
				.hasMessageContaining(message);
	}

	private static DrtPickupDropoffRestrictionParams combination(Combination combination) {
		DrtPickupDropoffRestrictionParams params = new DrtPickupDropoffRestrictionParams();
		params.setCombination(combination);
		return params;
	}

	private static DrtPickupDropoffRestrictionParams area(String areaFile, @Nullable RequiredInArea requiredInArea) {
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
