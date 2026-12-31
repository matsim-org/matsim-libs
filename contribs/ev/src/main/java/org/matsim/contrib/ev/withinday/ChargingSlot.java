package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.contrib.ev.infrastructure.Charger;

import jakarta.annotation.Nullable;

/**
 * A charging slot represents when an agent intends to charge during the day.
 * Charging slots can be leg-based and activity-based. See ChargingSlotFinder
 * for more information.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public interface ChargingSlot {
    @Nullable
    Activity getStartActivity();

    @Nullable
    Activity getEndActivity();

    @Nullable
    Leg getLeg();

    double getDuration();

    Charger getCharger();

    boolean isLegBased();
}
