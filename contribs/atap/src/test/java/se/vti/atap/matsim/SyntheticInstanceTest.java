package se.vti.atap.matsim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;

import se.vti.atap.matsim.ATAPConfigGroup.ReplannerIdentifierType;
import se.vti.atap.matsim.DistanceBasedReplannerSelectorTest.ApproximateObjective;
import se.vti.atap.matsim.DistanceBasedReplannerSelectorTest.ExactObjective;

/**
 * Compares the distance against the legacy implementation (a copy of the
 * original one) on a larger synthetic instance, and checks the local-optimum
 * property of the selectors there.
 */
class SyntheticInstanceTest {

	private static final double TOL = 1e-9;

	private static SyntheticDistanceInstance instance(int personCnt, int threadCnt) {
		// A small grid with long routes, so that many persons overlap in space and time.
		return new SyntheticDistanceInstance(7, 8, personCnt, 14, 0.6, threadCnt);
	}

	/**
	 * The legacy coefficients are not symmetric, the new ones are the symmetrized
	 * legacy ones. Persons with identical plans have exactly zero symmetrized
	 * coefficients.
	 */
	private void assertSameCoefficients(SyntheticDistanceInstance inst, String message) {
		final LegacyPopulationDistance legacy = new LegacyPopulationDistance(inst.oldPlans(), inst.newPlans(),
				inst.scenario, inst.mode2travelTime);
		final PopulationDistance distance = new PopulationDistance(inst.oldPlans(), inst.newPlans(), inst.scenario,
				inst.mode2travelTime);
		int nonZeroCnt = 0;
		for (Id<Person> i : inst.gaps.keySet()) {
			for (Id<Person> j : inst.gaps.keySet()) {
				final double expected = 0.5 * (legacy.getACoefficient(i, j) + legacy.getACoefficient(j, i));
				final double actual = distance.getACoefficient(i, j);
				assertEquals(expected, actual, TOL * (1.0 + Math.abs(expected)), message + ", " + i + ", " + j);
				if (expected != 0.0) {
					nonZeroCnt++;
				}
			}
		}
		assertTrue(nonZeroCnt > 1000, "test instance is too sparse to be meaningful: " + nonZeroCnt);
	}

	@Test
	void distanceMatchesLegacyImplementation() {
		this.assertSameCoefficients(instance(300, 1), "1 thread");
		this.assertSameCoefficients(instance(300, 6), "6 threads");
	}

	/** The time window that prunes pairs must agree with the plain threshold test. */
	@Test
	void distanceMatchesLegacyImplementationForOtherKernelThresholds() {
		for (double threshold : new double[] { 0.0, 0.2, 0.9, 1.0, 1.5 }) {
			final SyntheticDistanceInstance inst = instance(150, 3);
			inst.atapConfig.setKernelThreshold(threshold);
			this.assertSameCoefficientsAllowingSparse(inst, "threshold " + threshold);
		}
	}

	private void assertSameCoefficientsAllowingSparse(SyntheticDistanceInstance inst, String message) {
		final LegacyPopulationDistance legacy = new LegacyPopulationDistance(inst.oldPlans(), inst.newPlans(),
				inst.scenario, inst.mode2travelTime);
		final PopulationDistance distance = new PopulationDistance(inst.oldPlans(), inst.newPlans(), inst.scenario,
				inst.mode2travelTime);
		for (Id<Person> i : inst.gaps.keySet()) {
			for (Id<Person> j : inst.gaps.keySet()) {
				final double expected = 0.5 * (legacy.getACoefficient(i, j) + legacy.getACoefficient(j, i));
				assertEquals(expected, distance.getACoefficient(i, j), TOL * (1.0 + Math.abs(expected)),
						message + ", " + i + ", " + j);
			}
		}
	}

	@Test
	void selectorsEndInLocalOptimaOnLargerInstance() {
		for (int seed = 0; seed < 3; seed++) {
			final SyntheticDistanceInstance inst = new SyntheticDistanceInstance(seed, 8, 60, 14, 0.7, 2);
			inst.atapConfig.setCheckDistance(true); // the selectors verify their recursions
			final PopulationDistance distance = new PopulationDistance(inst.oldPlans(), inst.newPlans(), inst.scenario,
					inst.mode2travelTime);
			final Map<Id<Person>, Double> gaps = inst.gaps;

			for (ReplannerIdentifierType type : List.of(ReplannerIdentifierType.ATAP_APPROXIMATE_DISTANCE,
					ReplannerIdentifierType.ATAP_EXACT_DISTANCE)) {
				inst.atapConfig.setReplannerIdentifier(type);
				final AbstractReplannerSelector selector = AbstractReplannerSelector
						.newReplannerSelector(inst.atapConfig);
				selector.setDistanceToReplannedPopulation(distance);
				selector.selectReplanners(gaps, 0);
				final Set<Id<Person>> replanners = selector.selectReplanners(gaps, 4);

				final String msg = type + ", seed " + seed;
				assertTrue(gaps.keySet().containsAll(replanners), msg);
				if (type == ReplannerIdentifierType.ATAP_APPROXIMATE_DISTANCE) {
					final ApproximateObjective objective = new ApproximateObjective(gaps, distance,
							inst.atapConfig.newDistanceTransformation(), selector.getTargetReplanningRate());
					DistanceBasedReplannerSelectorTest.assertNoImprovingFlip(msg, replanners, gaps, objective::q);
				} else {
					final ExactObjective objective = new ExactObjective(gaps, distance,
							inst.atapConfig.newDistanceTransformation(), selector.getTargetReplanningRate());
					DistanceBasedReplannerSelectorTest.assertNoImprovingFlip(msg, replanners, gaps, objective::q);
				}
			}
		}
	}
}
