package se.vti.atap.matsim;

import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;

import se.vti.atap.matsim.ATAPConfigGroup.ReplannerIdentifierType;

/**
 * On-demand benchmark of the population distance and the distance based
 * replanner selectors, current implementation against the legacy one (copies of
 * the original classes). Not named {@code *Test}. Sizes can be set with system
 * properties {@code bench.persons}, {@code bench.exactPersons},
 * {@code bench.grid}, {@code bench.routeLinks}, {@code bench.threads}, e.g.
 *
 * <pre>
 * mvn -o -pl contribs/atap -am test -Dtest='PerformanceBenchmark#distanceAndApproximateSelector' -Dsurefire.failIfNoSpecifiedTests=false -DargLine="-Dbench.persons=20000"
 * </pre>
 */
class PerformanceBenchmark {

	private static int prop(String name, int defaultValue) {
		return Integer.getInteger(name, defaultValue);
	}

	private static <T> T timed(String label, Supplier<T> action) {
		final long start = System.nanoTime();
		final T result = action.get();
		System.out.printf(Locale.ROOT, "BENCH %-52s %10.2f s%n", label, (System.nanoTime() - start) * 1e-9);
		return result;
	}

	private SyntheticDistanceInstance instance(int personCnt) {
		return new SyntheticDistanceInstance(42, prop("bench.grid", 40), personCnt, prop("bench.routeLinks", 40), 0.5,
				prop("bench.threads", Runtime.getRuntime().availableProcessors()));
	}

	@Test
	void distanceAndApproximateSelector() {
		final int n = prop("bench.persons", 20000);
		final SyntheticDistanceInstance inst = this.instance(n);
		System.out.println("BENCH persons=" + n + ", links=" + inst.scenario.getNetwork().getLinks().size()
				+ ", threads=" + inst.config.global().getNumberOfThreads());
		inst.atapConfig.setReplannerIdentifier(ReplannerIdentifierType.ATAP_APPROXIMATE_DISTANCE);

		for (int run = 0; run < 2; run++) { // second run is warmed up
			final PopulationDistance distance = timed("distance (run " + run + ")", () -> new PopulationDistance(
					inst.oldPlans(), inst.newPlans(), inst.scenario, inst.mode2travelTime));
			final AbstractReplannerSelector selector = AbstractReplannerSelector.newReplannerSelector(inst.atapConfig);
			selector.setDistanceToReplannedPopulation(distance);
			selector.selectReplanners(inst.gaps, 0);
			final Set<Id<Person>> replanners = timed("approximate selector (run " + run + ")",
					() -> selector.selectReplanners(inst.gaps, 3));
			System.out.println("BENCH   replanners: " + replanners.size());
		}
	}

	@Test
	void exactSelector() {
		final int n = prop("bench.exactPersons", 3000);
		final SyntheticDistanceInstance inst = this.instance(n);
		inst.atapConfig.setReplannerIdentifier(ReplannerIdentifierType.ATAP_EXACT_DISTANCE);
		final PopulationDistance distance = new PopulationDistance(inst.oldPlans(), inst.newPlans(), inst.scenario,
				inst.mode2travelTime);
		final AbstractReplannerSelector selector = AbstractReplannerSelector.newReplannerSelector(inst.atapConfig);
		selector.setDistanceToReplannedPopulation(distance);
		selector.selectReplanners(inst.gaps, 0);
		final Set<Id<Person>> replanners = timed("exact selector, persons=" + n,
				() -> selector.selectReplanners(inst.gaps, 3));
		System.out.println("BENCH   replanners: " + replanners.size());
	}

	// -------------------- LEGACY --------------------

	@Test
	void legacyDistanceAndApproximateSelector() {
		final int n = prop("bench.persons", 20000);
		final SyntheticDistanceInstance inst = this.instance(n);
		for (int run = 0; run < 2; run++) {
			final LegacyPopulationDistance distance = timed("LEGACY distance (run " + run + ")",
					() -> new LegacyPopulationDistance(inst.oldPlans(), inst.newPlans(), inst.scenario,
							inst.mode2travelTime));
			final LegacyUpperBoundReplannerSelector selector = new LegacyUpperBoundReplannerSelector(inst.atapConfig,
					inst.config.global().getNumberOfThreads());
			selector.setLegacyDistance(distance);
			selector.selectReplanners(inst.gaps, 0);
			final Set<Id<Person>> replanners = timed("LEGACY approximate selector (run " + run + ")",
					() -> selector.selectReplanners(inst.gaps, 3));
			System.out.println("BENCH   replanners: " + replanners.size());
		}
	}

	@Test
	void legacyExactSelector() {
		final int n = prop("bench.exactPersons", 3000);
		final SyntheticDistanceInstance inst = this.instance(n);
		final LegacyPopulationDistance distance = new LegacyPopulationDistance(inst.oldPlans(), inst.newPlans(),
				inst.scenario, inst.mode2travelTime);
		final LegacyAtomicUpperBoundReplannerSelector selector = new LegacyAtomicUpperBoundReplannerSelector(
				inst.atapConfig.newIterationToTargetReplanningRate(), inst.atapConfig.newDistanceTransformation());
		selector.setLegacyDistance(distance);
		selector.selectReplanners(inst.gaps, 0);
		final Set<Id<Person>> replanners = timed("LEGACY exact selector, persons=" + n,
				() -> selector.selectReplanners(inst.gaps, 3));
		System.out.println("BENCH   replanners: " + replanners.size());
	}
}
