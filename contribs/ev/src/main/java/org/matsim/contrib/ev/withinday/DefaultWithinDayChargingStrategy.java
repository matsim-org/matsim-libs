package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.ChargingListener;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;

/**
 * This charging strategy makes vehicles *not* unplug automatically at a
 * charger. Instead, the vehicles remain plugged until they get unplugged by the
 * owner. Furthermore, vehicles are only charged up to a maximum SoC that can be
 * configured per vehicle.
 *
 * This remains the default behavior supplied by {@link Provider}.
 * {@link WithinDayChargingStrategyProvider} allows other power-control policies
 * and listeners to be selected for individual charging attempts.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class DefaultWithinDayChargingStrategy implements ChargingStrategy {
    private final ChargerSpecification charger;
    private final ElectricVehicle ev;

    private final double maximumEnergy;

    public DefaultWithinDayChargingStrategy(ChargerSpecification charger, ElectricVehicle ev) {
        this.charger = charger;
        this.ev = ev;

        maximumEnergy = WithinDayEvUtils.getMaximumSoc(ev, 1.0) * ev.getBattery().getCapacity();
    }

    @Override
    public double calcRemainingEnergyToCharge(double now) {
        return Math.max(0.0, maximumEnergy - ev.getBattery().getCharge());
    }

    @Override
    public double calcRemainingTimeToCharge(double now) {
        return Double.POSITIVE_INFINITY;
    }

    @Override
    public boolean isChargingCompleted(double now) {
        return false;
    }

    @Override
    public double getPower(double now, double chargeTimeStep) {
        return ev.getChargingPower().calcChargingPower(charger);
    }

    static public class Provider implements WithinDayChargingStrategyProvider {
        @Override
        public ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle,
                ChargingSlot slot, ChargingAgentContext context) {
            return new DefaultWithinDayChargingStrategy(slot.getCharger().getSpecification(), vehicle);
        }

        @Override
        public ChargingListener createChargingListener(double now, Person person, ElectricVehicle vehicle,
                ChargingSlot slot, ChargingAgentContext context) {
            return null;
        }
    }
}
