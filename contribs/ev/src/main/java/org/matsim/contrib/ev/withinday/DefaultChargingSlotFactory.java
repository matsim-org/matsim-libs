package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.contrib.ev.infrastructure.Charger;

public class DefaultChargingSlotFactory implements ChargingSlotFactory {
    @Override
    public ChargingSlot createLegBased(Leg leg, double duration, Charger charger, ChargingSlot initial,
            ChargingAlternative alternative) {
        return new DefaultLegBasedChargingSlot(leg, duration, charger);
    }

    @Override
    public ChargingSlot createActivityBased(Activity startActivity, Activity endActivity, Charger charger,
            ChargingSlot initial, ChargingAlternative alternative) {
        return new DefaultActivityBasedChargingSlot(startActivity, endActivity, charger);
    }
}
