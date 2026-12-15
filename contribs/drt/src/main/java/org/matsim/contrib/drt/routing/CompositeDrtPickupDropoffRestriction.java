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

import com.google.common.base.Verify;

/**
 * Combines {@link DrtPickupDropoffRestriction}s by logical AND or OR. As the children are restrictions themselves,
 * composites can be nested (e.g. an AND of ORs).
 */
public final class CompositeDrtPickupDropoffRestriction implements DrtPickupDropoffRestriction {

	private enum Operator {
		AND, OR
	}

	private final Operator operator;
	private final List<DrtPickupDropoffRestriction> restrictions;

	private CompositeDrtPickupDropoffRestriction(Operator operator, List<DrtPickupDropoffRestriction> restrictions) {
		Verify.verify(!restrictions.isEmpty(), "A composite pickup/dropoff restriction needs at least one restriction.");
		this.operator = operator;
		this.restrictions = List.copyOf(restrictions);
	}

	/** A trip is allowed if it is allowed by all restrictions. */
	public static CompositeDrtPickupDropoffRestriction and(List<DrtPickupDropoffRestriction> restrictions) {
		return new CompositeDrtPickupDropoffRestriction(Operator.AND, restrictions);
	}

	/** A trip is allowed if it is allowed by at least one restriction. */
	public static CompositeDrtPickupDropoffRestriction or(List<DrtPickupDropoffRestriction> restrictions) {
		return new CompositeDrtPickupDropoffRestriction(Operator.OR, restrictions);
	}

	@Override
	public boolean isAllowed(Link pickupLink, Link dropoffLink) {
		return switch (operator) {
			case AND -> restrictions.stream().allMatch(restriction -> restriction.isAllowed(pickupLink, dropoffLink));
			case OR -> restrictions.stream().anyMatch(restriction -> restriction.isAllowed(pickupLink, dropoffLink));
		};
	}

	/**
	 * An allowed pickup of an AND is allowed by every restriction, so its zone has to pass every filter. An allowed
	 * pickup of an OR is allowed by at least one restriction, so its zone has to pass at least one filter. A restriction
	 * which does not restrict pickups passes every zone, so it does not narrow an AND and makes an OR unrestricted.
	 */
	@Override
	public Predicate<Zone> pickupZoneFilter() {
		List<Predicate<Zone>> filters = restrictions.stream().map(DrtPickupDropoffRestriction::pickupZoneFilter).toList();
		return switch (operator) {
			case AND -> zone -> filters.stream().allMatch(filter -> filter.test(zone));
			case OR -> zone -> filters.stream().anyMatch(filter -> filter.test(zone));
		};
	}
}
