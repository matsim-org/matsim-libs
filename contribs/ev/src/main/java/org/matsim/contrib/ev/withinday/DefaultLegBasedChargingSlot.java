package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.contrib.ev.infrastructure.Charger;

public class DefaultLegBasedChargingSlot implements ChargingSlot {
    private final Leg leg;
    private final double duration;
    private final Charger charger;

    public DefaultLegBasedChargingSlot(Leg leg, double duration, Charger charger) {
        this.leg = leg;
        this.duration = duration;
        this.charger = charger;
    }

    @Override
    public Activity getStartActivity() {
        return null;
    }

    @Override
    public Activity getEndActivity() {
        return null;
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
        return true;
    }
}
