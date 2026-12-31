package org.matsim.contrib.ev.strategic.power;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;

public class MinMaxPowerStrategy implements PowerStrategy {
    static public final String NAME = "minmax";

    public ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle, ChargingSlot slot, ChargingAgentContext context, PowerInformation information_) {
        Information information = (Information) information_;

        double capacity = vehicle.getBattery().getCapacity();

        double lowerBoundEnergy = information.lowerBoundSoc * capacity;
        double upperBoundEnergy = information.upperBoundSoc * capacity;

        return new MinMaxChargingStrategy(vehicle, slot.getCharger().getSpecification(), lowerBoundEnergy, upperBoundEnergy);
    }

    public PowerInformation apply(Person person, Plan plan, ChargingPlan chargingPlan) {
        // TODO BIDI: Using defaults here, get from person attributes?
        return new Information();
    }

    @Override
    public Class<? extends PowerInformation> getInformationType() {
        return Information.class;
    }

    static public class Information extends PowerInformation {
        public double lowerBoundSoc = 0.0;
        public double upperBoundSoc = 1.0;

        public Information() {
            super(NAME);
        }

        @Override
        public Information copy() {
            Information copy = new Information();
            copy.lowerBoundSoc = lowerBoundSoc;
            copy.upperBoundSoc = upperBoundSoc;
            return copy;
        }
    }
}
