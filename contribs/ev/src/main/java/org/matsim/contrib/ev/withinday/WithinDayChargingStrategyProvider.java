package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.ChargingListener;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;

/**
 * Creates power control and optional charging notifications for an executable
 * charging attempt. Both within-day engines use this provider. The context
 * supplies planning information and departure estimates, not simulation-agent
 * movement or state-changing capabilities.
 */
public interface WithinDayChargingStrategyProvider {
    ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle, ChargingSlot slot,
            ChargingAgentContext context);

    /** Returns the attempt's listener, or {@code null} if none is needed. */
    ChargingListener createChargingListener(double now, Person person, ElectricVehicle vehicle, ChargingSlot slot,
            ChargingAgentContext context);
}
