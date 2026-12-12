/**
 * se.vti.atap
 * 
 * Copyright (C) 2025 by Gunnar Flötteröd (VTI, LiU).
 * 
 * VTI = Swedish National Road and Transport Institute
 * LiU = Linköping University, Sweden
 * 
 * This program is free software: you can redistribute it and/or modify it under the terms
 * of the GNU General Public License as published by the Free Software Foundation, either 
 * version 3 of the License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License along with this program.
 * If not, see <https://www.gnu.org/licenses/>. See also COPYING and WARRANTY file.
 */
package se.vti.atap.matsim;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;

/**
 * Array based view that the distance based replanner selectors work on: the
 * persons with a gap in a fixed (local) order, their position in the
 * {@link PopulationDistance}, and the sparse distance rows mapped to local
 * indices.
 */
class DistanceSelectionData {

	final PopulationDistance distance;

	final int personCnt;

	/** Local index to person id, in the iteration order of the gap map. */
	final List<Id<Person>> personIds;

	final double[] gap;

	/** Local index to index in the distance, or -1 if the distance does not know the person. */
	final int[] distanceIndex;

	/** Index in the distance to local index, or -1 if the person has no gap. */
	private final int[] localIndex;

	DistanceSelectionData(final PopulationDistance distance, final Map<Id<Person>, Double> personId2gap) {
		this.distance = distance;
		this.personCnt = personId2gap.size();
		this.personIds = new ArrayList<>(personId2gap.keySet());
		this.gap = new double[this.personCnt];
		this.distanceIndex = new int[this.personCnt];
		this.localIndex = new int[distance.getPersonCount()];
		Arrays.fill(this.localIndex, -1);
		for (int i = 0; i < this.personCnt; i++) {
			final Id<Person> personId = this.personIds.get(i);
			this.gap[i] = personId2gap.get(personId);
			this.distanceIndex[i] = distance.indexOf(personId);
			if (this.distanceIndex[i] >= 0) {
				this.localIndex[this.distanceIndex[i]] = i;
			}
		}
	}

	/** A_ii of the (local) person. */
	double diagonal(final int person) {
		return this.distanceIndex[person] < 0 ? 0.0 : this.distance.getDiagonal(this.distanceIndex[person]);
	}

	/**
	 * Adds {@code factor * S_person,j} to {@code target[j]} for all persons j with
	 * a nonzero coefficient, where S = A + A^T.
	 */
	void addRow(final int person, final double factor, final double[] target) {
		if (this.distanceIndex[person] < 0) {
			return;
		}
		final int row = this.distanceIndex[person];
		final int[] rowStarts = this.distance.getRowStarts();
		final int[] columns = this.distance.getColumns();
		final double[] values = this.distance.getSymmetricValues();
		for (int k = rowStarts[row]; k < rowStarts[row + 1]; k++) {
			final int j = this.localIndex[columns[k]];
			if (j >= 0) {
				target[j] += factor * values[k];
			}
		}
	}

	/** b_i = sum over the replanners r of S_ir. */
	double[] newBParameters(final boolean[] isReplanner) {
		final double[] b = new double[this.personCnt];
		for (int r = 0; r < this.personCnt; r++) {
			if (isReplanner[r]) {
				this.addRow(r, 1.0, b);
			}
		}
		return b;
	}

	int[] newIdentityOrder() {
		final int[] order = new int[this.personCnt];
		for (int i = 0; i < order.length; i++) {
			order[i] = i;
		}
		return order;
	}

	/** Random order of the local indices. */
	int[] newShuffledOrder(final Random random) {
		final int[] order = this.newIdentityOrder();
		for (int i = order.length - 1; i > 0; i--) {
			final int j = random.nextInt(i + 1);
			final int tmp = order[i];
			order[i] = order[j];
			order[j] = tmp;
		}
		return order;
	}
}
