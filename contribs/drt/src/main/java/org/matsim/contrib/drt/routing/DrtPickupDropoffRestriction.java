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

package org.matsim.contrib.drt.routing;

import java.util.List;
import java.util.function.Predicate;

import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.common.zones.Zone;
import org.matsim.contrib.drt.run.DrtPickupDropoffRestrictionParams;
import org.matsim.core.config.Config;

import com.google.common.base.Verify;

/**
 * Decides whether a DRT trip is allowed given its pickup and dropoff link, see {@link DrtPickupDropoffRestrictionParams}.
 * It is used during routing (see {@link PickupDropoffRestrictionAccessEgressFacilityFinder}) and as a safety net in the
 * QSim (see {@link org.matsim.contrib.drt.passenger.DrtPickupDropoffRestrictionRequestValidator}), so both decide in
 * the same way.
 * <p>
 * Implementations: {@link AreaDrtPickupDropoffRestriction} for a single area, and
 * {@link CompositeDrtPickupDropoffRestriction} to combine restrictions by logical AND / OR (arbitrarily nestable).
 */
public interface DrtPickupDropoffRestriction {

	boolean isAllowed(Link pickupLink, Link dropoffLink);

	/**
	 * Used to restrict the rebalancing zone system to where pickups can happen: a zone is kept if it can contain an
	 * allowed pickup. This may be an over-approximation (zones are never dropped wrongly), e.g. a restriction which does
	 * not restrict pickups returns {@code zone -> true}.
	 */
	Predicate<Zone> pickupZoneFilter();

	/**
	 * Creates the restriction described by the params: an {@link AreaDrtPickupDropoffRestriction} if the params have an
	 * area file, otherwise a {@link CompositeDrtPickupDropoffRestriction} of the nested params.
	 */
	static DrtPickupDropoffRestriction create(Config config, DrtPickupDropoffRestrictionParams params) {
		List<DrtPickupDropoffRestrictionParams> nested = params.getNestedRestrictions();
		Verify.verify(params.isArea() != !nested.isEmpty(),
				"A %s needs either an %s or nested %s sets, not both and not none.",
				DrtPickupDropoffRestrictionParams.SET_NAME, DrtPickupDropoffRestrictionParams.AREA_FILE,
				DrtPickupDropoffRestrictionParams.SET_NAME);

		if (params.isArea()) {
			return AreaDrtPickupDropoffRestriction.create(config, params);
		}
		List<DrtPickupDropoffRestriction> restrictions = nested.stream().map(set -> create(config, set)).toList();
		return switch (params.getCombination()) {
			case and -> CompositeDrtPickupDropoffRestriction.and(restrictions);
			case or -> CompositeDrtPickupDropoffRestriction.or(restrictions);
		};
	}
}
