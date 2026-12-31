package se.vti.atap.matsim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;

import se.vti.atap.matsim.DistanceTestFixture.Spec;

/**
 * Tests the matrix of coefficients a_ij of the squared distance
 * D^2(x) = sum_ij x_i x_j a_ij between the old and the new population.
 */
class PopulationDistanceTest {

	private static final double TOL = 1e-12;

	/**
	 * Identical old and new plans mean no change in flows and hence no distance.
	 */
	@Test
	void identicalPlansHaveZeroDistance() {
		final DistanceTestFixture f = new DistanceTestFixture();
		final List<Spec> specs = List.of(new Spec("p0", f.A, 0.0, f.A, 0.0), new Spec("p1", f.B, 100.0, f.B, 100.0));
		final PopulationDistance distance = f.newDistance(specs);
		for (Spec s1 : specs) {
			for (Spec s2 : specs) {
				assertEquals(0.0, distance.getACoefficient(s1.id(), s2.id()), TOL);
			}
		}
	}

	/**
	 * One person switches from link a to link b, everything else being equal.
	 * Shared links (start, end) cancel. What remains is the self-overlap of the
	 * old plan on a and of the new plan on b: a_00 = w_a + w_b.
	 */
	@Test
	void singleRouteSwitchGivesSumOfLinkWeights() {
		final DistanceTestFixture f = new DistanceTestFixture();
		final Spec spec = new Spec("p0", f.A, 0.0, f.B, 0.0);
		final PopulationDistance distance = f.newDistance(List.of(spec));
		assertEquals(f.linkWeight(f.A) + f.linkWeight(f.B), distance.getACoefficient(spec.id(), spec.id()), TOL);
	}

	/**
	 * Two persons with identical departure times and identical switches from a to
	 * b move in perfect unison, so all four coefficients are w_a + w_b and
	 * D^2({both}) = 4 (w_a + w_b).
	 */
	@Test
	void simultaneousIdenticalSwitchesAreFullyCorrelated() {
		final DistanceTestFixture f = new DistanceTestFixture();
		final List<Spec> specs = List.of(new Spec("p0", f.A, 0.0, f.B, 0.0), new Spec("p1", f.A, 0.0, f.B, 0.0));
		final PopulationDistance distance = f.newDistance(specs);
		final double expected = f.linkWeight(f.A) + f.linkWeight(f.B);
		for (Spec s1 : specs) {
			for (Spec s2 : specs) {
				assertEquals(expected, distance.getACoefficient(s1.id(), s2.id()), TOL);
			}
		}
	}

	/**
	 * With a time shift of one kernel half-time between two otherwise identical
	 * switchers, the cross coefficients are damped by the kernel value there.
	 */
	@Test
	void timeShiftDampsCrossCoefficientsByKernel() {
		final DistanceTestFixture f = new DistanceTestFixture();
		final double shift_s = f.atapConfig.getKernelHalftime_s();
		final Spec p0 = new Spec("p0", f.A, 0.0, f.B, 0.0);
		final Spec p1 = new Spec("p1", f.A, shift_s, f.B, shift_s);
		final PopulationDistance distance = f.newDistance(List.of(p0, p1));

		final double self = f.linkWeight(f.A) + f.linkWeight(f.B);
		final double cross = f.kernel(shift_s) * self;
		assertEquals(self, distance.getACoefficient(p0.id(), p0.id()), TOL);
		assertEquals(self, distance.getACoefficient(p1.id(), p1.id()), TOL);
		assertEquals(cross, distance.getACoefficient(p0.id(), p1.id()), TOL);
		assertEquals(cross, distance.getACoefficient(p1.id(), p0.id()), TOL);
	}

	/** Kernel values below the threshold are dropped, not just small. */
	@Test
	void farApartSwitchersDoNotInteract() {
		final DistanceTestFixture f = new DistanceTestFixture();
		final double shift_s = 5000.0;
		assertTrue(f.kernel(shift_s) < f.atapConfig.getKernelThreshold());
		final Spec p0 = new Spec("p0", f.A, 0.0, f.B, 0.0);
		final Spec p1 = new Spec("p1", f.A, shift_s, f.B, shift_s);
		final PopulationDistance distance = f.newDistance(List.of(p0, p1));
		assertEquals(0.0, distance.getACoefficient(p0.id(), p1.id()), 0.0);
		assertEquals(0.0, distance.getACoefficient(p1.id(), p0.id()), 0.0);
	}

	/** Unknown persons yield a zero coefficient instead of an exception. */
	@Test
	void unknownPersonYieldsZero() {
		final DistanceTestFixture f = new DistanceTestFixture();
		final Spec p0 = new Spec("p0", f.A, 0.0, f.B, 0.0);
		final PopulationDistance distance = f.newDistance(List.of(p0));
		assertEquals(0.0, distance.getACoefficient(Id.createPersonId("nobody"), p0.id()), 0.0);
	}

	/**
	 * Compares the parallel, link-bucketed implementation against a naive
	 * person-by-person evaluation of the definition on random instances.
	 */
	@Test
	void matchesNaiveImplementationOnRandomInstances() {
		for (int seed = 0; seed < 20; seed++) {
			final DistanceTestFixture f = new DistanceTestFixture();
			final List<Spec> specs = f.randomSpecs(new Random(seed), 8);
			final PopulationDistance distance = f.newDistance(specs);
			for (Spec s1 : specs) {
				for (Spec s2 : specs) {
					assertEquals(0.5 * (naiveA(f, s1, s2) + naiveA(f, s2, s1)), distance.getACoefficient(s1.id(), s2.id()), TOL,
							"seed " + seed + ", persons " + s1.personId + ", " + s2.personId);
				}
			}
		}
	}

	/** The squared distance of any set of switchers cannot be negative. */
	@Test
	void squaredDistanceIsNonNegativeForAllSubsets() {
		for (int seed = 0; seed < 10; seed++) {
			final DistanceTestFixture f = new DistanceTestFixture();
			final List<Spec> specs = f.randomSpecs(new Random(seed), 8);
			final PopulationDistance distance = f.newDistance(specs);
			for (int mask = 0; mask < (1 << specs.size()); mask++) {
				double d2 = 0.0;
				for (int i = 0; i < specs.size(); i++) {
					for (int j = 0; j < specs.size(); j++) {
						if (((mask >> i) & 1) == 1 && ((mask >> j) & 1) == 1) {
							d2 += distance.getACoefficient(specs.get(i).id(), specs.get(j).id());
						}
					}
				}
				assertTrue(d2 > -1e-9, "seed " + seed + ", subset " + mask + ", D^2 = " + d2);
			}
		}
	}

	/**
	 * The number of worker threads comes from the global config group. The result
	 * must not depend on it, up to floating-point summation order. Also covers more
	 * threads than links, and a non-positive count, which is treated as one.
	 */
	@Test
	void coefficientsDoNotDependOnThreadCount() {
		for (int seed = 0; seed < 5; seed++) {
			final List<Spec> specs = new DistanceTestFixture().randomSpecs(new Random(seed), 8);

			final DistanceTestFixture reference = new DistanceTestFixture();
			reference.config.global().setNumberOfThreads(1);
			final PopulationDistance single = reference.newDistance(specs);

			for (int threadCnt : new int[] { 0, 2, 3, 16 }) {
				final DistanceTestFixture f = new DistanceTestFixture();
				f.config.global().setNumberOfThreads(threadCnt);
				final PopulationDistance multi = f.newDistance(specs);
				for (Spec s1 : specs) {
					for (Spec s2 : specs) {
						assertEquals(single.getACoefficient(s1.id(), s2.id()), multi.getACoefficient(s1.id(), s2.id()),
								TOL, "seed " + seed + ", threads " + threadCnt);
					}
				}
			}
		}
	}

	/**
	 * With a fixed thread count the matrix is bitwise identical from run to run,
	 * independent of thread scheduling (tasks are assigned to threads statically).
	 */
	@Test
	void matrixIsBitwiseReproducibleForFixedThreadCount() {
		final SyntheticDistanceInstance inst = new SyntheticDistanceInstance(11, 6, 6000, 14, 0.6, 4);
		final PopulationDistance first = new PopulationDistance(inst.oldPlans(), inst.newPlans(), inst.scenario,
				inst.mode2travelTime);
		for (int run = 0; run < 5; run++) {
			final PopulationDistance again = new PopulationDistance(inst.oldPlans(), inst.newPlans(), inst.scenario,
					inst.mode2travelTime);
			org.junit.jupiter.api.Assertions.assertArrayEquals(first.getRowStarts(), again.getRowStarts());
			org.junit.jupiter.api.Assertions.assertArrayEquals(first.getColumns(), again.getColumns());
			org.junit.jupiter.api.Assertions.assertArrayEquals(first.getSymmetricValues(), again.getSymmetricValues());
		}
	}

	// -------------------- NAIVE ORACLE --------------------

	private record Entry(Id<Link> linkId, double time_s) {
	}

	private static List<Entry> entries(DistanceTestFixture f, Id<Link> middleLink, double departure_s) {
		final List<Entry> result = new ArrayList<>();
		double time_s = departure_s;
		for (Id<Link> linkId : List.of(f.S, middleLink, f.E)) {
			result.add(new Entry(linkId, time_s));
			time_s += DistanceTestFixture.TT_S;
		}
		return result;
	}

	private static double overlap(DistanceTestFixture f, List<Entry> entries1, List<Entry> entries2) {
		double result = 0.0;
		for (Entry e1 : entries1) {
			for (Entry e2 : entries2) {
				if (e1.linkId().equals(e2.linkId())) {
					final double kernel = f.kernel(e1.time_s() - e2.time_s());
					if (kernel >= f.atapConfig.getKernelThreshold()) {
						result += f.linkWeight(e1.linkId()) * kernel;
					}
				}
			}
		}
		return result;
	}

	private static double naiveA(DistanceTestFixture f, Spec s1, Spec s2) {
		final List<Entry> x1 = entries(f, s1.oldMiddleLink, s1.oldDeparture_s);
		final List<Entry> y1 = entries(f, s1.newMiddleLink, s1.newDeparture_s);
		final List<Entry> x2 = entries(f, s2.oldMiddleLink, s2.oldDeparture_s);
		final List<Entry> y2 = entries(f, s2.newMiddleLink, s2.newDeparture_s);
		return overlap(f, x1, x2) - 2.0 * overlap(f, x1, y2) + overlap(f, y1, y2);
	}
}
