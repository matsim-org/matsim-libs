package org.matsim.contrib.ev.strategic.v2g;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Plan;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Request;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Step;

import com.google.common.base.Preconditions;

/**
 * Reserves only required fleet charging using a capacitated flow graph, then
 * solves independent single-vehicle profit problems, longest session first.
 * Reservations for unprocessed vehicles are fixed, not reoptimized in each MILP.
 * This is more conservative than the joint planner, but has no fleet-wide MILP.
 */
public final class V2GSequentialPlanner {
    private static final double ENERGY_TOLERANCE = 1e-3; // J

    private V2GSequentialPlanner() {
    }

    public static Optional<Map<String, Plan>> run(List<Request> requests, List<Step> steps) {
        return run(requests, steps, (request, limits) -> V2GProfitMaximization.run(
                List.of(request), limits, request.id(), Map.of()).map(plans -> plans.get(request.id())));
    }

    /** Reuses the operator's feasible (possibly best-effort) fleet reservation. */
    static Optional<Map<String, Plan>> run(List<Request> requests, List<Step> steps, Map<String, Plan> baseline) {
        return run(requests, steps, (request, limits) -> V2GProfitMaximization.run(
                List.of(request), limits, request.id(), Map.of()).map(plans -> plans.get(request.id())), Optional.of(baseline));
    }

    static Optional<Map<String, Plan>> run(List<Request> requests, List<Step> steps, IndividualOptimizer optimizer) {
        return run(requests, steps, optimizer, reserve(requests, steps));
    }

    private static Optional<Map<String, Plan>> run(List<Request> requests, List<Step> steps,
            IndividualOptimizer optimizer, Optional<Map<String, Plan>> baseline) {
        if (baseline.isEmpty()) {
            return Optional.empty();
        }
        Map<Long, Double> chargingAvailable = limits(steps, true);
        Map<Long, Double> feedingAvailable = limits(steps, false);
        baseline.get().values().forEach(plan -> account(plan, steps, chargingAvailable, feedingAvailable, -1.0));
        Map<String, Plan> selected = new LinkedHashMap<>();
        List<Request> priority = requests.stream().sorted(Comparator.comparingDouble(Request::endTime).reversed()
                .thenComparing(Request::id)).toList();

        for (Request request : priority) {
            // Release only this vehicle's reservation. The other vehicles' minimum
            // charging remains protected in every budget interval.
            account(baseline.get().get(request.id()), steps, chargingAvailable, feedingAvailable, 1.0);
            List<Step> available = new ArrayList<>();
            for (Step step : steps) {
                if (step.start() >= request.endTime()) {
                    break;
                }
                available.add(new Step(step.start(), step.end(),
                        Math.max(0.0, chargingAvailable.get(step.budgetInterval())),
                        Math.max(0.0, feedingAvailable.get(step.budgetInterval())),
                        step.chargingPrice_kWh(), step.feedingPrice_kWh(), step.budgetInterval(), step.directionInterval()));
            }
            var solution = optimizer.solve(request, List.copyOf(available));
            if (solution.isEmpty()) {
                return Optional.empty();
            }
            Plan plan = pad(solution.get(), steps.size());
            account(plan, steps, chargingAvailable, feedingAvailable, -1.0);
            if (chargingAvailable.values().stream().anyMatch(e -> e < -ENERGY_TOLERANCE)
                    || feedingAvailable.values().stream().anyMatch(e -> e < -ENERGY_TOLERANCE)) {
                return Optional.empty();
            }
            selected.put(request.id(), plan);
        }
        return Optional.of(Map.copyOf(selected));
    }

    /** Minimum charging plus mandatory first-step recovery; contains no optional trading. */
    static Optional<Map<String, Plan>> reserve(List<Request> requests, List<Step> steps) {
        return reserve(requests, steps, false);
    }

    /**
     * Maximizes total energy delivered toward departure requirements, regardless
     * of price. Unreachable targets do not invalidate the reservation. Mandatory
     * first-step recovery and all physical limits remain hard constraints.
     */
    static Optional<Map<String, Plan>> reserveBestEffort(List<Request> requests, List<Step> steps) {
        return reserve(requests, steps, true);
    }

    private static Optional<Map<String, Plan>> reserve(List<Request> requests, List<Step> steps, boolean bestEffort) {
        Preconditions.checkArgument(!steps.isEmpty());
        Preconditions.checkArgument(requests.stream().map(Request::id).distinct().count() == requests.size());
        for (int t = 1; t < steps.size(); t++) {
            Preconditions.checkArgument(steps.get(t - 1).end() == steps.get(t).start());
        }
        Map<Long, Double> remaining = limits(steps, true);
        Map<Long, Double> exportRemaining = limits(steps, false);
        List<Long> buckets = new ArrayList<>(remaining.keySet());
        Map<Long, List<Integer>> bucketSteps = new LinkedHashMap<>();
        for (int t = 0; t < steps.size(); t++) {
            bucketSteps.computeIfAbsent(steps.get(t).budgetInterval(), b -> new ArrayList<>()).add(t);
        }
        int sink = 1 + requests.size() + buckets.size();
        FlowNetwork flow = new FlowNetwork(sink + 1);
        Map<String, double[]> charging = new LinkedHashMap<>();
        Map<String, double[]> feeding = new LinkedHashMap<>();
        List<Map<Long, Edge>> allocations = new ArrayList<>();
        double required = 0.0;

        for (int k = 0; k < requests.size(); k++) {
            Request request = requests.get(k);
            double[] charges = new double[steps.size()];
            double[] feeds = new double[steps.size()];
            charging.put(request.id(), charges);
            feeding.put(request.id(), feeds);
            double first = Double.isNaN(request.firstEnergy()) ? 0.0 : request.firstEnergy();
            double repaired = request.initialEnergy() + first;
            Step initial = steps.getFirst();
            if (request.endTime() <= initial.start()
                    || repaired < request.minimumEnergy() - ENERGY_TOLERANCE
                    || repaired > request.maximumEnergy() + ENERGY_TOLERANCE
                    || (!bestEffort && request.minimumEndEnergy() > request.maximumEnergy() + ENERGY_TOLERANCE)
                    || first > gain(request, initial) + ENERGY_TOLERANCE
                    || -first > Math.max(0.0, Math.min(initial.end(), request.endTime()) - initial.start())
                            * request.feedingPower() + ENERGY_TOLERANCE
                    || (first > 0.0 && request.currentDirection() < 0)
                    || (first < 0.0 && request.currentDirection() > 0)) {
                return Optional.empty();
            }
            charges[0] = Math.max(0.0, first);
            feeds[0] = Math.max(0.0, -first);
            remaining.compute(initial.budgetInterval(), (b, energy) -> energy - charges[0]);
            exportRemaining.compute(initial.budgetInterval(), (b, energy) -> energy - feeds[0]);

            double demand = Math.max(0.0, Math.min(request.minimumEndEnergy(), request.maximumEnergy()) - repaired) / EvUnits.J_PER_kWh;
            required += demand;
            flow.add(0, 1 + k, demand);
            Map<Long, Edge> edges = new LinkedHashMap<>();
            // Prefer later intervals, but residual edges can relocate reservations
            // to accommodate earlier deadlines and individual power constraints.
            for (int b = buckets.size() - 1; b >= 0; b--) {
                long bucket = buckets.get(b);
                double capacity = 0.0;
                for (int t : bucketSteps.get(bucket)) {
                    if (canCharge(request, steps, t)) {
                        capacity += availableGain(request, steps, t);
                    }
                }
                edges.put(bucket, flow.add(1 + k, 1 + requests.size() + b, capacity / EvUnits.J_PER_kWh));
            }
            allocations.add(edges);
        }
        if (remaining.values().stream().anyMatch(e -> e < -ENERGY_TOLERANCE)
                || exportRemaining.values().stream().anyMatch(e -> e < -ENERGY_TOLERANCE)) {
            return Optional.empty();
        }
        for (int b = 0; b < buckets.size(); b++) {
            flow.add(1 + requests.size() + b, sink, Math.max(0.0, remaining.get(buckets.get(b))) / EvUnits.J_PER_kWh);
        }
        double delivered = flow.maxFlow(0, sink);
        if (!bestEffort && (required - delivered) * EvUnits.J_PER_kWh > ENERGY_TOLERANCE) {
            return Optional.empty();
        }

        Map<String, Plan> plans = new LinkedHashMap<>();
        for (int k = 0; k < requests.size(); k++) {
            Request request = requests.get(k);
            double[] charges = charging.get(request.id());
            double[] feeds = feeding.get(request.id());
            for (var allocation : allocations.get(k).entrySet()) {
                double energy = (allocation.getValue().initial - allocation.getValue().remaining) * EvUnits.J_PER_kWh;
                List<Integer> indices = bucketSteps.get(allocation.getKey());
                for (int index = indices.size() - 1; index >= 0; index--) {
                    int t = indices.get(index);
                    if (canCharge(request, steps, t)) {
                        double assigned = Math.min(Math.max(0.0, energy), availableGain(request, steps, t));
                        charges[t] += assigned;
                        energy -= assigned;
                    }
                }
                Preconditions.checkState(energy <= ENERGY_TOLERANCE, "cannot distribute V2G reservation");
            }
            List<Double> states = new ArrayList<>();
            double energy = request.initialEnergy();
            for (int t = 0; t < steps.size(); t++) {
                energy += charges[t] - feeds[t];
                states.add(energy);
            }
            plans.put(request.id(), new Plan(Arrays.stream(charges).boxed().toList(),
                    Arrays.stream(feeds).boxed().toList(), states));
        }
        return Optional.of(Map.copyOf(plans));
    }

    private static boolean canCharge(Request request, List<Step> steps, int t) {
        boolean firstBucket = steps.get(t).directionInterval() == steps.getFirst().directionInterval();
        return !(firstBucket && (request.currentDirection() < 0 || request.firstEnergy() < 0.0));
    }

    private static double availableGain(Request request, List<Step> steps, int t) {
        double mandatory = t == 0 && !Double.isNaN(request.firstEnergy()) ? Math.max(0.0, request.firstEnergy()) : 0.0;
        return Math.max(0.0, gain(request, steps.get(t)) - mandatory);
    }

    private static double gain(Request request, Step step) {
        return Math.max(0.0, Math.min(step.end(), request.endTime()) - step.start()) * request.chargingPower();
    }

    private static Map<Long, Double> limits(List<Step> steps, boolean charging) {
        Map<Long, Double> result = new LinkedHashMap<>();
        for (Step step : steps) {
            double limit = charging ? step.chargingLimit() : step.feedingLimit();
            Double previous = result.putIfAbsent(step.budgetInterval(), limit);
            Preconditions.checkArgument(previous == null || previous == limit, "inconsistent shared interval limits");
        }
        return result;
    }

    private static void account(Plan plan, List<Step> steps, Map<Long, Double> charging,
            Map<Long, Double> feeding, double sign) {
        for (int t = 0; t < steps.size(); t++) {
            long bucket = steps.get(t).budgetInterval();
            charging.put(bucket, charging.get(bucket) + sign * plan.chargingEnergy().get(t));
            feeding.put(bucket, feeding.get(bucket) + sign * plan.feedingEnergy().get(t));
        }
    }

    private static Plan pad(Plan plan, int size) {
        List<Double> charges = new ArrayList<>(plan.chargingEnergy());
        List<Double> feeds = new ArrayList<>(plan.feedingEnergy());
        List<Double> states = new ArrayList<>(plan.endEnergy());
        while (charges.size() < size) {
            charges.add(0.0);
            feeds.add(0.0);
            states.add(states.getLast());
        }
        return new Plan(charges, feeds, states);
    }

    @FunctionalInterface
    interface IndividualOptimizer {
        Optional<Plan> solve(Request request, List<Step> available);
    }

    private static final class Edge {
        private final int to;
        private final int reverse;
        private final double initial;
        private double remaining;

        private Edge(int to, int reverse, double capacity) {
            this.to = to;
            this.reverse = reverse;
            this.initial = capacity;
            this.remaining = capacity;
        }
    }

    /** Dinic max-flow; capacities are kWh, with no optimization-model variables. */
    private static final class FlowNetwork {
        private static final double EPSILON = 1e-12;
        private final List<List<Edge>> edges = new ArrayList<>();
        private final int[] level;
        private final int[] next;

        private FlowNetwork(int size) {
            for (int n = 0; n < size; n++) {
                edges.add(new ArrayList<>());
            }
            level = new int[size];
            next = new int[size];
        }

        private Edge add(int from, int to, double capacity) {
            Edge edge = new Edge(to, edges.get(to).size(), capacity);
            edges.get(to).add(new Edge(from, edges.get(from).size(), 0.0));
            edges.get(from).add(edge);
            return edge;
        }

        private double maxFlow(int source, int sink) {
            double total = 0.0;
            while (levels(source, sink)) {
                Arrays.fill(next, 0);
                double amount;
                while ((amount = send(source, sink, Double.POSITIVE_INFINITY)) > EPSILON) {
                    total += amount;
                }
            }
            return total;
        }

        private boolean levels(int source, int sink) {
            Arrays.fill(level, -1);
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(source);
            level[source] = 0;
            while (!queue.isEmpty()) {
                int from = queue.removeFirst();
                for (Edge edge : edges.get(from)) {
                    if (edge.remaining > EPSILON && level[edge.to] < 0) {
                        level[edge.to] = level[from] + 1;
                        queue.addLast(edge.to);
                    }
                }
            }
            return level[sink] >= 0;
        }

        private double send(int from, int sink, double capacity) {
            if (from == sink) {
                return capacity;
            }
            for (; next[from] < edges.get(from).size(); next[from]++) {
                Edge edge = edges.get(from).get(next[from]);
                if (edge.remaining > EPSILON && level[edge.to] == level[from] + 1) {
                    double amount = send(edge.to, sink, Math.min(capacity, edge.remaining));
                    if (amount > EPSILON) {
                        edge.remaining -= amount;
                        edges.get(edge.to).get(edge.reverse).remaining += amount;
                        return amount;
                    }
                }
            }
            return 0.0;
        }
    }
}
