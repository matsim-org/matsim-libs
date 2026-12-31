package org.matsim.contrib.ev.strategic.scoring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.strategic.scoring.ChargingPlanScoring.PowerTracker;
import org.matsim.contrib.ev.strategic.tariff.ChargingCostHelper;

class PowerTrackerTest {
    @Test
    void testConsecutiveFullTransfersAtConstantPower() {
        PowerTracker tracker = new PowerTracker(60.0);
        tracker.process(60.0, 60_000.0);
        tracker.process(120.0, 60_000.0);

        TimeSequence<Double> power_W = tracker.finish();
        assertEquals(0.0, power_W.at(59.0), 1e-6);
        assertEquals(120_000.0, energy_J(power_W, 60.0, 180.0), 1e-6);
        assertEquals(1000.0, power_W.at(119.0), 1e-6);
        assertEquals(1000.0, power_W.at(120.0), 1e-6);
        assertEquals(1000.0, power_W.at(179.0), 1e-6);
        assertEquals(0.0, power_W.at(180.0), 1e-6);
    }

    @Test
    void testSingleEventRepresentsTheWholeFollowingInterval() {
        PowerTracker tracker = new PowerTracker(60.0);
        tracker.process(60.0, 60_000.0);
        var power = tracker.finish();

        assertEquals(60_000.0, energy_J(power, 60.0, 120.0), 1e-6);
        assertEquals(0.0, power.at(59.0));
        assertEquals(1000.0, power.at(60.0));
        assertEquals(0.0, power.at(120.0));
    }

    @Test
    void testIdleGapDoesNotEraseThePrecedingInterval() {
        PowerTracker tracker = new PowerTracker(60.0);
        tracker.process(60.0, 60_000.0);
        tracker.process(240.0, 30_000.0);
        var power = tracker.finish();

        assertEquals(1000.0, power.at(60.0));
        assertEquals(1000.0, power.at(119.0));
        assertEquals(0.0, power.at(120.0));
        assertEquals(0.0, power.at(239.0));
        assertEquals(500.0, power.at(240.0));
        assertEquals(0.0, power.at(300.0));
        assertEquals(90_000.0, energy_J(power, 0.0, 300.0), 1e-6);
    }

    @Test
    void testPartialDeliveryAndFeedingUseConstantRealizedIntervalPower() {
        PowerTracker tracker = new PowerTracker(60.0);
        tracker.process(0.0, 60_000.0);
        tracker.process(60.0, 30_000.0);
        tracker.process(120.0, -15_000.0);
        var power = tracker.finish();

        assertEquals(1000.0, power.at(0.0));
        assertEquals(500.0, power.at(60.0));
        assertEquals(500.0, power.at(119.0));
        assertEquals(-250.0, power.at(120.0));
        assertEquals(0.0, power.at(180.0));
        assertEquals(75_000.0, energy_J(power, 0.0, 180.0), 1e-6);
    }

    @Test
    void testPriceChangeInsideTheForwardInterval() {
        PowerTracker tracker = new PowerTracker(60.0);
        tracker.process(60.0, 30_000.0);
        var price = TimeSequence.readDouble("0.2;77.5=0.8");

        double expectedCost = 500.0 * (17.5 * 0.2 + 42.5 * 0.8) / 3_600_000.0;
        assertEquals(expectedCost,
                ChargingCostHelper.calculateChargingCost(60.0, 120.0, tracker.finish(), price), 1e-12);
    }

    @Test
    void testNoTransfersProducesZeroPower() {
        var power = new PowerTracker(60.0).finish();
        assertEquals(0, power.size());
        assertEquals(0.0, power.baseValue());
    }

    @Test
    void testOffGridEventIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PowerTracker(60.0).process(59.0, 60_000.0));
    }

    private static double energy_J(TimeSequence<Double> power_W, double startTime, double endTime) {
        return power_W.slots(startTime, endTime).stream()
                .mapToDouble(slot -> slot.duration() * slot.value())
                .sum();
    }
}
