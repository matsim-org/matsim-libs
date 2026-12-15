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
import jakarta.validation.constraints.NotNull;

import java.util.List;

import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ReflectiveConfigGroup;

import com.google.common.base.Verify;

/**
 * Restricts a DRT service to trips whose pickup and/or dropoff lies within an area, independently of the
 * operational scheme. If absent, every trip is allowed (default behaviour).
 * <p>
 * A set is either an <i>area</i> (areaFile and requiredInArea) or a <i>combination</i> of nested sets of the same type,
 * which are combined by logical AND or OR (see {@link Combination}). Combinations can be nested, e.g. to express an AND
 * of ORs.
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
		or
	}

	@Parameter(AREA_FILE)
	@Comment("Only for an area (not together with nested pickupDropoffRestriction sets): path to a GIS file (shp or"
			+ " gpkg) holding the polygons of the area. The location of a pickup or dropoff is the toNode of its link,"
			+ " as for the stops of operationalScheme=serviceAreaBased.")
	@Nullable
	private String areaFile = null;

	@Parameter(REQUIRED_IN_AREA)
	@Comment("Only for an area: which end of a DRT trip has to lie within the area: pickup (pickup in the area, dropoff"
			+ " anywhere), dropoff (dropoff in the area, pickup anywhere), pickupOrDropoff (at least one of them in the"
			+ " area) or pickupAndDropoff (both in the area). Trips violating the restriction are not routed with DRT."
			+ " With pickup and pickupAndDropoff, the rebalancing zones are additionally restricted to those"
			+ " intersecting the area.")
	@NotNull
	private RequiredInArea requiredInArea = RequiredInArea.pickupOrDropoff;

	@Parameter(COMBINATION)
	@Comment("Only for a combination of nested pickupDropoffRestriction sets: and (a trip has to satisfy all of them)"
			+ " or or (a trip has to satisfy at least one of them). The rebalancing zones are restricted accordingly:"
			+ " and = zones passing the restriction of every nested set, or = zones passing the restriction of at least"
			+ " one nested set.")
	@NotNull
	private Combination combination = Combination.and;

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

	public RequiredInArea getRequiredInArea() {
		return requiredInArea;
	}

	public void setRequiredInArea(RequiredInArea requiredInArea) {
		this.requiredInArea = requiredInArea;
	}

	public Combination getCombination() {
		return combination;
	}

	public void setCombination(Combination combination) {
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

	@Override
	protected void checkConsistency(Config config) {
		super.checkConsistency(config);
		Verify.verify(isArea() != !getNestedRestrictions().isEmpty(),
				"A %s needs either an %s or nested %s sets, not both and not none.", SET_NAME, AREA_FILE, SET_NAME);
	}
}
