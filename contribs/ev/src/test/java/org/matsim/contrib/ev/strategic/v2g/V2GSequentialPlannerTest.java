package org.matsim.contrib.ev.strategic.v2g;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Plan;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Request;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Step;

class V2GSequentialPlannerTest {
    private static final double E = EvUnits.J_PER_kWh;

    @Test
    void jointCanEarnMoreByMovingAnotherVehiclesReservationWithoutChangingDepartureEnergy() {
        var steps = List.of(new Step(0, 3600, E, E, 2, 5), new Step(3600, 7200, E, E, 1, 0),
                new Step(7200, 10800, 0, 0, 10, 0));
        // The longest slot is processed first in both approaches. Both cars
        // can use the first two intervals; the final interval is a power outage.
        var requests = List.of(request("long", E, E, 10800), request("other", 0, E, 7200));
        var sequential = V2GSequentialPlanner.run(requests, steps).orElseThrow();
        Map<String, Plan> joint = new LinkedHashMap<>();
        for (Request request : requests) {
            joint.put(request.id(), V2GProfitMaximization.run(requests, steps, request.id(), joint)
                    .orElseThrow().get(request.id()));
        }
        for (Request request : requests) {
            assertEquals(E, sequential.get(request.id()).endEnergy().getLast(), 1e-5);
            assertEquals(E, joint.get(request.id()).endEnergy().getLast(), 1e-5);
        }
        assertEquals(0.0, sequential.get("long").feedingEnergy().getFirst(), 1e-5);
        assertEquals(E, joint.get("long").feedingEnergy().getFirst(), 1e-5);
        assertBudgets(sequential, steps);
        assertBudgets(joint, steps);
        // Moving the other car's charging to the first interval frees cheap
        // second-interval energy for buying back the long car's profitable sale.
        // This is a constructed improvement, not a general fleet-profit guarantee:
        // Joint still optimizes vehicles greedily in priority order.
        assertEquals(-1.0, fleetProfit(sequential, steps), 1e-6);
        assertEquals(2.0, fleetProfit(joint, steps), 1e-6);
    }

    private static double fleetProfit(Map<String, Plan> plans, List<Step> steps) {
        double result = 0;
        for (Plan plan : plans.values()) {
            for (int t = 0; t < steps.size(); t++) {
                result += (plan.feedingEnergy().get(t) * steps.get(t).feedingPrice_kWh()
                        - plan.chargingEnergy().get(t) * steps.get(t).chargingPrice_kWh()) / E;
            }
        }
        return result;
    }

    @Test
    void bestEffortReservesPartialFleetRequirementsInsteadOfRejectingAllVehicles() {
        var steps = List.of(new Step(0, 3600, E, E, 100, 0));
        var requests = List.of(request("one", 0, E, 3600), request("two", 0, E, 3600));
        assertTrue(V2GSequentialPlanner.reserve(requests, steps).isEmpty());
        var baseline = V2GSequentialPlanner.reserveBestEffort(requests, steps).orElseThrow();
        assertEquals(E, baseline.values().stream().mapToDouble(p -> p.endEnergy().getLast()).sum(), 1e-5);
        assertBudgets(baseline, steps);
    }

    @Test
    void bestEffortCanUseFirstStepCapacityBeyondMandatoryMinimumRecovery() {
        var steps = List.of(new Step(0, 3600, E, E, 100, 0));
        var requests = List.of(new Request("car", 0.9 * E, E, 2 * E, 2 * E,
                1000, 0, 3600, 0.1 * E));
        assertTrue(V2GSequentialPlanner.reserve(requests, steps).isEmpty());
        var baseline = V2GSequentialPlanner.reserveBestEffort(requests, steps).orElseThrow();
        assertEquals(E, baseline.get("car").chargingEnergy().getFirst(), 1e-5);
        assertEquals(1.9 * E, baseline.get("car").endEnergy().getLast(), 1e-5);
        assertBudgets(baseline, steps);
    }

    @Test
    void solvesOneSmallProblemPerVehicleLongestFirst() {
        var steps = List.of(new Step(0, 3600, E, E, -1, -100), new Step(3600, 7200, E, E, 10, -100));
        var requests = List.of(request("short", 0, 0, 3600), request("long", 0, 0, 7200));
        List<String> calls = new ArrayList<>();
        var result = V2GSequentialPlanner.run(requests, steps, (request, available) -> {
            calls.add(request.id());
            assertEquals(request.id().equals("long") ? 2 : 1, available.size());
            // This is the only MILP invocation: exactly one vehicle each time.
            return V2GProfitMaximization.run(List.of(request), available, request.id(), Map.of())
                    .map(plans -> plans.get(request.id()));
        }).orElseThrow();
        assertEquals(List.of("long", "short"), calls);
        assertEquals(E, result.get("long").chargingEnergy().getFirst(), 1e-5);
        assertEquals(0.0, result.get("short").chargingEnergy().stream().mapToDouble(Double::doubleValue).sum(), 1e-5);
        assertEquals(2, result.get("short").endEnergy().size());
        assertBudgets(result, steps);
    }

    @Test
    void reservesMinimumEnergyBeforeAnyProfitOptimization() {
        var steps = List.of(new Step(0, 3600, E, E, 10, 5), new Step(3600, 7200, E, E, 1, 0));
        var requests = List.of(request("long", E, E, 7200), request("other", 0, E, 7200));
        var baseline = V2GSequentialPlanner.reserve(requests, steps).orElseThrow();
        assertEquals(E, baseline.get("other").chargingEnergy().getLast(), 1e-5);
        var result = V2GSequentialPlanner.run(requests, steps).orElseThrow();
        // The long vehicle cannot sell and buy back later using capacity reserved
        // for the other car. Unlike Joint, it cannot move that reservation earlier.
        assertEquals(0.0, result.get("long").feedingEnergy().getFirst(), 1e-5);
        assertEquals(E, result.get("other").endEnergy().getLast(), 1e-5);
        assertBudgets(result, steps);
    }

    @Test
    void flowReservationsCanBeReroutedForConstrainedVehicles() {
        var steps = List.of(new Step(0, 3600, E, E, 1, 0), new Step(3600, 7200, E, E, 1, 0));
        var requests = List.of(request("flexible", 0, E, 7200),
                new Request("only-later", 0, 0, 2 * E, E, 1000, 1000, 7200, Double.NaN, -1));
        var baseline = V2GSequentialPlanner.reserve(requests, steps).orElseThrow();
        assertEquals(E, baseline.get("flexible").chargingEnergy().getFirst(), 1e-5);
        assertEquals(E, baseline.get("only-later").chargingEnergy().getLast(), 1e-5);
        assertBudgets(baseline, steps);
    }

    @Test
    void releasesOwnReservationButProtectsOtherCarsFromDoubleSpending() {
        var steps = List.of(new Step(0, 3600, 2 * E, E, -1, 0));
        var requests = List.of(request("first", 0, E, 3600), request("second", 0, E, 3600));
        var result = V2GSequentialPlanner.run(requests, steps).orElseThrow();
        assertEquals(E, result.get("first").chargingEnergy().getFirst(), 1e-5);
        assertEquals(E, result.get("second").chargingEnergy().getFirst(), 1e-5);
        assertBudgets(result, steps);
    }

    @Test
    void sharedSubstepsAndIndividualPowerLimitsAreRespected() {
        var steps = List.of(new Step(0, 1800, E, E, 1, 0, 0), new Step(1800, 3600, E, E, 1, 0, 0));
        var requests = List.of(new Request("slow", 0, 0, 2 * E, E, 1000, 1000, 3600, Double.NaN));
        var baseline = V2GSequentialPlanner.reserve(requests, steps).orElseThrow();
        assertEquals(0.5 * E, baseline.get("slow").chargingEnergy().getFirst(), 1e-5);
        assertEquals(0.5 * E, baseline.get("slow").chargingEnergy().getLast(), 1e-5);
        var result = V2GSequentialPlanner.run(requests, steps).orElseThrow();
        assertBudgets(result, steps);
    }

    @Test
    void reservesMandatoryExcessFeedingBeforeOptionalSales() {
        var steps = List.of(new Step(0, 3600, E, E, 10, 1));
        var requests = List.of(request("priority", E, 0, 3600),
                new Request("recovery", 2 * E, 0, E, 0, 1000, 1000, 3600, -E));
        var result = V2GSequentialPlanner.run(requests, steps).orElseThrow();
        assertEquals(0.0, result.get("priority").feedingEnergy().getFirst(), 1e-5);
        assertEquals(E, result.get("recovery").feedingEnergy().getFirst(), 1e-5);
        assertBudgets(result, steps);
    }

    @Test
    void minimumReservationsAgreeWithJointFeasibilityAcrossSmallFleets() {
        Random random = new Random(42);
        for (int example = 0; example < 24; example++) {
            List<Step> steps = new ArrayList<>();
            for (int t = 0; t < 3; t++) {
                steps.add(new Step(t * 3600, (t + 1) * 3600,
                        random.nextInt(3) * E, E, random.nextBoolean() ? -1 : 1, 3));
            }
            List<Request> requests = new ArrayList<>();
            for (int k = 0; k < 3; k++) {
                requests.add(new Request("car" + k, random.nextInt(3) * E, 0, 2 * E,
                        random.nextInt(3) * E, random.nextInt(3) * 500, 1000,
                        (1 + random.nextInt(3)) * 3600, Double.NaN));
            }
            boolean jointlyFeasible = V2GProfitMaximization.run(requests, steps, "car0", Map.of()).isPresent();
            var result = V2GSequentialPlanner.run(requests, steps);
            assertEquals(jointlyFeasible, result.isPresent(), "fleet " + example);
            if (result.isPresent()) {
                assertBudgets(result.get(), steps);
                for (Request request : requests) {
                    assertTrue(result.get().get(request.id()).endEnergy().getLast()
                            >= request.minimumEndEnergy() - 1e-5);
                }
            }
        }
    }

    @Test
    void infeasibleFleetIsDetectedBeforeSolvingAnyIndividual() {
        var steps = List.of(new Step(0, 3600, E, E, 1, 0));
        var requests = List.of(request("one", 0, E, 3600), request("two", 0, E, 3600));
        assertTrue(V2GSequentialPlanner.run(requests, steps, (request, available) -> {
            fail("no individual optimization should run without a feasible fleet reservation");
            return java.util.Optional.empty();
        }).isEmpty());
    }

    private static Request request(String id, double initial, double target, double end) {
        return new Request(id, initial, 0, 2 * E, target, 1000, 1000, end, Double.NaN);
    }

    private static void assertBudgets(Map<String, Plan> plans, List<Step> steps) {
        for (long bucket : steps.stream().map(Step::budgetInterval).distinct().toList()) {
            double charging = 0;
            double feeding = 0;
            double chargeLimit = 0;
            double feedLimit = 0;
            for (int t = 0; t < steps.size(); t++) {
                if (steps.get(t).budgetInterval() == bucket) {
                    chargeLimit = steps.get(t).chargingLimit();
                    feedLimit = steps.get(t).feedingLimit();
                    for (Plan plan : plans.values()) {
                        charging += plan.chargingEnergy().get(t);
                        feeding += plan.feedingEnergy().get(t);
                    }
                }
            }
            assertTrue(charging <= chargeLimit + 1e-5);
            assertTrue(feeding <= feedLimit + 1e-5);
        }
    }
}
