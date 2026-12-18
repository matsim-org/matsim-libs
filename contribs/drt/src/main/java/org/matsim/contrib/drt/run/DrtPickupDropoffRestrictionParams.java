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

import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Map;

import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ReflectiveConfigGroup;

import com.google.common.base.Verify;

/**
 * Restricts a DRT service to trips whose pickup and/or dropoff lies within an area, independently of the
 * operational scheme. If absent, every trip is allowed (default behaviour).
 * <p>
 * A set is either an <i>area</i> (areaFile and requiredInArea) or a <i>combination</i> of nested sets of
 * the same type, which are combined by logical AND or OR, or negated (see {@link Combination}). Combinations can be nested, e.g. to
 * express an AND of ORs.
 * <p>
 * Every parameter belongs to one kind of set only: areaFile and requiredInArea to an area, combination to a combination.
 * They are checked in {@link #validate()}, and parameters which do not belong to a set are not written to the config.
 * <p>
 * Note on {@link Combination#or}: stop candidates (see FilteringAccessEgressFacilityFinder in dvrp) are filtered
 * conservatively, see {@link org.matsim.contrib.drt.routing.CompositeDrtPickupDropoffRestriction}.
 *
 * @see org.matsim.contrib.drt.routing.DrtPickupDropoffRestriction
 */
public final class DrtPickupDropoffRestrictionParams extends ReflectiveConfigGroup {
	public static final String SET_NAME = "pickupDropoffRestriction";

	public static final String AREA_FILE = "areaFile";
	public static final String REQUIRED_IN_AREA = "requiredInArea";
	public static final String COMBINATION = "combination";

	public enum RequiredInArea {
		/** The pickup has to lie within the area, the dropoff may lie anywhere. */
		pickup,
		/** The dropoff has to lie within the area, the pickup may lie anywhere. */
		dropoff,
		/** At least one of pickup and dropoff has to lie within the area. */
		pickupOrDropoff,
		/** Both pickup and dropoff have to lie within the area. */
		pickupAndDropoff
	}

	public enum Combination {
		/** A trip has to satisfy all nested restrictions. */
		and,
		/** A trip has to satisfy at least one nested restriction. */
		or,
		/** A trip must not satisfy the nested restriction (exactly one nested set), i.e. an exclusion. */
		not
	}

	@Parameter(AREA_FILE)
	@Comment("Only for an area (not together with nested pickupDropoffRestriction sets): path to a GIS file (shp or"
			+ " gpkg) holding the polygons of the area. Must not be blank. The location of a pickup or dropoff is the"
			+ " toNode of its link, as for the stops of operationalScheme=serviceAreaBased.")
	@Nullable
	private String areaFile = null;

	@Parameter(REQUIRED_IN_AREA)
	@Comment("Only for an area, where it is required: which end of a DRT trip has to lie within the area: pickup (pickup"
			+ " in the area, dropoff anywhere), dropoff (dropoff in the area, pickup anywhere), pickupOrDropoff (at least"
			+ " one of them in the area) or pickupAndDropoff (both in the area). Trips violating the restriction are"
			+ " not routed with DRT. With pickup and pickupAndDropoff, the rebalancing zones are additionally restricted to"
			+ " those intersecting the area.")
	@Nullable
	private RequiredInArea requiredInArea = null;

	@Parameter(COMBINATION)
	@Comment("Only for a combination of nested pickupDropoffRestriction sets, where it is required: and (a trip has to"
			+ " satisfy all of them), or (a trip has to satisfy at least one of them) or not (exactly one nested set, a"
			+ " trip must not satisfy it, e.g. 'not both ends in the city center'). The rebalancing zones are"
			+ " restricted accordingly: and = zones passing the restriction of every nested set, or = zones passing the"
			+ " restriction of at least one nested set, not = all zones. Note that with or and not, the alternative stops"
			+ " of a trip are filtered conservatively: a stop is only kept if it is allowed together with every remaining"
			+ " stop of the other end,"
			+ " e.g. an access stop in an area that requires both ends inside is dropped as soon as one of the egress"
			+ " stops lies outside of it. The preferred stops, which decide whether a trip is routed, are not affected.")
	@Nullable
	private Combination combination = null;

	public DrtPickupDropoffRestrictionParams() {
		super(SET_NAME);
	}

	@Nullable
	public String getAreaFile() {
		return areaFile;
	}

	public void setAreaFile(@Nullable String areaFile) {
		this.areaFile = areaFile;
	}

	/**
	 * @return the configured value, null if not set (which is only valid for a combination)
	 */
	@Nullable
	public RequiredInArea getRequiredInArea() {
		return requiredInArea;
	}

	public void setRequiredInArea(@Nullable RequiredInArea requiredInArea) {
		this.requiredInArea = requiredInArea;
	}

	@Nullable
	public Combination getCombination() {
		return combination;
	}

	public void setCombination(@Nullable Combination combination) {
		this.combination = combination;
	}

	/**
	 * @return true if this set describes an area, false if it combines nested sets
	 */
	public boolean isArea() {
		return areaFile != null;
	}

	public List<DrtPickupDropoffRestrictionParams> getNestedRestrictions() {
		return getParameterSets(SET_NAME).stream()
				.filter(DrtPickupDropoffRestrictionParams.class::isInstance)
				.map(DrtPickupDropoffRestrictionParams.class::cast)
				.toList();
	}

	public void addNestedRestriction(DrtPickupDropoffRestrictionParams nestedRestriction) {
		addParameterSet(nestedRestriction);
	}

	@Override
	public ConfigGroup createParameterSet(String type) {
		if (SET_NAME.equals(type)) {
			return new DrtPickupDropoffRestrictionParams();
		}
		throw new IllegalArgumentException("unknown set type " + type);
	}

	/**
	 * Parameters which are not set (e.g. the combination of an area) are left out of the written config, instead of
	 * being written as "null", so every set only shows the parameters that belong to it.
	 */
	@Override
	protected void addParameterToMap(Map<String, String> map, String paramName) {
		String value = getValue(paramName);
		if (value != null && !value.equalsIgnoreCase("null")) {
			map.put(paramName, value);
		}
	}

	@Override
	protected void checkConsistency(Config config) {
		super.checkConsistency(config);
		validate();
	}

	/**
	 * Checks that this set is either a well-formed area or a well-formed combination. Does not check the nested sets,
	 * which are checked by {@link #checkConsistency(Config)} and when the restriction is created.
	 *
	 * @throws com.google.common.base.VerifyException if not
	 */
	public void validate() {
		boolean hasNestedRestrictions = !getNestedRestrictions().isEmpty();
		if (areaFile != null) {
			Verify.verify(!areaFile.isBlank(), "The %s of a %s must not be blank.", AREA_FILE, SET_NAME);
			Verify.verify(!hasNestedRestrictions,
					"The %s '%s' must not have nested %s sets: either it is an area (%s) or it combines nested sets.",
					SET_NAME, areaFile, SET_NAME, AREA_FILE);
			Verify.verify(requiredInArea != null,
					"The area '%s' needs a %s (%s, %s, %s or %s).", areaFile, REQUIRED_IN_AREA, RequiredInArea.pickup,
					RequiredInArea.dropoff, RequiredInArea.pickupOrDropoff, RequiredInArea.pickupAndDropoff);
			Verify.verify(combination == null,
					"%s is only allowed for a %s combining nested sets, not for the area '%s'.", COMBINATION, SET_NAME,
					areaFile);
		} else {
			Verify.verify(hasNestedRestrictions, "A %s needs either an %s or nested %s sets.", SET_NAME, AREA_FILE,
					SET_NAME);
			Verify.verify(combination != null,
					"A %s combining nested sets needs a %s (%s, %s or %s).", SET_NAME, COMBINATION, Combination.and,
					Combination.or, Combination.not);
			Verify.verify(combination != Combination.not || getNestedRestrictions().size() == 1,
					"A %s with %s %s needs exactly one nested %s set, but has %s.", SET_NAME, COMBINATION,
					Combination.not, SET_NAME, getNestedRestrictions().size());
			Verify.verify(requiredInArea == null,
					"%s is only allowed for an area, not for a %s combining nested sets.", REQUIRED_IN_AREA, SET_NAME);
		}
	}
}
