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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class SlotCheckOrderTest {
	// list positions 0-6: slot A has variants at 0, 1, 2, slot B at 3, 4, slot C at 5, slot D at 6
	private static final List<String> SLOTS = List.of("A", "A", "A", "B", "B", "C", "D");

	@Test
	void roundRobinTakesTheBestVariantOfEachSlotThenTheSecondBest() {
		assertThat(SlotCheckOrder.roundRobin(SLOTS, 3, 6)).containsExactly(0, 3, 5, 1, 4, 2);
	}

	@Test
	void roundRobinIgnoresSlotsBeyondTheLimit() {
		assertThat(SlotCheckOrder.roundRobin(SLOTS, 2, 10)).containsExactly(0, 3, 1, 4, 2);
	}

	@Test
	void roundRobinStopsAtTheBudget() {
		assertThat(SlotCheckOrder.roundRobin(SLOTS, 3, 4)).containsExactly(0, 3, 5, 1);
	}

	@Test
	void roundRobinOverOneSlotIsTopDown() {
		assertThat(SlotCheckOrder.roundRobin(List.of("A", "A", "A"), 4, 2)).containsExactly(0, 1);
	}

	@Test
	void topDownTakesTheFirstPositionsUpToTheBudget() {
		assertThat(SlotCheckOrder.topDown(5, 3)).containsExactly(0, 1, 2);
		assertThat(SlotCheckOrder.topDown(2, 5)).containsExactly(0, 1);
	}

	@Test
	void sameSlotUncheckedSkipsCheckedPositionsAndStopsAtTheCount() {
		List<String> slots = List.of("A", "B", "A", "A", "B");

		assertThat(SlotCheckOrder.sameSlotUnchecked(slots, 0, Set.of(0), 1)).containsExactly(2);
		assertThat(SlotCheckOrder.sameSlotUnchecked(slots, 0, Set.of(0), 5)).containsExactly(2, 3);
		assertThat(SlotCheckOrder.sameSlotUnchecked(slots, 0, Set.of(0, 2), 5)).containsExactly(3);
		assertThat(SlotCheckOrder.sameSlotUnchecked(slots, 0, Set.of(0), 0)).isEmpty();
	}

	@Test
	void requestWithStopCandidatesUsesTheRoundRobinWhenItIsOn() {
		assertThat(SlotCheckOrder.forRequest(true, SLOTS, 3, 6)).containsExactly(0, 3, 5, 1, 4, 2);
	}

	@Test
	void requestWithoutStopCandidatesIsCheckedTopDownWhateverTheRoundRobin() {
		assertThat(SlotCheckOrder.forRequest(false, SLOTS, 3, 4)).containsExactly(0, 1, 2, 3);
	}

	@Test
	void roundRobinZeroIsTopDown() {
		assertThat(SlotCheckOrder.forRequest(true, SLOTS, 0, 4)).containsExactly(0, 1, 2, 3);
	}
}
