package org.matsim.contrib.ev.strategic.power;

import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;

public class MinMaxChargingStrategy extends DynamicChargingStrategy {
    private final ElectricVehicle vehicle;
    private final ChargerSpecification charger;

    private final double lowerBoundEnergy;
    private final double upperBoundEnergy;

    public MinMaxChargingStrategy(ElectricVehicle vehicle, ChargerSpecification charger, double lowerBoundEnergy,
            double upperBoundEnergy) {
        this.vehicle = vehicle;
        this.charger = charger;

        this.lowerBoundEnergy = lowerBoundEnergy;
        this.upperBoundEnergy = upperBoundEnergy;
    }

    @Override
    public double getPower(double now, double chargeTimeStep) {
        double currentEnergy = vehicle.getBattery().getCharge();

        if (currentEnergy < lowerBoundEnergy) {
            return vehicle.getChargingPower().calcChargingPower(charger);
        } else if (currentEnergy > upperBoundEnergy) {
            return -ElectricFleetUtils.calculateMaximumFeedingPower(vehicle, charger);
        } else {
            return 0.0;
        }
    }


    @Override
    public double calcRemainingEnergyToCharge(double now) {
        double currentEnergy = vehicle.getBattery().getCharge();

        if (currentEnergy < lowerBoundEnergy) {
            return Math.max(0.0, lowerBoundEnergy - currentEnergy);
        } else if (currentEnergy > upperBoundEnergy) {
            return Math.min(0.0, upperBoundEnergy - currentEnergy);
        } else {
            return 0.0;
        }
    }
}
