/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2023 by the members listed in the COPYING,        *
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

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.matsim.contrib.drt.optimizer.insertion.DrtInsertionSearchParams;

/**
 * @author steffenaxer
 */
public class RepeatedSelectiveInsertionSearchParams extends DrtInsertionSearchParams {
	public static final String SET_NAME = "RepeatedSelectiveInsertionSearch";

	@Parameter
	@Positive
	private int retryInsertion = 5;

	// For requests with stop candidates: spread the retries round robin over the best N slots (vehicle, pickup and
	// dropoff position) instead of checking the list top down, where the variants of one slot can use up the whole
	// budget. 0 = top down. No effect for requests without stop candidates.
	@Parameter
	@PositiveOrZero
	private int slotRoundRobin = 0;

	// For requests with stop candidates: after the first feasible insertion, check up to N further variants of its slot
	// and take the one with the lowest real cost. 0 = off. No effect for requests without stop candidates.
	@Parameter
	@PositiveOrZero
	private int refineVariants = 0;

	public RepeatedSelectiveInsertionSearchParams() {
		super(SET_NAME);
	}

	@PositiveOrZero
	public int getSlotRoundRobin() {
		return slotRoundRobin;
	}

	public void setSlotRoundRobin(@PositiveOrZero int slotRoundRobin) {
		this.slotRoundRobin = slotRoundRobin;
	}

	@PositiveOrZero
	public int getRefineVariants() {
		return refineVariants;
	}

	public void setRefineVariants(@PositiveOrZero int refineVariants) {
		this.refineVariants = refineVariants;
	}

	@Positive
	public int getRetryInsertion() {
		return retryInsertion;
	}

	public void setRetryInsertion(@Positive int retryInsertion) {
		this.retryInsertion = retryInsertion;
	}
}
