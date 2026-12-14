package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.contrib.ev.infrastructure.Charger;

/**
 * TODO: We can have two different implementations for leg and activity-based to reduce memory footprint
 */
public class DefaultChargingSlot implements ChargingSlot {
    private final Activity startActivity;
    private final Activity endActivity;

    private final Leg leg;
    private final double duration;

    private final Charger charger;

    public DefaultChargingSlot(Activity starActivity, Activity endActivity, Charger charger) {
        this.startActivity = starActivity;
        this.endActivity = endActivity;
        this.charger = charger;

        this.leg = null;
        this.duration = 0.0;
    }

    public DefaultChargingSlot(Leg leg, double duration, Charger charger) {
        this.leg = leg;
        this.duration = duration;
        this.charger = charger;

        this.startActivity = null;
        this.endActivity = null;
    }

    @Override
    public Activity getStartActivity() {
        return startActivity;
    }

    @Override
    public Activity getEndActivity() {
        return endActivity;
    }

    @Override
    public Leg getLeg() {
        return leg;
    }

    @Override
    public double getDuration() {
        return duration;
    }

    @Override
    public Charger getCharger() {
        return charger;
    }

    @Override
    public boolean isLegBased() {
        return duration > 0.0;
    }
}
