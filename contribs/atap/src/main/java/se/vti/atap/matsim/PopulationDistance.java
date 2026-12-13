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
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.gbl.MatsimRandom;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.util.TravelTime;

/**
 * The (squared) distance between two populations of plans, as a sparse
 * symmetric person-by-person matrix.
 * <p>
 * With A_ij the overlap of the link-time kernels of the plan differences of
 * persons i and j, the squared distance of a set R of switching persons is
 * D^2(R) = sum_{i,j in R} A_ij. Only the symmetrized coefficients a_ij = (A_ij +
 * A_ji) / 2 matter for that, and only those are available. They are stored in
 * compressed sparse row format, indexed by person indices
 * ({@link #indexOf(Id)}), which is what the replanner selectors work on.
 * <p>
 * Efficiency: Per link, the entries (person, time) of the old and the new plans
 * are sorted by time, and only pairs of entries within the time window outside
 * of which the kernel falls below its threshold are looked at. Persons whose
 * old and new plans visit the same links at the same times are left out
 * altogether, because their plan difference is zero. Worker threads accumulate
 * into private primitive hash maps that are merged once at the end.
 */
class PopulationDistance {

	// -------------------- CONSTANTS --------------------

	private final double flowCapacityFactor;
	private final double kernelHalfTime_s;
	private final double kernelThreshold;

	/** Number of worker threads, taken from the global config group. */
	private final int threadCnt;

	// -------------------- MEMBERS --------------------

	private final Set<Id<Link>> consideredLinkIds;

	private final Map<Id<Person>, Integer> personId2index = new LinkedHashMap<>();
	private final List<Id<Person>> personIds = new ArrayList<>();

	/** Compressed sparse row storage of S = A + A^T, columns sorted per row. */
	private int[] rowStart;
	private int[] column;
	private double[] value;

	/** A_ii = S_ii / 2 */
	private double[] diagonal;

	// -------------------- CONSTRUCTION --------------------

	PopulationDistance(final PlansContainer pop1, final PlansContainer pop2, final Scenario scenario,
			final Map<String, ? extends TravelTime> mode2travelTime) {
		this.flowCapacityFactor = scenario.getConfig().qsim().getFlowCapFactor();
		this.threadCnt = Math.max(1, scenario.getConfig().global().getNumberOfThreads());
		final ATAPConfigGroup greedoConfig = ConfigUtils.addOrGetModule(scenario.getConfig(),
				ATAPConfigGroup.class);
		this.kernelHalfTime_s = greedoConfig.getKernelHalftime_s();
		this.kernelThreshold = greedoConfig.getKernelThreshold();

		this.consideredLinkIds = new LinkedHashSet<>(
				1 + (int) (greedoConfig.getLinkShareInDistance() * scenario.getNetwork().getLinks().size()));
		final List<Id<Link>> allLinkIds = new ArrayList<>(scenario.getNetwork().getLinks().keySet().stream().toList());
		Collections.shuffle(allLinkIds, MatsimRandom.getRandom());
		for (int i = 0; i < greedoConfig.getLinkShareInDistance() * scenario.getNetwork().getLinks().size(); i++) {
			this.consideredLinkIds.add(allLinkIds.get(i));
		}

		for (Id<Person> personId : pop1.getPersonIdView()) {
			this.addPerson(personId);
		}
		for (Id<Person> personId : pop2.getPersonIdView()) {
			this.addPerson(personId);
		}

		final Map<Link, LinkEntries> link2entries1 = new HashMap<>();
		final Map<Link, LinkEntries> link2entries2 = new HashMap<>();
		this.plans2linkEntries(pop1, pop2, scenario, mode2travelTime, link2entries1, link2entries2);
		link2entries1.values().forEach(LinkEntries::sortByTime);
		link2entries2.values().forEach(LinkEntries::sortByTime);

		final List<LongDoubleMap[]> partialResults = this.computeCoefficients(link2entries1, link2entries2);
		this.buildSparseMatrix(partialResults);
	}

	private void addPerson(final Id<Person> personId) {
		if (!this.personId2index.containsKey(personId)) {
			this.personId2index.put(personId, this.personIds.size());
			this.personIds.add(personId);
		}
	}

	// -------------------- LINK ENTRIES --------------------

	/** Growable, primitive (person index, time) pairs of one link. */
	private static class LinkEntries {

		int size = 0;
		int[] person = new int[8];
		double[] time_s = new double[8];

		void add(final int personIndex, final double time) {
			if (this.size == this.person.length) {
				this.person = Arrays.copyOf(this.person, 2 * this.size);
				this.time_s = Arrays.copyOf(this.time_s, 2 * this.size);
			}
			this.person[this.size] = personIndex;
			this.time_s[this.size] = time;
			this.size++;
		}

		void sortByTime() {
			quickSort(this.time_s, this.person, 0, this.size - 1);
		}

		/** Smallest index with time >= t, or size. */
		int lowerBound(final double t) {
			int lo = 0;
			int hi = this.size;
			while (lo < hi) {
				final int mid = (lo + hi) >>> 1;
				if (this.time_s[mid] < t) {
					lo = mid + 1;
				} else {
					hi = mid;
				}
			}
			return lo;
		}
	}

	private static void quickSort(final double[] key, final int[] payload, int lo, int hi) {
		while (hi - lo > 16) {
			final int mid = (lo + hi) >>> 1;
			// median of three as pivot
			final double a = key[lo];
			final double b = key[mid];
			final double c = key[hi];
			final double pivot = (a < b) ? ((b < c) ? b : ((a < c) ? c : a)) : ((a < c) ? a : ((b < c) ? c : b));
			int i = lo;
			int j = hi;
			while (i <= j) {
				while (key[i] < pivot) {
					i++;
				}
				while (key[j] > pivot) {
					j--;
				}
				if (i <= j) {
					final double tk = key[i];
					key[i] = key[j];
					key[j] = tk;
					final int tp = payload[i];
					payload[i] = payload[j];
					payload[j] = tp;
					i++;
					j--;
				}
			}
			// recurse into the smaller part, loop on the larger one
			if (j - lo < hi - i) {
				quickSort(key, payload, lo, j);
				lo = i;
			} else {
				quickSort(key, payload, i, hi);
				hi = j;
			}
		}
		for (int i = lo + 1; i <= hi; i++) {
			final double k = key[i];
			final int p = payload[i];
			int j = i - 1;
			while (j >= lo && key[j] > k) {
				key[j + 1] = key[j];
				payload[j + 1] = payload[j];
				j--;
			}
			key[j + 1] = k;
			payload[j + 1] = p;
		}
	}

	/** The links a person visits with the times of entering them. */
	private static class Trace {
		final List<Link> links = new ArrayList<>();
		double[] time_s = new double[16];

		void add(final Link link, final double time) {
			if (this.links.size() == this.time_s.length) {
				this.time_s = Arrays.copyOf(this.time_s, 2 * this.time_s.length);
			}
			this.time_s[this.links.size()] = time;
			this.links.add(link);
		}

		boolean sameAs(final Trace other) {
			final int n = this.links.size();
			if (n != other.links.size()) {
				return false;
			}
			for (int i = 0; i < n; i++) {
				if (this.links.get(i) != other.links.get(i) || this.time_s[i] != other.time_s[i]) {
					return false;
				}
			}
			return true;
		}
	}

	private int noNetworkRouteWarningCnt = 0;

	private List<Leg> extractNetworkLegs(final Plan plan) {
		final List<Leg> legs = new ArrayList<>(plan.getPlanElements().size() / 2);
		for (PlanElement pE : plan.getPlanElements()) {
			if (pE instanceof Leg) {
				final Leg leg = (Leg) pE;
				if ((leg.getRoute() != null) && (leg.getRoute() instanceof NetworkRoute)) {
					legs.add(leg);
				} else if (this.noNetworkRouteWarningCnt < 10) {
					LogManager.getLogger(this.getClass())
							.warn("Person " + plan.getPerson().getId() + " has a selected plan with "
									+ (leg.getRoute() == null ? "no route"
											: ("a route that is not of type NetworkRoute but "
													+ leg.getRoute().getClass().getSimpleName())));
					this.noNetworkRouteWarningCnt++;
					if (this.noNetworkRouteWarningCnt == 10) {
						LogManager.getLogger(this.getClass()).warn("Suppressing further warnings of this type.");
					}
				}
			}
		}
		return legs;
	}

	private List<Link> allRelevantLinksAsList(final NetworkRoute route, final Network network) {
		final List<Link> result = new ArrayList<>(route.getLinkIds().size() + 2);
		// route start and end leg are not included in getLinkIds()
		if (this.consideredLinkIds.contains(route.getStartLinkId())) {
			result.add(network.getLinks().get(route.getStartLinkId()));
		}
		route.getLinkIds().stream().filter(id -> this.consideredLinkIds.contains(id))
				.forEach(id -> result.add(network.getLinks().get(id)));
		if (this.consideredLinkIds.contains(route.getEndLinkId())) {
			result.add(network.getLinks().get(route.getEndLinkId()));
		}
		return result;
	}

	private Trace newTrace(final PlansContainer plans, final Id<Person> personId, final Scenario scenario,
			final Map<String, ? extends TravelTime> mode2travelTime) {
		final Trace trace = new Trace();
		if (!plans.getPersonIdView().contains(personId)) {
			return trace;
		}
		for (Leg leg : this.extractNetworkLegs(plans.getSelectedPlan(personId))) {
			final TravelTime travelTime = mode2travelTime.get(leg.getMode());
			double time_s = leg.getDepartureTime().seconds();
			for (Link link : this.allRelevantLinksAsList((NetworkRoute) leg.getRoute(), scenario.getNetwork())) {
				trace.add(link, time_s);
				time_s += travelTime.getLinkTravelTime(link, time_s, null, null);
			}
		}
		return trace;
	}

	/**
	 * Persons with identical traces in both populations are skipped: Their plan
	 * difference is zero, hence all their coefficients are zero.
	 */
	private void plans2linkEntries(final PlansContainer pop1, final PlansContainer pop2, final Scenario scenario,
			final Map<String, ? extends TravelTime> mode2travelTime, final Map<Link, LinkEntries> link2entries1,
			final Map<Link, LinkEntries> link2entries2) {
		this.noNetworkRouteWarningCnt = 0;
		for (int personIndex = 0; personIndex < this.personIds.size(); personIndex++) {
			final Id<Person> personId = this.personIds.get(personIndex);
			final Trace trace1 = this.newTrace(pop1, personId, scenario, mode2travelTime);
			final Trace trace2 = this.newTrace(pop2, personId, scenario, mode2travelTime);
			if (trace1.sameAs(trace2)) {
				continue;
			}
			for (int i = 0; i < trace1.links.size(); i++) {
				link2entries1.computeIfAbsent(trace1.links.get(i), l -> new LinkEntries()).add(personIndex,
						trace1.time_s[i]);
			}
			for (int i = 0; i < trace2.links.size(); i++) {
				link2entries2.computeIfAbsent(trace2.links.get(i), l -> new LinkEntries()).add(personIndex,
						trace2.time_s[i]);
			}
		}
	}

	// -------------------- COEFFICIENTS --------------------

	/** Primitive open-addressing map from (row, column) pairs to doubles. */
	private static class LongDoubleMap {

		private static final long EMPTY = -1L;

		long[] keys = new long[1024];
		double[] values = new double[1024];
		int size = 0;

		LongDoubleMap() {
			Arrays.fill(this.keys, EMPTY);
		}

		private static int hash(final long key, final int mask) {
			long h = key * 0x9E3779B97F4A7C15L;
			h ^= (h >>> 32);
			return (int) h & mask;
		}

		void add(final long key, final double addend) {
			if (2 * (this.size + 1) > this.keys.length) {
				this.grow();
			}
			final int mask = this.keys.length - 1;
			int slot = hash(key, mask);
			while (this.keys[slot] != EMPTY && this.keys[slot] != key) {
				slot = (slot + 1) & mask;
			}
			if (this.keys[slot] == EMPTY) {
				this.keys[slot] = key;
				this.values[slot] = addend;
				this.size++;
			} else {
				this.values[slot] += addend;
			}
		}

		private void grow() {
			final long[] oldKeys = this.keys;
			final double[] oldValues = this.values;
			this.keys = new long[2 * oldKeys.length];
			this.values = new double[2 * oldKeys.length];
			Arrays.fill(this.keys, EMPTY);
			this.size = 0;
			for (int i = 0; i < oldKeys.length; i++) {
				if (oldKeys[i] != EMPTY) {
					this.add(oldKeys[i], oldValues[i]);
				}
			}
		}
	}

	private static long key(final int row, final int column) {
		return (((long) row) << 32) | column;
	}

	/** Chunk of the first side's entries of one link, to be paired with the second side. */
	private record Task(Link link, LinkEntries side1, LinkEntries side2, double factor, int from, int to) {
	}

	private static final int TASK_CHUNK_SIZE = 2000;

	/**
	 * The half width (in seconds) of the time window outside of which the kernel
	 * is below its threshold, slightly widened so that the exact threshold test
	 * decides about the boundary; or infinity if there is no such window; or
	 * negative if even a zero time difference is below the threshold.
	 */
	private double windowRadius_s(final double kernelMu_1_s) {
		if (this.kernelThreshold <= 0.0) {
			return Double.POSITIVE_INFINITY;
		}
		if (kernel(0.0) < this.kernelThreshold) {
			return -1.0;
		}
		double lo = 0.0; // kernel(lo) >= threshold
		double hi = 800.0;
		if (kernel(hi) >= this.kernelThreshold) {
			return Double.POSITIVE_INFINITY;
		}
		for (int i = 0; i < 200; i++) {
			final double mid = 0.5 * (lo + hi);
			if (kernel(mid) >= this.kernelThreshold) {
				lo = mid;
			} else {
				hi = mid;
			}
		}
		return hi / kernelMu_1_s * (1.0 + 1e-9) + 1e-6;
	}

	private static double kernel(final double muTimesDelta) {
		return Math.exp(-muTimesDelta) * (1.0 + muTimesDelta);
	}

	/** The block of contiguous rows that a row belongs to; blocks are merged in parallel. */
	private int blockOf(final int row) {
		return (int) (((long) row) * this.threadCnt / this.personIds.size());
	}

	private List<LongDoubleMap[]> computeCoefficients(final Map<Link, LinkEntries> link2entries1,
			final Map<Link, LinkEntries> link2entries2) {

		final List<Task> tasks = new ArrayList<>();
		// K(x,x) terms, K(x,y) terms, K(y,y) terms
		for (Map.Entry<Link, LinkEntries> e : link2entries1.entrySet()) {
			addTasks(tasks, e.getKey(), e.getValue(), e.getValue(), 1.0);
			final LinkEntries other = link2entries2.get(e.getKey());
			if (other != null) {
				addTasks(tasks, e.getKey(), e.getValue(), other, -2.0);
			}
		}
		for (Map.Entry<Link, LinkEntries> e : link2entries2.entrySet()) {
			addTasks(tasks, e.getKey(), e.getValue(), e.getValue(), 1.0);
		}

		final double kernelMu_1_s = Math.log(2.0) / this.kernelHalfTime_s;
		final double radius_s = this.windowRadius_s(kernelMu_1_s);

		/*
		 * Tasks are assigned to threads statically (greedy by estimated cost, ties
		 * broken by index) and every thread processes its tasks in index order. The
		 * floating point summation order is therefore independent of thread
		 * scheduling, which makes the result reproducible for a given thread count.
		 */
		final List<List<Task>> tasksOfThread = this.assignTasksToThreads(tasks);
		final List<LongDoubleMap[]> results = new ArrayList<>();
		final List<Runnable> workers = new ArrayList<>();
		for (int t = 0; t < this.threadCnt; t++) {
			final LongDoubleMap[] result = new LongDoubleMap[this.threadCnt];
			for (int p = 0; p < this.threadCnt; p++) {
				result[p] = new LongDoubleMap();
			}
			results.add(result);
			final List<Task> myTasks = tasksOfThread.get(t);
			workers.add(() -> {
				for (Task task : myTasks) {
					this.process(task, kernelMu_1_s, radius_s, result);
				}
			});
		}
		runInParallel(workers);
		return results;
	}

	private List<List<Task>> assignTasksToThreads(final List<Task> tasks) {
		final Integer[] byCostDescending = new Integer[tasks.size()];
		final long[] cost = new long[tasks.size()];
		for (int i = 0; i < tasks.size(); i++) {
			byCostDescending[i] = i;
			final Task task = tasks.get(i);
			cost[i] = ((long) (task.to() - task.from())) * task.side2().size;
		}
		Arrays.sort(byCostDescending, (i, j) -> cost[i] != cost[j] ? Long.compare(cost[j], cost[i]) : Integer.compare(i, j));

		final long[] load = new long[this.threadCnt];
		final List<List<Integer>> indicesOfThread = new ArrayList<>();
		for (int t = 0; t < this.threadCnt; t++) {
			indicesOfThread.add(new ArrayList<>());
		}
		for (int i : byCostDescending) {
			int lightest = 0;
			for (int t = 1; t < this.threadCnt; t++) {
				if (load[t] < load[lightest]) {
					lightest = t;
				}
			}
			indicesOfThread.get(lightest).add(i);
			load[lightest] += cost[i];
		}

		final List<List<Task>> result = new ArrayList<>();
		for (List<Integer> indices : indicesOfThread) {
			Collections.sort(indices);
			final List<Task> threadTasks = new ArrayList<>(indices.size());
			for (int i : indices) {
				threadTasks.add(tasks.get(i));
			}
			result.add(threadTasks);
		}
		return result;
	}

	private static void runInParallel(final List<Runnable> workers) {
		final List<Thread> threads = new ArrayList<>();
		final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
		for (Runnable worker : workers) {
			final Thread thread = new Thread(() -> {
				try {
					worker.run();
				} catch (Throwable throwable) {
					failures.add(throwable);
				}
			});
			threads.add(thread);
			thread.start();
		}
		try {
			for (Thread thread : threads) {
				thread.join();
			}
		} catch (InterruptedException e) {
			throw new RuntimeException(e);
		}
		if (!failures.isEmpty()) {
			throw new RuntimeException("Computing the population distance failed.", failures.get(0));
		}
	}

	private static void addTasks(final List<Task> tasks, final Link link, final LinkEntries side1,
			final LinkEntries side2, final double factor) {
		if (side1.size > 0 && side2.size > 0) {
			for (int from = 0; from < side1.size; from += TASK_CHUNK_SIZE) {
				tasks.add(new Task(link, side1, side2, factor, from, Math.min(side1.size, from + TASK_CHUNK_SIZE)));
			}
		}
	}

	/** Adds the coefficient to S_ij and S_ji, where S = A + A^T. */
	private void addSymmetric(final LongDoubleMap[] result, final int row, final int column, final double addend) {
		result[this.blockOf(row)].add(key(row, column), addend);
		result[this.blockOf(column)].add(key(column, row), addend);
	}

	private void process(final Task task, final double kernelMu_1_s, final double radius_s,
			final LongDoubleMap[] result) {
		if (radius_s < 0.0) {
			return;
		}
		final Link link = task.link();
		final double flowCap_veh_s = this.flowCapacityFactor * link.getCapacity() / link.getCapacityPeriod();
		final double linkFact = task.factor() * kernelMu_1_s / flowCap_veh_s;

		final LinkEntries side1 = task.side1();
		final LinkEntries side2 = task.side2();

		// A task that pairs a side with itself yields a symmetric matrix and only needs
		// each unordered pair of entries once.
		final boolean sameSide = (side1 == side2);

		int lo = Double.isInfinite(radius_s) ? 0 : side2.lowerBound(side1.time_s[task.from()] - radius_s);
		for (int a = task.from(); a < task.to(); a++) {
			final double time1_s = side1.time_s[a];
			if (!Double.isInfinite(radius_s)) {
				while (lo < side2.size && side2.time_s[lo] < time1_s - radius_s) {
					lo++;
				}
			}
			final int row = side1.person[a];
			for (int b = sameSide ? Math.max(lo, a) : lo; b < side2.size; b++) {
				final double time2_s = side2.time_s[b];
				if (time2_s > time1_s + radius_s) {
					break;
				}
				final double muTimesDelta = kernelMu_1_s * Math.abs(time1_s - time2_s);
				final double kernel = kernel(muTimesDelta);
				if (kernel >= this.kernelThreshold) {
					final double addend = linkFact * kernel;
					final int column = side2.person[b];
					if (!sameSide) {
						this.addSymmetric(result, row, column, addend);
					} else if (b == a) {
						// A_ii += addend, hence S_ii += 2 addend
						result[this.blockOf(row)].add(key(row, row), 2.0 * addend);
					} else if (row == column) {
						// the ordered pairs (a,b) and (b,a) both add to A_ii
						result[this.blockOf(row)].add(key(row, row), 4.0 * addend);
					} else {
						// S_ij and S_ji get the contribution of both ordered pairs
						this.addSymmetric(result, row, column, 2.0 * addend);
					}
				}
			}
		}
	}

	// -------------------- SPARSE MATRIX --------------------

	/** The rows [firstRow, firstRow + rowCnt) of the matrix. */
	private static class MatrixBlock {
		int firstRow;
		int rowCnt;
		int[] rowStart; // relative to the block, length rowCnt + 1
		int[] column;
		double[] value;
	}

	private MatrixBlock newMatrixBlock(final int block, final List<LongDoubleMap[]> partialResults) {
		final int n = this.personIds.size();
		final MatrixBlock result = new MatrixBlock();
		int firstRow = 0;
		while (firstRow < n && this.blockOf(firstRow) < block) {
			firstRow++;
		}
		int endRow = firstRow;
		while (endRow < n && this.blockOf(endRow) == block) {
			endRow++;
		}
		result.firstRow = firstRow;
		result.rowCnt = endRow - firstRow;

		// Merge the per-thread results of this block (this sums up duplicates across threads).
		final LongDoubleMap merged = partialResults.get(0)[block];
		for (int t = 1; t < partialResults.size(); t++) {
			final LongDoubleMap partial = partialResults.get(t)[block];
			for (int i = 0; i < partial.keys.length; i++) {
				if (partial.keys[i] != LongDoubleMap.EMPTY) {
					merged.add(partial.keys[i], partial.values[i]);
				}
			}
			partialResults.get(t)[block] = null;
		}

		// Counting sort by row.
		result.rowStart = new int[result.rowCnt + 1];
		for (int i = 0; i < merged.keys.length; i++) {
			if (merged.keys[i] != LongDoubleMap.EMPTY) {
				result.rowStart[(int) (merged.keys[i] >>> 32) - firstRow + 1]++;
			}
		}
		for (int i = 0; i < result.rowCnt; i++) {
			result.rowStart[i + 1] += result.rowStart[i];
		}
		final int nnz = result.rowStart[result.rowCnt];
		final int[] fill = Arrays.copyOf(result.rowStart, result.rowCnt);
		final int[] unsortedColumn = new int[nnz];
		final double[] unsortedValue = new double[nnz];
		for (int i = 0; i < merged.keys.length; i++) {
			if (merged.keys[i] != LongDoubleMap.EMPTY) {
				final int pos = fill[(int) (merged.keys[i] >>> 32) - firstRow]++;
				unsortedColumn[pos] = (int) merged.keys[i];
				unsortedValue[pos] = merged.values[i];
			}
		}
		partialResults.get(0)[block] = null;

		// Sort the columns within each row.
		result.column = new int[nnz];
		result.value = new double[nnz];
		long[] buffer = new long[16];
		for (int row = 0; row < result.rowCnt; row++) {
			final int from = result.rowStart[row];
			final int length = result.rowStart[row + 1] - from;
			if (buffer.length < length) {
				buffer = new long[Math.max(length, 2 * buffer.length)];
			}
			for (int k = 0; k < length; k++) {
				buffer[k] = (((long) unsortedColumn[from + k]) << 32) | k;
			}
			Arrays.sort(buffer, 0, length);
			for (int k = 0; k < length; k++) {
				result.column[from + k] = (int) (buffer[k] >>> 32);
				result.value[from + k] = unsortedValue[from + (int) (buffer[k] & 0xffffffffL)];
			}
		}
		return result;
	}

	private void buildSparseMatrix(final List<LongDoubleMap[]> partialResults) {
		final int n = this.personIds.size();

		// Row blocks are merged and sorted in parallel.
		final MatrixBlock[] blocks = new MatrixBlock[this.threadCnt];
		final List<Runnable> workers = new ArrayList<>();
		for (int block = 0; block < this.threadCnt; block++) {
			final int b = block;
			workers.add(() -> blocks[b] = this.newMatrixBlock(b, partialResults));
		}
		runInParallel(workers);
		partialResults.clear();

		// Concatenate the blocks.
		int nnz = 0;
		for (MatrixBlock block : blocks) {
			nnz += block.column.length;
		}
		this.rowStart = new int[n + 1];
		this.column = new int[nnz];
		this.value = new double[nnz];
		int offset = 0;
		for (MatrixBlock block : blocks) {
			for (int row = 0; row < block.rowCnt; row++) {
				this.rowStart[block.firstRow + row] = offset + block.rowStart[row];
			}
			System.arraycopy(block.column, 0, this.column, offset, block.column.length);
			System.arraycopy(block.value, 0, this.value, offset, block.value.length);
			offset += block.column.length;
		}
		this.rowStart[n] = offset;

		this.diagonal = new double[n];
		for (int i = 0; i < n; i++) {
			this.diagonal[i] = 0.5 * this.getSymmetricCoefficient(i, i);
		}
	}

	// -------------------- ACCESS --------------------

	int getPersonCount() {
		return this.personIds.size();
	}

	/** @return the index of the person, or -1 if the person is unknown */
	int indexOf(final Id<Person> personId) {
		final Integer index = this.personId2index.get(personId);
		return index == null ? -1 : index;
	}

	Id<Person> getPersonId(final int index) {
		return this.personIds.get(index);
	}

	/** Row i of S = A + A^T is {@code columns[rowStarts[i] ... rowStarts[i+1]-1]}. */
	int[] getRowStarts() {
		return this.rowStart;
	}

	int[] getColumns() {
		return this.column;
	}

	/** The entries S_ij = A_ij + A_ji of the symmetric matrix, aligned with {@link #getColumns()}. */
	double[] getSymmetricValues() {
		return this.value;
	}

	/** @return A_ii, the squared distance of person i alone */
	double getDiagonal(final int personIndex) {
		return this.diagonal[personIndex];
	}

	/** @return S_ij = A_ij + A_ji */
	double getSymmetricCoefficient(final int row, final int column) {
		final int pos = Arrays.binarySearch(this.column, this.rowStart[row], this.rowStart[row + 1], column);
		return pos >= 0 ? this.value[pos] : 0.0;
	}

	/**
	 * The symmetrized coefficient (A_ij + A_ji) / 2. The squared distance of a set
	 * R of persons is the sum of these over all pairs in R x R.
	 */
	double getACoefficient(final Id<Person> personId1, final Id<Person> personId2) {
		final int i = this.indexOf(personId1);
		final int j = this.indexOf(personId2);
		return (i < 0 || j < 0) ? 0.0 : 0.5 * this.getSymmetricCoefficient(i, j);
	}
}
