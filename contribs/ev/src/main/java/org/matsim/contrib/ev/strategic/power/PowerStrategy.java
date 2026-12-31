package org.matsim.contrib.ev.strategic.power;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;

public interface PowerStrategy {
    ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle,
            ChargingSlot slot, ChargingAgentContext context, PowerInformation information);

    PowerInformation apply(Person person, Plan plan, ChargingPlan chargingPlan);

    Class<? extends PowerInformation> getInformationType();
}
