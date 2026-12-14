package org.matsim.contrib.ev.strategic.v2g;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Request;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Step;
import org.matsim.contrib.ev.strategic.v2g.V2GProfitMaximization.Plan;

class V2GProfitMaximizationTest {
    private static final double E = EvUnits.J_PER_kWh;

    /** Single-vehicle economic regressions retained from the original optimizer. */
    @ParameterizedTest
    @CsvSource({
            "0, 0, 1, 0, 1, 10, 0, 3, 2",
            "1, 0.75, 1, 1, 10, 1, 3, 0, 0.5",
            "1, 0, 1, 0.4, 10, 10, 4, -100, 2.4",
            "0.75, 0, 1, 0, -2, -2, -3, -3, 0.5",
            "0, 0, 1, 0, 3, 3, 1, 1, 0",
            "0, 0, 1, 0.25, 2, 2, 1, 1, -0.5"
    })
    void singleVehicleTradingRespectsBatteryBoundsAndDepartureTarget(double initial, double minimum,
            double maximum, double target, double chargingPriceFirst, double chargingPriceLast,
            double feedingPriceFirst, double feedingPriceLast, double expectedProfit) {
        var steps = List.of(new Step(0, 3600, E, E, chargingPriceFirst, feedingPriceFirst),
                new Step(3600, 7200, E, E, chargingPriceLast, feedingPriceLast));
        var request = new Request("car", initial * E, minimum * E, maximum * E, target * E,
                1000, 1000, 7200, Double.NaN);
        var plan = V2GProfitMaximization.run(List.of(request), steps, "car", Map.of()).orElseThrow().get("car");
        assertEquals(expectedProfit, profit(plan, steps), 1e-6);
        double energy = initial * E;
        for (int t = 0; t < steps.size(); t++) {
            double charge = plan.chargingEnergy().get(t);
            double feed = plan.feedingEnergy().get(t);
            assertTrue(charge >= -1e-5 && feed >= -1e-5);
            assertTrue(charge <= 1e-5 || feed <= 1e-5);
            energy += charge - feed;
            assertEquals(energy, plan.endEnergy().get(t), 1e-5);
            assertTrue(energy >= minimum * E - 1e-5 && energy <= maximum * E + 1e-5);
        }
        assertTrue(energy >= target * E - 1e-5);
    }

    @Test
    void honorsNonzeroStartAndShortLastStep() {
        var steps = List.of(new Step(100, 3700, 2 * E, 2 * E, -2, -3),
                new Step(3700, 5500, 2 * E, 2 * E, -2, -3));
        var request = new Request("car", 0, 0, 2 * E, 0, 1000, 1000, 5500, Double.NaN);
        var plan = V2GProfitMaximization.run(List.of(request), steps, "car", Map.of()).orElseThrow().get("car");
        assertEquals(E, plan.chargingEnergy().getFirst(), 1e-5);
        assertEquals(0.5 * E, plan.chargingEnergy().getLast(), 1e-5);
        assertEquals(3.0, profit(plan, steps), 1e-6);
    }

    @Test
    void chargingAndFeedingPowersCanDiffer() {
        var steps = List.of(new Step(0, 3600, E, E, 1, 0), new Step(3600, 7200, E, E, 10, 3));
        var request = new Request("car", 0, 0, E, 0, 1000, 500, 7200, Double.NaN);
        var plan = V2GProfitMaximization.run(List.of(request), steps, "car", Map.of()).orElseThrow().get("car");
        assertEquals(0.5 * E, plan.chargingEnergy().getFirst(), 1e-5);
        assertEquals(0.5 * E, plan.feedingEnergy().getLast(), 1e-5);
        assertEquals(1.0, profit(plan, steps), 1e-6);
    }

    @Test
    void zeroPowersPermitNoEnergyTransfer() {
        var steps = List.of(new Step(0, 3600, E, E, -1, 3));
        var request = new Request("car", E, 0, E, E, 0, 0, 3600, Double.NaN);
        var plan = V2GProfitMaximization.run(List.of(request), steps, "car", Map.of()).orElseThrow().get("car");
        assertEquals(0.0, plan.chargingEnergy().getFirst());
        assertEquals(0.0, plan.feedingEnergy().getFirst());
        assertEquals(E, plan.endEnergy().getFirst());
    }

    private static double profit(Plan plan, List<Step> steps) {
        double profit = 0;
        for (int t = 0; t < steps.size(); t++) {
            profit += (plan.feedingEnergy().get(t) * steps.get(t).feedingPrice_kWh()
                    - plan.chargingEnergy().get(t) * steps.get(t).chargingPrice_kWh()) / E;
        }
        return profit;
    }

    @Test
    void reservesFutureImportCapacityForOtherVehicles() {
        var steps = List.of(new Step(0, 3600, 0, E, 10, 5), new Step(3600, 7200, E, E, 1, 0));
        var requests = List.of(new Request("priority", E, 0, E, E, 1000, 1000, 7200, Double.NaN),
                new Request("other", 0, 0, E, E, 1000, 1000, 7200, Double.NaN));
        var solution = V2GProfitMaximization.run(requests, steps, "priority", Map.of()).orElseThrow();
        // Selling now and buying back cheaply later would strand the other car;
        // there is no import capacity to supply the other's energy now.
        assertEquals(0.0, solution.get("priority").feedingEnergy().getFirst(), 1e-5);
        assertEquals(E, solution.get("other").chargingEnergy().getLast(), 1e-5);
    }

    @Test
    void substepsShareOneGrossEnergyBudget() {
        var steps = List.of(new Step(0, 1800, E, E, -1, 0, 0),
                new Step(1800, 3600, E, E, -1, 0, 0));
        var request = new Request("car", 0, 0, 2 * E, 0, 1000, 1000, 3600, Double.NaN);
        var plan = V2GProfitMaximization.run(List.of(request), steps, "car", Map.of())
                .orElseThrow().get("car");
        assertEquals(E, plan.chargingEnergy().stream().mapToDouble(Double::doubleValue).sum(), 1e-5);
        assertEquals(0.0, plan.feedingEnergy().stream().mapToDouble(Double::doubleValue).sum(), 1e-5);
    }

    @Test
    void preservesEarlierGreedyDecisionsAndRespectsDepartures() {
        var steps = List.of(new Step(0, 3600, E, E, -1, 0), new Step(3600, 7200, E, E, 10, 0));
        var requests = List.of(new Request("long", 0, 0, E, 0, 1000, 1000, 7200, Double.NaN),
                new Request("short", 0, 0, E, 0, 1000, 1000, 3600, Double.NaN));
        var first = V2GProfitMaximization.run(requests, steps, "long", Map.of()).orElseThrow().get("long");
        var second = V2GProfitMaximization.run(requests, steps, "short", Map.of("long", first)).orElseThrow();
        assertEquals(first, second.get("long"));
        assertEquals(E, first.chargingEnergy().getFirst(), 1e-5);
        assertEquals(0.0, second.get("short").chargingEnergy().getLast(), 1e-5);
        assertEquals(0.0, second.get("short").feedingEnergy().getLast(), 1e-5);
    }

    @Test
    void forbidsSimultaneousFlowsEvenWithInvertedPrices() {
        var request = new Request("car", 0, 0, E, 0, 1000, 1000, 3600, Double.NaN);
        var plan = V2GProfitMaximization.run(List.of(request),
                List.of(new Step(0, 3600, E, E, 1, 10)), "car", Map.of()).orElseThrow().get("car");
        assertEquals(0.0, plan.chargingEnergy().getFirst(), 1e-5);
        assertEquals(0.0, plan.feedingEnergy().getFirst(), 1e-5);
    }

    @Test
    void substepsCannotAlternateDirectionsToExploitInvertedPrices() {
        var steps = List.of(new Step(0, 1800, E, E, 1, 10, 0),
                new Step(1800, 3600, E, E, 1, 10, 0));
        var request = new Request("car", 0, 0, E, 0, 1000, 1000, 3600, Double.NaN);
        var plan = V2GProfitMaximization.run(List.of(request), steps, "car", Map.of()).orElseThrow().get("car");
        assertEquals(0.0, plan.chargingEnergy().stream().mapToDouble(Double::doubleValue).sum(), 1e-5);
        assertEquals(0.0, plan.feedingEnergy().stream().mapToDouble(Double::doubleValue).sum(), 1e-5);
    }

    @Test
    void alreadyRealizedDirectionSurvivesMidIntervalReoptimization() {
        var steps = List.of(new Step(1800, 3600, E, E, 1, 10, 0));
        var request = new Request("car", E, 0, E, 0, 1000, 1000, 3600, Double.NaN, 1);
        var plan = V2GProfitMaximization.run(List.of(request), steps, "car", Map.of()).orElseThrow().get("car");
        assertEquals(0.0, plan.feedingEnergy().getFirst(), 1e-5);
    }

    @Test
    void negativePricesBuyEnergyInShortDispatchSubsteps() {
        var steps = List.of(new Step(0, 10, E, E, -1, -100, 0),
                new Step(10, 60, E, E, -1, -100, 0));
        var request = new Request("car", 2 * E, 2 * E, 8 * E, 2 * E, E / 10, E / 10, 60, Double.NaN);
        var plan = V2GProfitMaximization.run(List.of(request), steps, "car", Map.of()).orElseThrow().get("car");
        assertEquals(E, plan.chargingEnergy().stream().mapToDouble(Double::doubleValue).sum(), 1e-5);
    }

    @Test
    void mandatoryRecoveryAndImpossibleTargetsAreHandled() {
        var steps = List.of(new Step(0, 3600, E, E, 10, 0));
        var recovery = new Request("car", 0, E, 2 * E, E, 1000, 1000, 3600, E);
        var plan = V2GProfitMaximization.run(List.of(recovery), steps, "car", Map.of()).orElseThrow().get("car");
        assertEquals(E, plan.chargingEnergy().getFirst(), 1e-5);
        var impossible = new Request("car", 0, 0, 2 * E, 2 * E, 1000, 1000, 3600, Double.NaN);
        assertTrue(V2GProfitMaximization.run(List.of(impossible), steps, "car", Map.of()).isEmpty());
    }
}
