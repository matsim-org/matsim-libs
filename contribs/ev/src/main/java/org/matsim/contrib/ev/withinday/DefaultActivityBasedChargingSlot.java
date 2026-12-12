package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.contrib.ev.infrastructure.Charger;

public class DefaultActivityBasedChargingSlot implements ChargingSlot {
    private final Activity startActivity;
    private final Activity endActivity;
    private final Charger charger;

    public DefaultActivityBasedChargingSlot(Activity starActivity, Activity endActivity, Charger charger) {
        this.startActivity = starActivity;
        this.endActivity = endActivity;
        this.charger = charger;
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
        return null;
    }

    @Override
    public double getDuration() {
        return 0.0;
    }

    @Override
    public Charger getCharger() {
        return charger;
    }

    @Override
    public boolean isLegBased() {
        return false;
    }
}
