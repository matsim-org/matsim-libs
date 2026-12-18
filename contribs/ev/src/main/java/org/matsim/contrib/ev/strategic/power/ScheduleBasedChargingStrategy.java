package org.matsim.contrib.ev.strategic.power;

import org.matsim.contrib.ev.charging.TimeSequence;

import com.google.common.base.Preconditions;

public class ScheduleBasedChargingStrategy extends DynamicChargingStrategy {
    private final PowerScheduler scheduler;
    private final double chargeTimeStep;

    private TimeSequence<Double> activeSchedule_W = null;

    public ScheduleBasedChargingStrategy(PowerScheduler scheduler, double chargeTimeStep) {
        this.scheduler = scheduler;
        this.chargeTimeStep = chargeTimeStep;
    }

    @Override
    public double getPower(double now, double chargeTimeStep) {
        return activeSchedule_W(now).at(now);
    }

    private TimeSequence<Double> activeSchedule_W(double now) {
        if (activeSchedule_W == null) {
            TimeSequence<Double> schedule = scheduler.schedule(now);
            TimeSequence.assertInterval(schedule, chargeTimeStep);
            activeSchedule_W = schedule;
        }

        return Preconditions.checkNotNull(activeSchedule_W);
    }
}
