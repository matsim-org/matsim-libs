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

package org.matsim.contrib.drt.optimizer.insertion.repeatedselective;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * In which order the insertions of a cost-sorted list are checked with real paths. The variants of one slot (vehicle,
 * pickup and dropoff position; they differ only in the stop pair of a request with stop candidates) tie on the
 * estimate and rank next to each other, so checking the list top down can spend the whole retry budget on one slot.
 * The round-robin order spreads it over the best slots.
 * <p>
 * All methods work on the slot key of each list position (equal keys = same slot; only equals and hashCode are used)
 * and return list positions.
 */
final class SlotCheckOrder {

	private SlotCheckOrder() {
	}

	/**
	 * The order for a request: round robin over the best {@code slotRoundRobin} slots if the request has stop candidates
	 * and {@code slotRoundRobin} is positive, otherwise top down as before.
	 */
	static <K> List<Integer> forRequest(boolean hasStopCandidates, List<K> slotKeys, int slotRoundRobin, int budget) {
		return hasStopCandidates && slotRoundRobin > 0 ? roundRobin(slotKeys, slotRoundRobin, budget)
				: topDown(slotKeys.size(), budget);
	}

	/**
	 * Round robin over the first {@code slotLimit} slots of the list: the best variant of each slot, then the second
	 * best of each, and so on, at most {@code budget} positions.
	 */
	static <K> List<Integer> roundRobin(List<K> slotKeys, int slotLimit, int budget) {
		Map<K, List<Integer>> positionsBySlot = new LinkedHashMap<>();
		for (int i = 0; i < slotKeys.size(); i++) {
			K key = slotKeys.get(i);
			if (positionsBySlot.containsKey(key) || positionsBySlot.size() < slotLimit) {
				positionsBySlot.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
			}
		}
		List<Integer> order = new ArrayList<>();
		for (int round = 0; order.size() < budget; round++) {
			boolean added = false;
			for (List<Integer> positions : positionsBySlot.values()) {
				if (round < positions.size() && order.size() < budget) {
					order.add(positions.get(round));
					added = true;
				}
			}
			if (!added) {
				break;
			}
		}
		return order;
	}

	/** The top-down order: the first {@code budget} positions. */
	static List<Integer> topDown(int listSize, int budget) {
		List<Integer> order = new ArrayList<>();
		for (int i = 0; i < Math.min(listSize, budget); i++) {
			order.add(i);
		}
		return order;
	}

	/** Up to {@code count} positions of the chosen position's slot that were not checked yet, best estimate first. */
	static <K> List<Integer> sameSlotUnchecked(List<K> slotKeys, int chosen, Set<Integer> checked, int count) {
		List<Integer> positions = new ArrayList<>();
		for (int i = 0; i < slotKeys.size() && positions.size() < count; i++) {
			if (slotKeys.get(i).equals(slotKeys.get(chosen)) && !checked.contains(i)) {
				positions.add(i);
			}
		}
		return positions;
	}
}
