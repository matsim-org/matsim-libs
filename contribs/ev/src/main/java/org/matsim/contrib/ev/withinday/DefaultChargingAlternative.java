package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;

public class DefaultChargingAlternative implements ChargingAlternative {
    private final Id<Charger> chargerId;
    private final double duration;

    public DefaultChargingAlternative(Id<Charger> chargerId, double duration) {
        this.chargerId = chargerId;
        this.duration = duration;
    }

    public DefaultChargingAlternative(Id<Charger> chargerId) {
        this.chargerId = chargerId;
        this.duration = 0.0;
    }

    @Override
    public Id<Charger> getCharger() {
        return chargerId;
    }

    @Override
    public double getDuration() {
        return duration;
    }

    @Override
    public boolean isLegBased() {
        return duration > 0.0;
    }
}
