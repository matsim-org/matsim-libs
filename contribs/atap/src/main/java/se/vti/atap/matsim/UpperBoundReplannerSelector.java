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
 * Local search for the set of replanners that maximizes (G - eta Gall) /
 * transform(D), with G the gap and D the (approximate, population level)
 * distance of the replanners.
 * <p>
 * Works on the sparse distance matrix: with b_i the sum of S_ij over all current
 * replanners j, switching one person i changes D^2 by +/-b_i + a_ii, and updates
 * b only for the (few) persons that overlap with i.
 */
class UpperBoundReplannerSelector extends AbstractReplannerSelector {

	// -------------------- CONSTANTS --------------------

	private final double eps = 1e-8;

	private final ATAPConfigGroup greedoConfig;

	private final boolean logReplanningProcess = true;

	private final ATAPConfigGroup.DistanceTransformation distanceTransformation;

	// -------------------- MEMBERS --------------------

	private PopulationDistance populationDistance = null;

	private Double initialGap = null;

	// -------------------- CONSTRUCTION --------------------

	UpperBoundReplannerSelector(final ATAPConfigGroup greedoConfig) {
		super(greedoConfig.newIterationToTargetReplanningRate());
		this.distanceTransformation = greedoConfig.newDistanceTransformation();
		this.greedoConfig = greedoConfig;
	}

	// -------------------- INTERNALS --------------------

	private double effectiveEta(final double currentGap) {
		return this.getTargetReplanningRate();
	}

	private double _Q(final double _G, final double _D2, final double epsilon, final double _D2max) {
		final double transformedD = this.distanceTransformation.transform(Math.sqrt(_D2), Math.sqrt(_D2max));
		return (_G - epsilon) / Math.max(this.eps, transformedD);
	}

	// --------------- OVERRIDING OF AbstractReplannerSelector ---------------

	@Override
	void setDistanceToReplannedPopulation(final PopulationDistance populationDistance) {
		this.populationDistance = populationDistance;
	}

	@Override
	Set<Id<Person>> selectReplannersHook(Map<Id<Person>, Double> personId2gap) {

		final DistanceSelectionData data = new DistanceSelectionData(this.populationDistance, personId2gap);
		final int n = data.personCnt;

		// Start with a maximum amount of replanning gap.
		final boolean[] isReplanner = new boolean[n];
		int replannerCnt = 0;
		for (int i = 0; i < n; i++) {
			if (data.gap[i] > 0.0) {
				isReplanner[i] = true;
				replannerCnt++;
			}
		}
		if (replannerCnt == 0) {
			return Collections.emptySet();
		}

		final double[] b = data.newBParameters(isReplanner);

		final String logFile = "exact-replanning.log";
		if (this.logReplanningProcess) {
			Hacks.append2file(logFile, "strictly positive gaps: "
					+ ((double) personId2gap.size()) / ((double) personId2gap.size()) + "\n");
			Hacks.append2file(logFile, "G(lambda)\tD(lambda)\tQ(lambda)\n");
		}

		double _Gall = 0.0;
		double _D2all = 0.0;
		double _G = 0.0;
		double _D2 = 0.0;
		for (int i = 0; i < n; i++) {
			_Gall += data.gap[i];
			_D2all += b[i];
			if (isReplanner[i]) {
				_G += data.gap[i];
				_D2 += b[i];
			}
		}
		_D2all *= 0.5;
		_D2 *= 0.5;
		final double _D2max = _D2;

		if (this.initialGap == null) {
			this.initialGap = _Gall;
		}

		boolean switched = true;

		while (switched) {

			if (this.logReplanningProcess) {
				Hacks.append2file(logFile, _G + "\t" + Math.sqrt(_D2) + "\t"
						+ this._Q(_G, _D2, this.effectiveEta(_Gall) * _Gall, _D2max) + "\n");
			}

			switched = false;
			final int[] order = this.greedoConfig.getShuffleBeforeReplannerSelection()
					? data.newShuffledOrder(MatsimRandom.getRandom())
					: data.newIdentityOrder();

			for (int candidate : order) {

				final double candidateGap = data.gap[candidate];
				final double a = data.diagonal(candidate);

				final double deltaG;
				final double deltaD2;
				if (isReplanner[candidate]) {
					deltaG = -candidateGap;
					deltaD2 = -b[candidate] + a;
				} else /* candidate is NOT a replanner */ {
					deltaG = +candidateGap;
					deltaD2 = +b[candidate] + a;
				}

				// attention, now we maximize

				final double oldQ = this._Q(_G, _D2, this.effectiveEta(_Gall) * _Gall, _D2max);
				final double newQ = this._Q(_G + deltaG, _D2 + deltaD2, this.effectiveEta(_Gall) * _Gall, _D2max);

				if (newQ > oldQ) { // TODO robustify
					_G = Math.max(0.0, _G + deltaG);
					_D2 = Math.max(0.0, _D2 + deltaD2);

					final double deltaSign = isReplanner[candidate] ? -1.0 : +1.0;
					isReplanner[candidate] = !isReplanner[candidate];
					data.addRow(candidate, deltaSign, b);

					switched = true;

					if (this.greedoConfig.getCheckDistance()) {
						double _Gchecked = 0.0;
						double _D2checked = 0.0;
						for (int i = 0; i < n; i++) {
							if (isReplanner[i]) {
								_Gchecked += data.gap[i];
								_D2checked += b[i];
							}
						}
						_D2checked *= 0.5;
						final boolean gErr = Math.abs(_Gchecked - _G) > 1e-4;
						final boolean d2ErrB = Math.abs(_D2checked - _D2) > 1e-4;
						if (gErr || d2ErrB) {
							String msg = "";
							if (gErr) {
								msg += "\nrecursive _G = " + _G + ", but checked _G = " + _Gchecked;
							}
							if (d2ErrB) {
								msg += "\nrecursive _D2 = " + _D2 + ", but checked _D2(B) = " + _D2checked;
							}
							throw new RuntimeException(msg);
						}
					}
				}
			}
		}

		if (this.logReplanningProcess) {
			Hacks.append2file(logFile, "homogeneity = " + (_Gall / Math.sqrt(_D2all)) / (_G / Math.sqrt(_D2)) + "\n");
			Hacks.append2file(logFile, "\n");
		}

		final Set<Id<Person>> replannerIds = new LinkedHashSet<>();
		for (int i = 0; i < n; i++) {
			if (isReplanner[i]) {
				replannerIds.add(data.personIds.get(i));
			}
		}
		return replannerIds;
	}
}
