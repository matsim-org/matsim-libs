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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;

import org.apache.commons.lang3.tuple.ImmutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.geom.prep.PreparedPolygon;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.common.zones.Zone;
import org.matsim.contrib.common.zones.ZoneImpl;
import org.matsim.contrib.drt.run.DrtPickupDropoffRestrictionParams.RequiredInArea;
import org.matsim.contrib.dvrp.router.AccessEgressFacilityCandidates;
import org.matsim.contrib.dvrp.router.DvrpRoutingModule.AccessEgressFacilityFinder;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.DefaultRoutingRequest;
import org.matsim.core.router.RoutingRequest;
import org.matsim.facilities.FacilitiesUtils;
import org.matsim.facilities.Facility;

import com.google.common.base.VerifyException;

class CompositeDrtPickupDropoffRestrictionTest {

	private final Network network = NetworkUtils.createNetwork();

	// the areas are the rectangles [min, max] x [0, 1000], see area(); only the toNode of a link counts
	private final AreaDrtPickupDropoffRestriction areaA = area(0, 1000, RequiredInArea.pickupOrDropoff);
	private final AreaDrtPickupDropoffRestriction areaB = area(2000, 3000, RequiredInArea.pickupAndDropoff);

	private final Link inA = link("inA", 500, 500);
	private final Link inB = link("inB", 2500, 500);
	private final Link otherInB = link("otherInB", 2600, 500);
	private final Link inC = link("inC", 4500, 500);
	private final Link far = link("far", 9000, 9000);
	private final Link otherFar = link("otherFar", -9000, -9000);

	@Test
	void testAnyEndInAOrBothEndsInB() {
		var restriction = CompositeDrtPickupDropoffRestriction.or(List.of(areaA, areaB));

		assertThat(restriction.isAllowed(inA, far)).isTrue(); // pickup in A
		assertThat(restriction.isAllowed(far, inA)).isTrue(); // dropoff in A
		assertThat(restriction.isAllowed(inA, inB)).isTrue(); // A is satisfied, B is not
		assertThat(restriction.isAllowed(inB, otherInB)).isTrue(); // both in B
		assertThat(restriction.isAllowed(inB, far)).isFalse(); // only one end in B
		assertThat(restriction.isAllowed(far, inB)).isFalse();
		assertThat(restriction.isAllowed(far, otherFar)).isFalse();
	}

	@Test
	void testAnd() {
		var restriction = CompositeDrtPickupDropoffRestriction.and(
				List.of(area(0, 1000, RequiredInArea.pickup), area(2000, 3000, RequiredInArea.dropoff)));

		assertThat(restriction.isAllowed(inA, inB)).isTrue();
		assertThat(restriction.isAllowed(inB, inA)).isFalse();
		assertThat(restriction.isAllowed(inA, far)).isFalse();
		assertThat(restriction.isAllowed(far, inB)).isFalse();
	}

	@Test
	void testCompositesCanBeNested() {
		// pickup in A or B, and dropoff in C
		var restriction = CompositeDrtPickupDropoffRestriction.and(List.of(
				CompositeDrtPickupDropoffRestriction.or(
						List.of(area(0, 1000, RequiredInArea.pickup), area(2000, 3000, RequiredInArea.pickup))),
				area(4000, 5000, RequiredInArea.dropoff)));

		assertThat(restriction.isAllowed(inA, inC)).isTrue();
		assertThat(restriction.isAllowed(inB, inC)).isTrue();
		assertThat(restriction.isAllowed(far, inC)).isFalse();
		assertThat(restriction.isAllowed(inA, far)).isFalse();
	}

	@Test
	void testAtLeastOneRestrictionIsRequired() {
		assertThatThrownBy(() -> CompositeDrtPickupDropoffRestriction.and(List.of())).isInstanceOf(VerifyException.class);
		assertThatThrownBy(() -> CompositeDrtPickupDropoffRestriction.or(List.of())).isInstanceOf(VerifyException.class);
	}

	@Test
	void testRebalancingZonesOfOrAreUnrestrictedIfOneRestrictionDoesNotRestrictPickups() {
		// areaA is pickupOrDropoff: a pickup anywhere is fine if the dropoff lies in A
		var filter = CompositeDrtPickupDropoffRestriction.or(List.of(areaA, areaB)).pickupZoneFilter();
		assertThat(filter.test(zone("far", 4000, 5000))).isTrue();
	}

	@Test
	void testRebalancingZonesOfOrAreRestrictedIfAllRestrictionsRestrictPickups() {
		var filter = CompositeDrtPickupDropoffRestriction.or(
				List.of(area(0, 1000, RequiredInArea.pickup), area(2000, 3000, RequiredInArea.pickupAndDropoff)))
				.pickupZoneFilter();

		assertThat(filter.test(zone("insideA", 100, 900))).isTrue();
		assertThat(filter.test(zone("insideB", 2100, 2900))).isTrue();
		assertThat(filter.test(zone("far", 4000, 5000))).isFalse();
	}

	@Test
	void testRebalancingZonesOfAndHaveToPassEveryRestriction() {
		// a pickup has to lie in A and in the overlapping area [500, 1500] x [0, 1000]
		var filter = CompositeDrtPickupDropoffRestriction.and(
				List.of(area(0, 1000, RequiredInArea.pickup), area(500, 1500, RequiredInArea.pickup)))
				.pickupZoneFilter();

		assertThat(filter.test(zone("insideBoth", 600, 900))).isTrue();
		assertThat(filter.test(zone("onlyA", 100, 400))).isFalse();
		assertThat(filter.test(zone("far", 4000, 5000))).isFalse();

		// a restriction which does not restrict pickups does not narrow an AND
		var unnarrowed = CompositeDrtPickupDropoffRestriction.and(
				List.of(area(0, 1000, RequiredInArea.pickup), area(2000, 3000, RequiredInArea.dropoff)))
				.pickupZoneFilter();
		assertThat(unnarrowed.test(zone("insideA", 100, 900))).isTrue();
		assertThat(unnarrowed.test(zone("far", 4000, 5000))).isFalse();
	}

	@Test
	void testFinderWorksWithACompositeRestriction() {
		// access candidates: inA is the preferred one, far violates the restriction together with the egress 'otherFar'
		var finder = new PickupDropoffRestrictionAccessEgressFacilityFinder(
				candidatesDelegate(List.of(inA, far), List.of(otherFar)),
				CompositeDrtPickupDropoffRestriction.or(List.of(areaA, areaB)), network);

		assertThat(finder.findFacilities(request(inA, otherFar))).isPresent();
		assertThat(finder.findCandidates(request(inA, otherFar))).hasValueSatisfying(
				candidates -> assertThat(candidates.access()).extracting(Facility::getLinkId)
						.containsExactly(inA.getId()));

		// the preferred pair violates the restriction
		var refusing = new PickupDropoffRestrictionAccessEgressFacilityFinder(
				candidatesDelegate(List.of(far), List.of(otherFar)),
				CompositeDrtPickupDropoffRestriction.or(List.of(areaA, areaB)), network);
		assertThat(refusing.findFacilities(request(far, otherFar))).isEmpty();
		assertThat(refusing.findCandidates(request(far, otherFar))).isEmpty();
	}

	@Test
	void testNot() {
		// no trips entirely within A
		var restriction = new NotDrtPickupDropoffRestriction(area(0, 1000, RequiredInArea.pickupAndDropoff));

		assertThat(restriction.isAllowed(inA, inA)).isFalse();
		assertThat(restriction.isAllowed(inA, far)).isTrue();
		assertThat(restriction.isAllowed(far, inA)).isTrue();
		assertThat(restriction.isAllowed(far, otherFar)).isTrue();
	}

	@Test
	void testExactlyOneEndInAIsAnAndOfAnOrAndANot() {
		var restriction = CompositeDrtPickupDropoffRestriction.and(
				List.of(area(0, 1000, RequiredInArea.pickupOrDropoff),
						new NotDrtPickupDropoffRestriction(area(0, 1000, RequiredInArea.pickupAndDropoff))));

		assertThat(restriction.isAllowed(inA, far)).isTrue();
		assertThat(restriction.isAllowed(far, inA)).isTrue();
		assertThat(restriction.isAllowed(inA, inA)).isFalse();
		assertThat(restriction.isAllowed(far, otherFar)).isFalse();
	}

	@Test
	void testNotKeepsEveryRebalancingZoneButDoesNotWidenAnAnd() {
		var not = new NotDrtPickupDropoffRestriction(area(0, 1000, RequiredInArea.pickup));
		assertThat(not.pickupZoneFilter().test(zone("insideA", 100, 900))).isTrue();
		assertThat(not.pickupZoneFilter().test(zone("far", 4000, 5000))).isTrue();

		// the pickup restriction of the AND still narrows the zones
		var and = CompositeDrtPickupDropoffRestriction.and(
				List.of(area(0, 1000, RequiredInArea.pickup), new NotDrtPickupDropoffRestriction(areaB)));
		assertThat(and.pickupZoneFilter().test(zone("insideA", 100, 900))).isTrue();
		assertThat(and.pickupZoneFilter().test(zone("far", 4000, 5000))).isFalse();
	}

	@Test
	void testFinderRefusesATripViolatingANot() {
		var finder = new PickupDropoffRestrictionAccessEgressFacilityFinder(
				candidatesDelegate(List.of(inA), List.of(otherInB)),
				new NotDrtPickupDropoffRestriction(area(0, 3000, RequiredInArea.pickupAndDropoff)), network);

		assertThat(finder.findFacilities(request(inA, otherInB))).isEmpty();
		assertThat(finder.findCandidates(request(inA, otherInB))).isEmpty();
	}

	@Test
	void testStopCandidatesOfAnOrAreFilteredConservatively() {
		// (pickup or dropoff in A) or (pickup and dropoff in B); preferred pair: pickup in A, dropoff in B
		var finder = new PickupDropoffRestrictionAccessEgressFacilityFinder(
				candidatesDelegate(List.of(inA, otherInB), List.of(inB, far)),
				CompositeDrtPickupDropoffRestriction.or(List.of(areaA, areaB)), network);

		// 'far' is allowed with the preferred pickup (in A). 'otherInB' is allowed with the egress stop in B, but not with
		// the egress stop 'far' (not both ends in B), so it is dropped, although a trip from it to 'inB' would be allowed.
		assertThat(finder.findCandidates(request(inA, inB))).hasValueSatisfying(candidates -> {
			assertThat(candidates.access()).extracting(Facility::getLinkId).containsExactly(inA.getId());
			assertThat(candidates.egress()).extracting(Facility::getLinkId).containsExactly(inB.getId(), far.getId());
		});
	}

	private AccessEgressFacilityFinder candidatesDelegate(List<Link> access, List<Link> egress) {
		List<Facility> accessFacilities = access.stream().map(FacilitiesUtils::wrapLink).map(Facility.class::cast).toList();
		List<Facility> egressFacilities = egress.stream().map(FacilitiesUtils::wrapLink).map(Facility.class::cast).toList();
		return new AccessEgressFacilityFinder() {
			@Override
			public Optional<Pair<Facility, Facility>> findFacilities(RoutingRequest request) {
				return Optional.of(new ImmutablePair<>(accessFacilities.getFirst(), egressFacilities.getFirst()));
			}

			@Override
			public Optional<AccessEgressFacilityCandidates> findCandidates(RoutingRequest request) {
				return Optional.of(new AccessEgressFacilityCandidates(accessFacilities, egressFacilities));
			}
		};
	}

	private static RoutingRequest request(Link from, Link to) {
		return DefaultRoutingRequest.withoutAttributes(FacilitiesUtils.wrapLink(from), FacilitiesUtils.wrapLink(to), 0,
				null);
	}

	private static AreaDrtPickupDropoffRestriction area(double minX, double maxX, RequiredInArea requiredInArea) {
		var rectangle = new GeometryFactory().createPolygon(new Coordinate[] { new Coordinate(minX, 0),
				new Coordinate(maxX, 0), new Coordinate(maxX, 1000), new Coordinate(minX, 1000), new Coordinate(minX, 0) });
		return new AreaDrtPickupDropoffRestriction(List.of(PreparedGeometryFactory.prepare(rectangle)), requiredInArea);
	}

	// the zone is the rectangle [minX, maxX] x [100, 900], so it lies within the y-range of the areas
	private static Zone zone(String id, double minX, double maxX) {
		var rectangle = new GeometryFactory().createPolygon(new Coordinate[] { new Coordinate(minX, 100),
				new Coordinate(maxX, 100), new Coordinate(maxX, 900), new Coordinate(minX, 900), new Coordinate(minX, 100) });
		return new ZoneImpl(Id.create(id, Zone.class), new PreparedPolygon(rectangle), null);
	}

	private Link link(String id, double toX, double toY) {
		var from = NetworkUtils.createAndAddNode(network, Id.createNodeId(id + "_from"), new Coord(toX - 100, toY));
		var to = NetworkUtils.createAndAddNode(network, Id.createNodeId(id + "_to"), new Coord(toX, toY));
		return NetworkUtils.createAndAddLink(network, Id.createLinkId(id), from, to, 100, 10, 1000, 1);
	}
}
