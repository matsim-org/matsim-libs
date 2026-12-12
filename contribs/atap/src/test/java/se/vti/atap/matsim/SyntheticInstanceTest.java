package se.vti.atap.matsim;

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
 * Checks the local-optimum property of the selectors.
 */
class SyntheticInstanceTest {

	private static final double TOL = 1e-9;

	private static SyntheticDistanceInstance instance(int personCnt, int threadCnt) {
		// A small grid with long routes, so that many persons overlap in space and time.
		return new SyntheticDistanceInstance(7, 8, personCnt, 14, 0.6, threadCnt);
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
