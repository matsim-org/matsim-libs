package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.contrib.ev.infrastructure.Charger;

import jakarta.annotation.Nullable;

/**
 * Constructs executable slots while allowing extensions to carry opportunity
 * metadata across replacements. Use the injected factory rather than directly
 * constructing default slots when extension-specific metadata must be retained.
 */
public interface ChargingSlotFactory {
    /** Pass null for initial/alternative when there is no originating slot/proposal. */
    ChargingSlot createLegBased(Leg leg, double duration, Charger charger, @Nullable ChargingSlot initial,
            @Nullable ChargingAlternative alternative);

    ChargingSlot createActivityBased(Activity startActivity, Activity endActivity, Charger charger,
            @Nullable ChargingSlot initial, @Nullable ChargingAlternative alternative);
}
