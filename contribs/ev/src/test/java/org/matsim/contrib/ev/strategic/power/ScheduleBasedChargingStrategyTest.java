package org.matsim.contrib.ev.strategic.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.ev.charging.TimeSequence;

class ScheduleBasedChargingStrategyTest {
    @Test
    void testAlignedChargingIdlingAndFeedingIntervals() {
        var schedule = TimeSequence.readDouble("0.0;120=1000.0;180=0.0;240=-500.0;300=0.0");
        var strategy = new ScheduleBasedChargingStrategy(now -> schedule, 60.0);

        assertEquals(0.0, strategy.getPower(60.0, 60.0));
        assertEquals(1000.0, strategy.getPower(120.0, 60.0));
        assertEquals(0.0, strategy.getPower(180.0, 60.0));
        assertEquals(-500.0, strategy.getPower(240.0, 60.0));
        assertEquals(0.0, strategy.getPower(300.0, 60.0));
        assertEquals(0.0, strategy.getPower(360.0, 60.0));
    }

    @Test
    void testOffGridBreakpointsAreRejectedOnEveryQuery() {
        for (double breakpoint : List.of(17.5, 59.0, 61.0)) {
            var schedule = TimeSequence.builder(0.0).breakpoint(breakpoint, 1000.0).build();
            var strategy = new ScheduleBasedChargingStrategy(now -> schedule, 60.0);
            assertThrows(IllegalStateException.class, () -> strategy.getPower(0.0, 60.0));
            assertThrows(IllegalStateException.class, () -> strategy.getPower(60.0, 60.0),
                    "A failed initialization must not leave an executable invalid schedule");
        }
    }

    @Test
    void testSchedulingUsesFirstPowerQueryTimeAndQueriesDoNotRescheduleOrConsumeIt() {
        List<Double> schedulingTimes = new ArrayList<>();
        var strategy = new ScheduleBasedChargingStrategy(now -> {
            schedulingTimes.add(now);
            return TimeSequence.slotBuilder(0.0).slot(120.0, 240.0, 1000.0).build();
        }, 60.0);

        assertEquals(List.of(), schedulingTimes);
        assertEquals(1000.0, strategy.getPower(180.0, 60.0));
        assertEquals(0.0, strategy.getPower(240.0, 60.0));
        assertEquals(1000.0, strategy.getPower(180.0, 60.0));
        assertEquals(List.of(180.0), schedulingTimes);
    }

    @Test
    void testConstantAndEmptySchedulesAreValid() {
        for (double power : List.of(0.0, 1000.0)) {
            var strategy = new ScheduleBasedChargingStrategy(now -> TimeSequence.of(power), 60.0);
            assertEquals(power, strategy.getPower(0.0, 60.0));
            assertEquals(power, strategy.getPower(120.0, 60.0));
        }
    }
}
