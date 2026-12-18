package org.matsim.contrib.ev.smart;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.strategic.tariff.ChargingCostHelper;

class MyopicChargingCostMinimizerTest {
    private static final double DT = 60.0;
    private static final double POWER = 10.0;

    @Test
    void atOrAboveTargetDoesNotCharge() {
        var minimizer = minimizer(TimeSequence.of(1.0), 600.0, Double.POSITIVE_INFINITY);
        for (double energy : new double[] {600.0, 700.0}) {
            assertTrue(minimizer.solve(energy, 0.0, 180.0).empty());
        }
    }

    @Test
    void constantPriceUsesEarliestIntervalsAndStopsExactlyAtTarget() {
        var schedule = minimizer(TimeSequence.of(1.0), 1200.0, Double.POSITIVE_INFINITY)
                .solve(0.0, 0.0, 240.0);
        assertSchedule(schedule, 0.0, 240.0, 1200.0);
        assertEquals(POWER, schedule.at(0.0));
        assertEquals(POWER, schedule.at(60.0));
        assertEquals(0.0, schedule.at(120.0));
    }

    @Test
    void cheapestIntervalsAreSelectedAndReturnedInChronologicalOrder() {
        var price = TimeSequence.readDouble("3.0;60=1.0;120=2.0");
        var schedule = minimizer(price, 900.0, Double.POSITIVE_INFINITY).solve(0.0, 0.0, 180.0);
        assertSchedule(schedule, 0.0, 180.0, 900.0);
        assertEquals(0.0, schedule.at(0.0));
        assertEquals(10.0, schedule.at(60.0));
        assertEquals(5.0, schedule.at(120.0));
        assertCost(schedule, price, 0.0, 180.0, 1200.0 / EvUnits.J_PER_kWh);
    }

    @Test
    void partialTargetReducesPowerInsteadOfShorteningInterval() {
        var schedule = minimizer(TimeSequence.of(1.0), 450.0, Double.POSITIVE_INFINITY)
                .solve(300.0, 0.0, 120.0);
        assertSchedule(schedule, 0.0, 120.0, 150.0);
        assertEquals(2.5, schedule.at(0.0));
        assertEquals(0.0, schedule.at(60.0));
    }

    @Test
    void budgetAccumulatesAcrossIntervalsInMonetaryUnits() {
        var price = TimeSequence.of(2.0);
        double budget = 1800.0 / EvUnits.J_PER_kWh;
        var schedule = minimizer(price, 3000.0, budget).solve(0.0, 0.0, 240.0);
        assertSchedule(schedule, 0.0, 240.0, 900.0);
        assertEquals(10.0, schedule.at(0.0));
        assertEquals(5.0, schedule.at(60.0), 1e-9);
        assertEquals(0.0, schedule.at(120.0));
        assertCost(schedule, price, 0.0, 240.0, budget);
    }

    @Test
    void smallerEnergyConstraintWinsOverBudget() {
        var price = TimeSequence.of(2.0);
        var schedule = minimizer(price, 300.0, 1200.0 / EvUnits.J_PER_kWh)
                .solve(0.0, 0.0, 180.0);
        assertSchedule(schedule, 0.0, 180.0, 300.0);
        assertEquals(5.0, schedule.at(0.0));
        assertCost(schedule, price, 0.0, 180.0, 600.0 / EvUnits.J_PER_kWh);
    }

    @Test
    void zeroBudgetAllowsMultipleFreeIntervalsButNotPaidOnes() {
        var price = TimeSequence.readDouble("2.0;60=0.0;180=2.0");
        var schedule = minimizer(price, 1800.0, 0.0).solve(0.0, 0.0, 240.0);
        assertSchedule(schedule, 0.0, 240.0, 1200.0);
        assertEquals(0.0, schedule.at(0.0));
        assertEquals(POWER, schedule.at(60.0));
        assertEquals(POWER, schedule.at(120.0));
        assertEquals(0.0, schedule.at(180.0));
        assertCost(schedule, price, 0.0, 240.0, 0.0);
    }

    @Test
    void zeroBudgetWithPositivePricesDeliversNoEnergy() {
        var schedule = minimizer(TimeSequence.of(1.0), 1200.0, 0.0).solve(0.0, 0.0, 120.0);
        assertSchedule(schedule, 0.0, 120.0, 0.0);
    }

    @Test
    void negativePricesFundEarlierPurchasesUnderNetBudget() {
        var price = TimeSequence.readDouble("1.0;60=-1.0");
        var schedule = minimizer(price, 1200.0, 0.0).solve(0.0, 0.0, 120.0);
        assertSchedule(schedule, 0.0, 120.0, 1200.0);
        assertCost(schedule, price, 0.0, 120.0, 0.0);
    }

    @Test
    void negativePricesDoNotCauseChargingAboveTarget() {
        var price = TimeSequence.readDouble("-1.0;60=-3.0;120=-2.0");
        var schedule = minimizer(price, 300.0, 0.0).solve(0.0, 0.0, 180.0);
        assertSchedule(schedule, 0.0, 180.0, 300.0);
        assertEquals(0.0, schedule.at(0.0));
        assertEquals(5.0, schedule.at(60.0));
        assertEquals(0.0, schedule.at(120.0));
        assertCost(schedule, price, 0.0, 180.0, -900.0 / EvUnits.J_PER_kWh);
    }

    @Test
    void nonGridPricesAreIntegratedNotSampledAtIntervalStart() {
        // First interval starts free but averages 6/kWh; the second costs only 2/kWh.
        var price = TimeSequence.readDouble("0.0;15=8.0;60=2.0");
        var schedule = minimizer(price, 600.0, Double.POSITIVE_INFINITY).solve(0.0, 0.0, 120.0);
        assertSchedule(schedule, 0.0, 120.0, 600.0);
        assertEquals(0.0, schedule.at(0.0));
        assertEquals(POWER, schedule.at(60.0));
        assertCost(schedule, price, 0.0, 120.0, 1200.0 / EvUnits.J_PER_kWh);
    }

    @Test
    void priceSlotSpanningSeveralIntervalsAccountsForBothPartialEnds() {
        // Full-power costs in J * currency/kWh: 900, 600, 600, 900.
        var price = TimeSequence.readDouble("2.0;150=1.0;330=2.0");
        var schedule = minimizer(price, 1500.0, Double.POSITIVE_INFINITY).solve(0.0, 120.0, 360.0);
        assertSchedule(schedule, 120.0, 360.0, 1500.0);
        assertEquals(5.0, schedule.at(120.0));
        assertEquals(POWER, schedule.at(180.0));
        assertEquals(POWER, schedule.at(240.0));
        assertEquals(0.0, schedule.at(300.0));
        assertCost(schedule, price, 120.0, 360.0, 1650.0 / EvUnits.J_PER_kWh);
    }

    @Test
    void budgetUsesAllPriceChangesInsideAnIntervalAndWholeFinalInterval() {
        var price = TimeSequence.readDouble("1.0;135=3.0;150=2.0");
        // [120,180) costs (15*1 + 15*3 + 30*2) * 10 / J_PER_kWh at full power.
        double budget = 600.0 / EvUnits.J_PER_kWh;
        var schedule = minimizer(price, 600.0, budget).solve(0.0, 120.0, 121.0);
        assertSchedule(schedule, 120.0, 180.0, 300.0);
        assertEquals(5.0, schedule.at(120.0), 1e-9);
        assertCost(schedule, price, 120.0, 180.0, budget);
    }

    @Test
    void nonGridArrivalRoundsForwardAndMidIntervalDepartureIncludesWholeInterval() {
        var schedule = minimizer(TimeSequence.of(1.0), 3000.0, Double.POSITIVE_INFINITY)
                .solve(0.0, 61.0, 181.0);
        assertSchedule(schedule, 120.0, 240.0, 1200.0);
        assertEquals(POWER, schedule.at(120.0));
        assertEquals(POWER, schedule.at(180.0));
    }

    @Test
    void noExecutableTickReturnsEmptySchedule() {
        var minimizer = minimizer(TimeSequence.of(1.0), 600.0, Double.POSITIVE_INFINITY);
        assertTrue(minimizer.solve(0.0, 120.0, 120.0).empty());
        assertTrue(minimizer.solve(0.0, 61.0, 90.0).empty());
        assertTrue(minimizer.solve(0.0, 61.0, 120.0).empty());
    }

    @Test
    void insufficientWindowReturnsPartialFulfillment() {
        var schedule = minimizer(TimeSequence.of(1.0), 3000.0, Double.POSITIVE_INFINITY)
                .solve(0.0, 0.0, 120.0);
        assertSchedule(schedule, 0.0, 120.0, 1200.0);
    }

    @Test
    void repeatedCallsDoNotShareEnergyOrBudgetState() {
        var minimizer = minimizer(TimeSequence.of(1.0), 900.0, 1000.0 / EvUnits.J_PER_kWh);
        var first = minimizer.solve(0.0, 0.0, 180.0);
        assertSchedule(first, 0.0, 180.0, 900.0);
        assertSchedule(minimizer.solve(600.0, 0.0, 180.0), 0.0, 180.0, 300.0);
        assertSchedule(minimizer.solve(0.0, 0.0, 180.0), 0.0, 180.0, 900.0);
        assertSchedule(first, 0.0, 180.0, 900.0);
    }

    @Test
    void zeroPowerDeliversNoEnergy() {
        var schedule = new MyopicChargingCostMinimizer(TimeSequence.of(1.0), 0.0, 600.0,
                Double.POSITIVE_INFINITY, DT).solve(0.0, 0.0, 120.0);
        assertSchedule(schedule, 0.0, 120.0, 0.0);
    }

    private static MyopicChargingCostMinimizer minimizer(TimeSequence<Double> price, double target, double budget) {
        return new MyopicChargingCostMinimizer(price, POWER, target, budget, DT);
    }

    private static void assertSchedule(TimeSequence<Double> schedule, double start, double end, double energy) {
        assertTrue(TimeSequence.verifyInterval(schedule, DT));
        assertEquals(0.0, schedule.baseValue());
        assertEquals(0.0, schedule.at(start - DT));
        assertEquals(0.0, schedule.at(end));
        assertEquals(energy, schedule.slots(start, end).stream()
                .mapToDouble(s -> s.duration() * s.value()).sum(), 1e-8);
        schedule.slots(start, end).forEach(s -> assertTrue(s.value() >= 0.0 && s.value() <= POWER));
    }

    private static void assertCost(TimeSequence<Double> schedule, TimeSequence<Double> price,
            double start, double end, double expected) {
        assertEquals(expected, ChargingCostHelper.calculateChargingCost(start, end, schedule, price), 1e-12);
    }
}
