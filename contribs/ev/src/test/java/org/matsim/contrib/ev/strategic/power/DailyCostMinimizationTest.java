package org.matsim.contrib.ev.strategic.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.ev.strategic.power.DailyCostMinimization.Solution;

public class DailyCostMinimizationTest {
    @Test
    void advertisedPowerFractionsRemainHardConstraints() {
        var solution = DailyCostMinimization.run(1, 2, List.of(1.0, 10.0), List.of(100.0),
                List.of(0.0, 0.0), 0, 0, 100, 100, List.of(List.of(0, 1)), List.of(0.25, 1.0)).orElseThrow();
        assertValues(List.of(0.25, 0.75), solution.active());
        assertEquals(7.75, solution.cost(), 1e-9);
        assertValues(List.of(100.0), solution.endEnergy());
    }

    @Test
    void cannotOverfillBatteryBeforeFollowingDrive() {
        // Even with fractional charging, the required departure state would be 1700.
        assertTrue(DailyCostMinimization.run(1, 1, List.of(1.0), List.of(900.0),
                List.of(0.0, 900.0), 800.0, 0.0, 1000.0, 800.0, List.of(List.of(0))).isEmpty());
    }

    @Test
    void fractionalChargingMakesBatteryLimitedScheduleFeasible() {
        var solution = DailyCostMinimization.run(1, 1, List.of(9.0), List.of(900.0),
                List.of(0.0, 900.0), 800.0, 0.0, 1000.0, 100.0, List.of(List.of(0))).orElseThrow();
        assertEquals(2.0, solution.cost(), 1e-9);
        assertValues(List.of(200.0 / 900.0), solution.active());
        assertValues(List.of(200.0), solution.chargedEnergy());
        assertValues(List.of(1000.0), solution.endEnergy());
    }

    @Test
    void negativePriceChargingStopsAtBatteryCapacity() {
        var solution = DailyCostMinimization.run(1, 1, List.of(-9.0), List.of(900.0),
                List.of(0.0, 0.0), 800.0, 0.0, 1000.0, 800.0, List.of(List.of(0))).orElseThrow();
        assertEquals(-2.0, solution.cost(), 1e-9);
        assertValues(List.of(200.0 / 900.0), solution.active());
        assertValues(List.of(1000.0), solution.endEnergy());
    }

    @Test
    void emptyExecutableWindowCanBeFeasibleWithoutCharging() {
        var solution = DailyCostMinimization.run(1, 0, List.of(), List.of(100.0),
                List.of(100.0, 100.0), 500.0, 100.0, 1000.0, 300.0, List.of(List.of())).orElseThrow();
        assertEquals(0.0, solution.cost(), 1e-9);
        assertEquals(List.of(400.0), solution.endEnergy());
        assertTrue(solution.active().isEmpty());
    }

    @Test
    void mustChargeEarlyToReachCheaperLaterOpportunity() {
        var solution = DailyCostMinimization.run(2, 3, List.of(5.0, 1.0, 1.0), List.of(100.0, 100.0),
                List.of(0.0, 200.0, 100.0), 150.0, 50.0, 500.0, 50.0,
                List.of(List.of(0), List.of(1, 2))).orElseThrow();
        assertEquals(6.0, solution.cost(), 1e-9);
        assertValues(List.of(250.0, 150.0), solution.endEnergy());
    }

    @Test
    void impossibleTerminalRequirementReturnsInfeasibleRatherThanInvalidInput() {
        assertTrue(DailyCostMinimization.run(1, 1, List.of(1.0), List.of(100.0),
                List.of(0.0, 0.0), 500.0, 0.0, 1000.0, 1100.0, List.of(List.of(0))).isEmpty());
    }

    @Test
    public void testDoNothing() {
        int numberOfActivities = 1;
        int numberOfTimesteps = 1;

        List<Double> price = List.of(55.0); // EUR
        List<Double> gain = List.of(10.0); // kWh

        List<Double> consumption = List.of(0.0, 0.0);

        // we don't require any more energy
        double initialEnergy = 100.0; // kWh
        double minimumEnergy = 0.0; // kWh
        double maximumEnergy = 1000.0; // kWh
        double minimumEndEnergy = 0.0; // kWh

        List<List<Integer>> membership = new LinkedList<>();
        membership.add(List.of(0));

        Optional<Solution> optional = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain, consumption, initialEnergy,
                minimumEnergy, maximumEnergy, minimumEndEnergy, membership);

        assertTrue(optional.isPresent());

        Solution solution = optional.get();

        // no charging took place
        assertEquals(0.0, solution.cost());
        assertEquals(List.of(0.0), solution.chargedEnergy());
        assertEquals(List.of(100.0), solution.endEnergy());
        assertValues(List.of(0.0), solution.active());
    }

    @Test
    public void testDoCharge() {
        int numberOfActivities = 1;
        int numberOfTimesteps = 1;

        List<Double> price = List.of(55.0); // EUR
        List<Double> gain = List.of(14.0); // kWh

        List<Double> consumption = List.of(0.0, 20.0); // consuming in the beginning

        double initialEnergy = 100.0; // kWh
        double minimumEnergy = 90.0; // kWh
        double maximumEnergy = 1000.0; // kWh
        double minimumEndEnergy = 0.0; // kWh

        List<List<Integer>> membership = new LinkedList<>();
        membership.add(List.of(0));

        Optional<Solution> optional = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain, consumption, initialEnergy,
                minimumEnergy, maximumEnergy, minimumEndEnergy, membership);

        assertTrue(optional.isPresent());

        Solution solution = optional.get();

        assertEquals(55.0 * 10.0 / 14.0, solution.cost(), 1e-9);
        assertValues(List.of(10.0), solution.chargedEnergy());
        assertValues(List.of(110.0), solution.endEnergy());
        assertValues(List.of(10.0 / 14.0), solution.active());
    }

    @Test
    public void testChooseFirst() {
        int numberOfActivities = 1;
        int numberOfTimesteps = 2;

        List<Double> price = List.of(44.0, 55.0); // EUR
        List<Double> gain = List.of(14.0); // kWh

        List<Double> consumption = List.of(0.0, 20.0); // consuming in the beginning

        double initialEnergy = 100.0; // kWh
        double minimumEnergy = 90.0; // kWh
        double maximumEnergy = 1000.0; // kWh
        double minimumEndEnergy = 0.0; // kWh

        List<List<Integer>> membership = new LinkedList<>();
        membership.add(List.of(0, 1));

        Optional<Solution> optional = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain, consumption, initialEnergy,
                minimumEnergy, maximumEnergy, minimumEndEnergy, membership);

        assertTrue(optional.isPresent());

        Solution solution = optional.get();

        assertEquals(44.0 * 10.0 / 14.0, solution.cost(), 1e-9);
        assertValues(List.of(10.0), solution.chargedEnergy());
        assertValues(List.of(110.0), solution.endEnergy());
        assertValues(List.of(10.0 / 14.0, 0.0), solution.active());
    }

    @Test
    public void testChooseSecond() {
        int numberOfActivities = 1;
        int numberOfTimesteps = 2;

        List<Double> price = List.of(55.0, 33.0); // EUR
        List<Double> gain = List.of(14.0); // kWh

        List<Double> consumption = List.of(0.0, 20.0); // consuming in the beginning

        double initialEnergy = 100.0; // kWh
        double minimumEnergy = 90.0; // kWh
        double maximumEnergy = 1000.0; // kWh
        double minimumEndEnergy = 0.0; // kWh

        List<List<Integer>> membership = new LinkedList<>();
        membership.add(List.of(0, 1));

        Optional<Solution> optional = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain, consumption, initialEnergy,
                minimumEnergy, maximumEnergy, minimumEndEnergy, membership);

        assertTrue(optional.isPresent());

        Solution solution = optional.get();

        assertEquals(33.0 * 10.0 / 14.0, solution.cost(), 1e-9);
        assertValues(List.of(10.0), solution.chargedEnergy());
        assertValues(List.of(110.0), solution.endEnergy());
        assertValues(List.of(0.0, 10.0 / 14.0), solution.active());
    }

    @Test
    public void testChooseBoth() {
        int numberOfActivities = 1;
        int numberOfTimesteps = 2;

        List<Double> price = List.of(55.0, 33.0); // EUR
        List<Double> gain = List.of(14.0); // kWh

        List<Double> consumption = List.of(0.0, 30.0); // consuming in the beginning

        double initialEnergy = 100.0; // kWh
        double minimumEnergy = 90.0; // kWh
        double maximumEnergy = 1000.0; // kWh
        double minimumEndEnergy = 0.0; // kWh

        List<List<Integer>> membership = new LinkedList<>();
        membership.add(List.of(0, 1));

        Optional<Solution> optional = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain, consumption, initialEnergy,
                minimumEnergy, maximumEnergy, minimumEndEnergy, membership);

        assertTrue(optional.isPresent());

        Solution solution = optional.get();

        assertEquals(33.0 + 55.0 * 6.0 / 14.0, solution.cost(), 1e-9);
        assertValues(List.of(20.0), solution.chargedEnergy());
        assertValues(List.of(120.0), solution.endEnergy());
        assertValues(List.of(6.0 / 14.0, 1.0), solution.active());
    }


    @Test
    public void testMoreComplex() {
        int numberOfActivities = 2;
        int numberOfTimesteps = 6;

        // first three are first activity, next three are second activity
        List<Double> price = List.of(100.0, 50.0, 100.0, 100.0, 100.0, 50.0); // EUR
        List<Double> gain = List.of(50.0, 50.0); // kWh

        double initialEnergy = 100.0; // kWh
        List<Double> consumption = List.of(20.0, 70.0, 70.0); // consuming in the beginning

        double minimumEnergy = 20.0; // kWh
        double maximumEnergy = 1000.0; // kWh
        double minimumEndEnergy = 0.0; // kWh

        List<List<Integer>> membership = new LinkedList<>();
        membership.add(List.of(0, 1, 2));
        membership.add(List.of(3, 4, 5));

        Optional<Solution> optional = DailyCostMinimization.run(numberOfActivities, numberOfTimesteps, price, gain, consumption, initialEnergy,
                minimumEnergy, maximumEnergy, minimumEndEnergy, membership);

        assertTrue(optional.isPresent());

        Solution solution = optional.get();

        assertEquals(80.0, solution.cost(), 1e-9);
        assertEquals(80.0, solution.chargedEnergy().stream().mapToDouble(Double::doubleValue).sum(), 1e-9);
        // Both cheap intervals have the same price: either allocation is optimal,
        // provided the first activity supplies enough energy to reach the second.
        assertTrue(solution.chargedEnergy().get(0) >= 10.0 - 1e-9);
        assertTrue(solution.chargedEnergy().get(0) <= 50.0 + 1e-9);
        assertEquals(90.0, solution.endEnergy().get(1), 1e-9);
        for (int t : List.of(0, 2, 3, 4)) {
            assertEquals(0.0, solution.active().get(t), 1e-9);
        }
        solution.active().forEach(fraction -> assertTrue(fraction >= -1e-9 && fraction <= 1.0 + 1e-9));
    }

    private static void assertValues(List<Double> expected, List<Double> actual) {
        assertEquals(expected.size(), actual.size());
        for (int k = 0; k < expected.size(); k++) {
            assertEquals(expected.get(k), actual.get(k), 1e-9);
        }
    }
}
