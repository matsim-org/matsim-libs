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

import java.util.function.Predicate;

import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.common.zones.Zone;

/**
 * Negates a {@link DrtPickupDropoffRestriction}: a trip is allowed if and only if the nested restriction does not allow
 * it. Together with {@link CompositeDrtPickupDropoffRestriction} this expresses exclusions, e.g. "no trips entirely
 * within the city center" (NOT of an area with pickupAndDropoff) or "exactly one end in the area" (AND of an area with
 * pickupOrDropoff and the NOT of the same area with pickupAndDropoff).
 * <p>
 * <b>Rebalancing zones:</b> the filter keeps every zone. Excluding the trips which the nested restriction allows does not
 * tell where the remaining allowed pickups are in general (e.g. NOT of an area with dropoff allows pickups anywhere), so
 * this is the only safe over-approximation. Within an AND, the other restrictions still narrow the zones.
 * <p>
 * <b>Stop candidates:</b> like for an OR, the alternative stops are filtered conservatively, see
 * {@link CompositeDrtPickupDropoffRestriction}.
 */
public final class NotDrtPickupDropoffRestriction implements DrtPickupDropoffRestriction {

	private final DrtPickupDropoffRestriction restriction;

	public NotDrtPickupDropoffRestriction(DrtPickupDropoffRestriction restriction) {
		this.restriction = restriction;
	}

	@Override
	public boolean isAllowed(Link pickupLink, Link dropoffLink) {
		return !restriction.isAllowed(pickupLink, dropoffLink);
	}

	@Override
	public Predicate<Zone> pickupZoneFilter() {
		return zone -> true;
	}
}
