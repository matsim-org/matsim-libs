package se.vti.atap.matsim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;

import se.vti.atap.matsim.ATAPConfigGroup.DistanceTransformation;
import se.vti.atap.matsim.ATAPConfigGroup.ReplannerIdentifierType;
import se.vti.atap.matsim.DistanceTestFixture.Spec;

/**
 * Property tests of the two distance-based selectors (approximate and exact
 * distance). The selectors maximize an objective Q by flipping one person at a
 * time until no flip improves Q. Q is re-implemented here directly from the
 * coefficient matrix, without the recursive updates of the production code.
 * <p>
 * Production code draws from an unseeded random number generator, so the tests
 * only check properties that hold for every random order, not exact results.
 */
class DistanceBasedReplannerSelectorTest {

	private static final double EPS = 1e-8;

	private static final int PERSON_CNT = 8;

	private static final int SEED_CNT = 25;

	// -------------------- ORACLE --------------------

	private static double g(Set<Id<Person>> replanners, Map<Id<Person>, Double> gaps) {
		return replanners.stream().mapToDouble(gaps::get).sum();
	}

	private static double d2(Set<Id<Person>> replanners, PopulationDistance distance) {
		double result = 0.0;
		for (Id<Person> i : replanners) {
			for (Id<Person> j : replanners) {
				result += distance.getACoefficient(i, j);
			}
		}
		return result;
	}

	private static Set<Id<Person>> flip(Set<Id<Person>> replanners, Id<Person> personId) {
		final Set<Id<Person>> result = new LinkedHashSet<>(replanners);
		if (!result.remove(personId)) {
			result.add(personId);
		}
		return result;
	}

	private static Set<Id<Person>> positiveGapPersons(Map<Id<Person>, Double> gaps) {
		final Set<Id<Person>> result = new LinkedHashSet<>();
		gaps.forEach((id, gap) -> {
			if (gap > 0.0) {
				result.add(id);
			}
		});
		return result;
	}

	/** Objective of the approximate-distance selector. */
	private static class ApproximateObjective {
		private final Map<Id<Person>, Double> gaps;
		private final PopulationDistance distance;
		private final DistanceTransformation transformation;
		private final double epsilon;
		private final double d2max;

		ApproximateObjective(Map<Id<Person>, Double> gaps, PopulationDistance distance,
				DistanceTransformation transformation, double targetRate) {
			this.gaps = gaps;
			this.distance = distance;
			this.transformation = transformation;
			this.epsilon = targetRate * gaps.values().stream().mapToDouble(x -> x).sum();
			this.d2max = d2(positiveGapPersons(gaps), distance);
		}

		double q(Set<Id<Person>> replanners) {
			final double d = Math.sqrt(Math.max(0.0, d2(replanners, this.distance)));
			final double dmax = Math.sqrt(Math.max(0.0, this.d2max));
			return (g(replanners, this.gaps) - this.epsilon)
					/ Math.max(EPS, this.transformation.transform(d, dmax));
		}
	}

	/** Objective of the exact-distance selector. */
	private static class ExactObjective {
		private final Map<Id<Person>, Double> gaps;
		private final PopulationDistance distance;
		private final DistanceTransformation transformation;
		private final double gamma;
		private final double dsumMax;

		ExactObjective(Map<Id<Person>, Double> gaps, PopulationDistance distance,
				DistanceTransformation transformation, double targetRate) {
			this.gaps = gaps;
			this.distance = distance;
			this.transformation = transformation;
			this.gamma = targetRate * gaps.values().stream().mapToDouble(x -> x).sum();
			this.dsumMax = Math.max(0.0, this.dsum(positiveGapPersons(gaps)));
		}

		/** Sum over all persons of the distance of the replanners without that person. */
		double dsum(Set<Id<Person>> replanners) {
			double result = 0.0;
			for (Id<Person> personId : this.gaps.keySet()) {
				final Set<Id<Person>> without = new LinkedHashSet<>(replanners);
				without.remove(personId);
				result += Math.sqrt(Math.max(EPS, d2(without, this.distance)));
			}
			return result;
		}

		double q(Set<Id<Person>> replanners) {
			return (g(replanners, this.gaps) - this.gamma)
					/ Math.max(EPS, this.transformation.transform(this.dsum(replanners), this.dsumMax));
		}
	}

	private static void assertNoImprovingFlip(String message, Set<Id<Person>> replanners,
			Map<Id<Person>, Double> gaps, java.util.function.ToDoubleFunction<Set<Id<Person>>> q) {
		final double current = q.applyAsDouble(replanners);
		for (Id<Person> personId : gaps.keySet()) {
			final double flipped = q.applyAsDouble(flip(replanners, personId));
			assertTrue(flipped <= current + 1e-9 * (1.0 + Math.abs(current)),
					message + ": flipping " + personId + " improves Q from " + current + " to " + flipped);
		}
	}

	// -------------------- TESTS --------------------

	private AbstractReplannerSelector newSelector(DistanceTestFixture f, ReplannerIdentifierType type) {
		return this.newSelector(f, type, 2);
	}

	private AbstractReplannerSelector newSelector(DistanceTestFixture f, ReplannerIdentifierType type, int threadCnt) {
		f.atapConfig.setReplannerIdentifier(type);
		f.atapConfig.setCheckDistance(true); // makes the approximate selector verify its recursions
		return AbstractReplannerSelector.newReplannerSelector(f.atapConfig, threadCnt);
	}

	/** Runs the first (replan-everyone) call, then the interesting second call. */
	private Set<Id<Person>> select(AbstractReplannerSelector selector, PopulationDistance distance,
			Map<Id<Person>, Double> gaps, int iteration) {
		selector.setDistanceToReplannedPopulation(distance);
		selector.selectReplanners(gaps, 0);
		return selector.selectReplanners(gaps, iteration);
	}

	@Test
	void firstCallReplansEveryoneForDistanceBasedSelectors() {
		for (ReplannerIdentifierType type : List.of(ReplannerIdentifierType.ATAP_APPROXIMATE_DISTANCE,
				ReplannerIdentifierType.ATAP_EXACT_DISTANCE)) {
			final DistanceTestFixture f = new DistanceTestFixture();
			final List<Spec> specs = f.randomSpecs(new Random(1), PERSON_CNT);
			final Map<Id<Person>, Double> gaps = f.randomGaps(new Random(1), specs);
			final AbstractReplannerSelector selector = this.newSelector(f, type);
			selector.setDistanceToReplannedPopulation(f.newDistance(specs));
			assertEquals(gaps.keySet(), selector.selectReplanners(gaps, 0), type.toString());
			assertEquals(1.0, selector.getTargetReplanningRate(), 0.0);
		}
	}

	@Test
	void noPositiveGapMeansNoReplanner() {
		for (ReplannerIdentifierType type : List.of(ReplannerIdentifierType.ATAP_APPROXIMATE_DISTANCE,
				ReplannerIdentifierType.ATAP_EXACT_DISTANCE)) {
			final DistanceTestFixture f = new DistanceTestFixture();
			final List<Spec> specs = f.randomSpecs(new Random(2), PERSON_CNT);
			final Map<Id<Person>, Double> gaps = new LinkedHashMap<>();
			specs.forEach(s -> gaps.put(s.id(), 0.0));
			final Set<Id<Person>> replanners = this.select(this.newSelector(f, type), f.newDistance(specs), gaps, 1);
			assertTrue(replanners.isEmpty(), type.toString());
		}
	}

	@Test
	void approximateSelectorEndsInLocalOptimumThatIsNoWorseThanTheStart() {
		for (int seed = 0; seed < SEED_CNT; seed++) {
			final DistanceTestFixture f = new DistanceTestFixture();
			final Random rnd = new Random(seed);
			final List<Spec> specs = f.randomSpecs(rnd, PERSON_CNT);
			final Map<Id<Person>, Double> gaps = f.randomGaps(rnd, specs);
			final PopulationDistance distance = f.newDistance(specs);

			final AbstractReplannerSelector selector = this.newSelector(f, ReplannerIdentifierType.ATAP_APPROXIMATE_DISTANCE);
			final int iteration = 1 + rnd.nextInt(10);
			final Set<Id<Person>> replanners = this.select(selector, distance, gaps, iteration);

			final ApproximateObjective objective = new ApproximateObjective(gaps, distance,
					f.atapConfig.newDistanceTransformation(), selector.getTargetReplanningRate());
			final String msg = "seed " + seed;
			assertTrue(gaps.keySet().containsAll(replanners), msg);
			assertNoImprovingFlip(msg, replanners, gaps, objective::q);
			final double start = objective.q(positiveGapPersons(gaps));
			final double end = objective.q(replanners);
			assertTrue(end >= start - 1e-9 * (1.0 + Math.abs(start)),
					msg + ": Q decreased from " + start + " to " + end);
		}
	}

	@Test
	void exactSelectorEndsInLocalOptimumThatIsNoWorseThanTheStart() {
		for (int seed = 0; seed < SEED_CNT; seed++) {
			final DistanceTestFixture f = new DistanceTestFixture();
			final Random rnd = new Random(seed);
			final List<Spec> specs = f.randomSpecs(rnd, PERSON_CNT);
			final Map<Id<Person>, Double> gaps = f.randomGaps(rnd, specs);
			final PopulationDistance distance = f.newDistance(specs);

			final AbstractReplannerSelector selector = this.newSelector(f, ReplannerIdentifierType.ATAP_EXACT_DISTANCE);
			final int iteration = 1 + rnd.nextInt(10);
			final Set<Id<Person>> replanners = this.select(selector, distance, gaps, iteration);

			final ExactObjective objective = new ExactObjective(gaps, distance,
					f.atapConfig.newDistanceTransformation(), selector.getTargetReplanningRate());
			final String msg = "seed " + seed;
			assertTrue(gaps.keySet().containsAll(replanners), msg);
			assertNoImprovingFlip(msg, replanners, gaps, objective::q);
			final double start = objective.q(positiveGapPersons(gaps));
			final double end = objective.q(replanners);
			assertTrue(end >= start - 1e-9 * (1.0 + Math.abs(start)),
					msg + ": Q decreased from " + start + " to " + end);
		}
	}

	/**
	 * The approximate selector distributes its work over a configurable number of
	 * threads, including more threads than persons. The local-optimum property must
	 * hold for every thread count.
	 */
	@Test
	void approximateSelectorWorksForAnyThreadCount() {
		for (int threadCnt : new int[] { 0, 1, 3, 8, 20 }) { // 0 is treated as 1
			for (int seed = 0; seed < 5; seed++) {
				final DistanceTestFixture f = new DistanceTestFixture();
				final Random rnd = new Random(seed);
				final List<Spec> specs = f.randomSpecs(rnd, PERSON_CNT);
				final Map<Id<Person>, Double> gaps = f.randomGaps(rnd, specs);
				final PopulationDistance distance = f.newDistance(specs);

				final AbstractReplannerSelector selector = this.newSelector(f,
						ReplannerIdentifierType.ATAP_APPROXIMATE_DISTANCE, threadCnt);
				final Set<Id<Person>> replanners = this.select(selector, distance, gaps, 1 + rnd.nextInt(10));

				final ApproximateObjective objective = new ApproximateObjective(gaps, distance,
						f.atapConfig.newDistanceTransformation(), selector.getTargetReplanningRate());
				assertNoImprovingFlip("threads " + threadCnt + ", seed " + seed, replanners, gaps, objective::q);
			}
		}
	}
}
