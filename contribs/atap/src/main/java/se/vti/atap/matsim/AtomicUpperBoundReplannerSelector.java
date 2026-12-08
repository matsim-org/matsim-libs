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

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.gbl.MatsimRandom;

import se.vti.utils.misc.fileio.Hacks;

/**
 * Local search for the set R of replanners that maximizes (G - gamma) /
 * transform(Dsum), with G the gap of the replanners and Dsum the sum over all
 * persons p of the distance D_p between the replanned population without p's
 * own change and with it.
 * <p>
 * With b_i the sum of S_ij over the replanners j, a_ii the self coefficient and
 * D2 = 0.5 sum_{r in R} b_r, the squared distance "without self" is
 * D2 for every non-replanner and D2 + a_pp - b_p for a replanner p. A switch of
 * person s therefore changes the distance sum by the same amount for all
 * non-replanners, which is evaluated once, plus one term per replanner. The
 * evaluation of a candidate thus costs O(|R|), and applying a switch costs
 * O(number of persons overlapping with the switcher).
 */
class AtomicUpperBoundReplannerSelector extends AbstractReplannerSelector {

	// -------------------- CONSTANTS --------------------

	private final double eps = 1e-8;

	private final boolean checkDistance;

	private final boolean logReplanningProcess = true;

	private final ATAPConfigGroup.DistanceTransformation distanceTransformation;

	// -------------------- MEMBERS --------------------

	private PopulationDistance populationDistance = null;

	// -------------------- CONSTRUCTION --------------------

	AtomicUpperBoundReplannerSelector(final ATAPConfigGroup greedoConfig) {
		super(greedoConfig.newIterationToTargetReplanningRate());
		this.distanceTransformation = greedoConfig.newDistanceTransformation();
		this.checkDistance = greedoConfig.getCheckDistance();
	}

	// -------------------- INTERNALS --------------------

	private double _Q(final double _G, final double _Dsum, final double gamma, final double _DsumMax) {
		final double transformedD = this.distanceTransformation.transform(_Dsum, _DsumMax);
		return (_G - gamma) / Math.max(this.eps, transformedD);
	}

	private double sqrt(final double d2) {
		return Math.sqrt(Math.max(this.eps, d2));
	}

	/** The replanners as an indexed list, for iteration and for removal in constant time. */
	private static class ReplannerSet {
		final int[] members;
		final int[] position;
		int size = 0;

		ReplannerSet(final int personCnt) {
			this.members = new int[personCnt];
			this.position = new int[personCnt];
			java.util.Arrays.fill(this.position, -1);
		}

		boolean contains(final int person) {
			return this.position[person] >= 0;
		}

		void add(final int person) {
			this.position[person] = this.size;
			this.members[this.size++] = person;
		}

		void remove(final int person) {
			final int pos = this.position[person];
			final int last = this.members[--this.size];
			this.members[pos] = last;
			this.position[last] = pos;
			this.position[person] = -1;
		}
	}

	/** Sum over all persons of the distance without self. */
	private double computeDsum(final int personCnt, final ReplannerSet replanners, final double[] b,
			final double[] a, final double _D2) {
		double result = (personCnt - replanners.size) * this.sqrt(_D2);
		for (int k = 0; k < replanners.size; k++) {
			final int p = replanners.members[k];
			result += this.sqrt(_D2 + a[p] - b[p]);
		}
		return result;
	}

	private double computeD2(final ReplannerSet replanners, final double[] b) {
		double result = 0.0;
		for (int k = 0; k < replanners.size; k++) {
			result += b[replanners.members[k]];
		}
		return 0.5 * result;
	}

	/**
	 * The change of the distance sum when the candidate is added to (or removed
	 * from) the replanners. {@code rowOfCandidate} holds S_candidate,p for all p.
	 */
	private double computeDsumChange(final int candidate, final boolean adding, final ReplannerSet replanners,
			final double[] b, final double[] a, final double _D2, final double[] rowOfCandidate) {

		final double base = (adding ? +b[candidate] : -b[candidate]) + a[candidate];

		// All non-replanners (but the candidate) share the same D2 without self.
		final int nonReplannerCnt = b.length - replanners.size - (adding ? 1 : 0);
		double result = nonReplannerCnt * (this.sqrt(_D2 + base) - this.sqrt(_D2));

		for (int k = 0; k < replanners.size; k++) {
			final int p = replanners.members[k];
			if (p != candidate) {
				final double d2WithoutSelf = _D2 + a[p] - b[p];
				final double cross = rowOfCandidate[p];
				result += this.sqrt(d2WithoutSelf + (adding ? base - cross : base + cross)) - this.sqrt(d2WithoutSelf);
			}
		}
		return result;
	}

	// --------------- OVERRIDING OF AbstractReplannerSelector ---------------

	@Override
	void setDistanceToReplannedPopulation(final PopulationDistance populationDistance) {
		this.populationDistance = populationDistance;
	}

	@Override
	Set<Id<Person>> selectReplannersHook(Map<Id<Person>, Double> personId2gap) {

		/*
		 * (1) Initialize.
		 */

		final DistanceSelectionData data = new DistanceSelectionData(this.populationDistance, personId2gap);
		final int n = data.personCnt;

		// Start with a maximum amount of replanning gap.
		final ReplannerSet replanners = new ReplannerSet(n);
		final boolean[] isReplanner = new boolean[n];
		for (int i = 0; i < n; i++) {
			if (data.gap[i] > 0.0) {
				isReplanner[i] = true;
				replanners.add(i);
			}
		}
		if (replanners.size == 0) {
			return Collections.emptySet();
		}

		final double[] b = data.newBParameters(isReplanner);
		final double[] a = new double[n];
		for (int i = 0; i < n; i++) {
			a[i] = data.diagonal(i);
		}

		final String logFile = "exact-replanning.log";
		if (this.logReplanningProcess) {
			Hacks.append2file(logFile, "strictly positive gaps: "
					+ ((double) personId2gap.size()) / ((double) personId2gap.size()) + "\n");
			Hacks.append2file(logFile, "G(lambda)\tDSum(lambda)\tQ(lambda)\n");
		}

		double _Gall = 0.0;
		double _G = 0.0;
		for (int i = 0; i < n; i++) {
			_Gall += data.gap[i];
			if (isReplanner[i]) {
				_G += data.gap[i];
			}
		}
		double _D2 = this.computeD2(replanners, b);
		double _Dsum = this.computeDsum(n, replanners, b, a, _D2);
		final double _DsumMax = Math.max(0.0, _Dsum);

		final double[] rowOfCandidate = new double[n]; // scratch space, kept at zero between uses

		/*
		 * (2) Repeatedly switch (non)replanners.
		 */

		boolean switched = true;

		while (switched) {

			if (this.logReplanningProcess) {
				Hacks.append2file(logFile, _G + "\t" + Math.sqrt(_Dsum) + "\t"
						+ this._Q(_G, _Dsum, this.getTargetReplanningRate() * _Gall, _DsumMax) + "\n");
			}

			switched = false;
			final int[] order = data.newShuffledOrder(MatsimRandom.getRandom());

			for (int candidate : order) {

				final double candidateGap = data.gap[candidate];
				final boolean adding = !replanners.contains(candidate);

				final double deltaG = adding ? +candidateGap : -candidateGap;
				data.addRow(candidate, 1.0, rowOfCandidate);
				final double deltaDsum = this.computeDsumChange(candidate, adding, replanners, b, a, _D2,
						rowOfCandidate);
				data.addRow(candidate, -1.0, rowOfCandidate); // restores the zeros exactly

				// attention, now we maximize

				final double oldQ = this._Q(_G, _Dsum, this.getTargetReplanningRate() * _Gall, _DsumMax);
				final double newQ = this._Q(_G + deltaG, _Dsum + deltaDsum, this.getTargetReplanningRate() * _Gall,
						_DsumMax);

				if (newQ > oldQ) { // TODO robustify
					_G = Math.max(0.0, _G + deltaG);
					_Dsum = Math.max(0.0, _Dsum + deltaDsum);

					// D2 changes by +/-b + a (b before the switch).
					_D2 += (adding ? +b[candidate] : -b[candidate]) + a[candidate];
					if (adding) {
						replanners.add(candidate);
					} else {
						replanners.remove(candidate);
					}
					data.addRow(candidate, adding ? +1.0 : -1.0, b);
					switched = true;

					if (this.checkDistance) {
						double _Gchecked = 0.0;
						for (int k = 0; k < replanners.size; k++) {
							_Gchecked += data.gap[replanners.members[k]];
						}
						final double _DsumChecked = this.computeDsum(n, replanners, b, a, this.computeD2(replanners, b));
						final boolean gErr = Math.abs(_Gchecked - _G) > 1e-4;
						final boolean d2Err = Math.abs(_DsumChecked - _Dsum) > 1e-4;
						if (gErr || d2Err) {
							String msg = "";
							if (gErr) {
								msg += "\nrecursive _G = " + _G + ", but checked _G = " + _Gchecked;
							}
							if (d2Err) {
								msg += "\nrecursive _Daum = " + _Dsum + ", but checked _Dsum = " + _DsumChecked;
							}
							throw new RuntimeException(msg);
						}
					}
				}
			}

			// Remove the drift of the recursively updated D2.
			_D2 = this.computeD2(replanners, b);
		}

		final Set<Id<Person>> replannerIds = new LinkedHashSet<>();
		for (int k = 0; k < replanners.size; k++) {
			replannerIds.add(data.personIds.get(replanners.members[k]));
		}
		return replannerIds;
	}
}
