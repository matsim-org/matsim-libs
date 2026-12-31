package org.matsim.contrib.ev.strategic.power;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.WithinDayEvUtils;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;

public class MyopicSmartPowerStrategy implements PowerStrategy {
    static public final String NAME = "myopic";

    private final ChargingStrategyResolver chargingStrategyResolver;

    public MyopicSmartPowerStrategy(double chargeTimeStep,
            ChargingTariffRegistry tariffRegistry) {
        this.chargingStrategyResolver = new ChargingStrategyResolver(tariffRegistry, chargeTimeStep);
    }

    @Override
    public ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle,
            ChargingSlot slot, ChargingAgentContext context, PowerInformation information) {
        return chargingStrategyResolver.resolve(person, vehicle, slot,
                t -> WithinDayEvUtils.getMaximumSoc(vehicle, 1.0) * vehicle.getBattery().getCapacity(),
                t -> context.estimateDepartureTime(t).seconds());
    }

    @Override
    public PowerInformation apply(Person person, Plan plan, ChargingPlan chargingPlan) {
        return new Information();
    }

    @Override
    public Class<? extends PowerInformation> getInformationType() {
        return Information.class;
    }

    static public class Information extends PowerInformation {
        public Information() {
            super(NAME);
        }

        @Override
        public PowerInformation copy() {
            return new Information();
        }
    }
}
