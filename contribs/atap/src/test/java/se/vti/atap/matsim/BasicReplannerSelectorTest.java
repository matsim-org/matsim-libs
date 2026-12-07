package se.vti.atap.matsim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;

import se.vti.atap.matsim.ATAPConfigGroup.ReplannerIdentifierType;

/**
 * Tests the replanner selectors that do not depend on the population distance
 * (uniform, sorting, do-nothing) and the first-call behavior that all selectors
 * share.
 */
class BasicReplannerSelectorTest {

	private static Map<Id<Person>, Double> gaps(int personCnt) {
		final Map<Id<Person>, Double> gaps = new LinkedHashMap<>();
		for (int i = 0; i < personCnt; i++) {
			gaps.put(Id.createPersonId("p" + i), (double) i); // gap of person i is i
		}
		return gaps;
	}

	private static AbstractReplannerSelector selector(ReplannerIdentifierType type, double initialStepSizeFactor) {
		final ATAPConfigGroup config = new ATAPConfigGroup();
		config.setReplannerIdentifier(type);
		config.setInitialStepSizeFactor(initialStepSizeFactor);
		return AbstractReplannerSelector.newReplannerSelector(config, 1);
	}

	@Test
	void firstCallReplansEveryone() {
		for (ReplannerIdentifierType type : new ReplannerIdentifierType[] { ReplannerIdentifierType.UNIFORM,
				ReplannerIdentifierType.SORTING }) {
			final Map<Id<Person>, Double> gaps = gaps(10);
			final AbstractReplannerSelector selector = selector(type, 1.0);
			final Set<Id<Person>> replanners = selector.selectReplanners(gaps, 0);
			assertEquals(gaps.keySet(), replanners, type.toString());
			assertEquals(1.0, selector.getTargetReplanningRate(), 0.0);
			assertEquals(1.0, selector.getRealizedReplanningRate(), 0.0);
			assertEquals(4.5, selector.getMeanFilteredGap(), 1e-12);
			assertEquals(4.5, selector.getMeanReplannerFilteredGap(), 1e-12);
		}
	}

	@Test
	void uniformSelectsTargetShareOfPopulation() {
		final Map<Id<Person>, Double> gaps = gaps(10);
		final AbstractReplannerSelector selector = selector(ReplannerIdentifierType.UNIFORM, 1.0);
		selector.selectReplanners(gaps, 0);

		// Step size (1 + 3)^-0.5 = 0.5.
		final Set<Id<Person>> replanners = selector.selectReplanners(gaps, 3);
		assertEquals(0.5, selector.getTargetReplanningRate(), 1e-12);
		assertEquals(5, replanners.size());
		assertTrue(gaps.keySet().containsAll(replanners));
		assertEquals(0.5, selector.getRealizedReplanningRate(), 1e-12);
	}

	@Test
	void sortingSelectsLargestGaps() {
		final Map<Id<Person>, Double> gaps = gaps(10);
		final AbstractReplannerSelector selector = selector(ReplannerIdentifierType.SORTING, 1.0);
		selector.selectReplanners(gaps, 0);

		final Set<Id<Person>> replanners = selector.selectReplanners(gaps, 3);
		final Set<Id<Person>> expected = new LinkedHashSet<>();
		for (int i = 5; i < 10; i++) {
			expected.add(Id.createPersonId("p" + i));
		}
		assertEquals(expected, replanners);
		assertEquals(7.0, selector.getMeanReplannerFilteredGap(), 1e-12);
	}

	@Test
	void atLeastOnePersonReplansEvenForTinyStepSizes() {
		for (ReplannerIdentifierType type : new ReplannerIdentifierType[] { ReplannerIdentifierType.UNIFORM,
				ReplannerIdentifierType.SORTING }) {
			final Map<Id<Person>, Double> gaps = gaps(10);
			final AbstractReplannerSelector selector = selector(type, 1e-6);
			selector.selectReplanners(gaps, 0);
			assertEquals(1, selector.selectReplanners(gaps, 1).size(), type.toString());
		}
	}

	@Test
	void doNothingNeverReplans() {
		final Map<Id<Person>, Double> gaps = gaps(10);
		final AbstractReplannerSelector selector = selector(ReplannerIdentifierType.DO_NOTHING, 1.0);
		assertTrue(selector.selectReplanners(gaps, 0).isEmpty());
		assertTrue(selector.selectReplanners(gaps, 1).isEmpty());
	}
}
