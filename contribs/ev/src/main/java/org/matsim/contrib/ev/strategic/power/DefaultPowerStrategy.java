package org.matsim.contrib.ev.strategic.power;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.DefaultWithinDayChargingStrategy;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;

public class DefaultPowerStrategy implements PowerStrategy {
    static public final String NAME = "default";

    @Override
    public ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle,
            ChargingSlot slot, ChargingAgentContext context, PowerInformation information) {
        return new DefaultWithinDayChargingStrategy(slot.getCharger().getSpecification(), vehicle);
    }

    @Override
    public PowerInformation apply(Person person, Plan plan, ChargingPlan chargingPlan) {
        return null;
    }

    @Override
    public Class<? extends PowerInformation> getInformationType() {
        return null;
    }
}
