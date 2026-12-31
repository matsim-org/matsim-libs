package org.matsim.contrib.ev.strategic.propagation;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotFactory;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;

/** An activity-based charging slot continued from the previous iteration. */
public final class ContinuedSlot extends StrategicChargingSlotFactory.ActivityBasedSlot {
    public ContinuedSlot(Activity start, Activity end, Charger charger, ChargingPlanActivity activity) {
        super(start, end, charger, activity);
    }
}
