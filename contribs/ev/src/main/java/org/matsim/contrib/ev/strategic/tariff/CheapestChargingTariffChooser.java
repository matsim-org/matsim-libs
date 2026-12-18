package org.matsim.contrib.ev.strategic.tariff;

import java.util.Optional;

import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.withinday.WithinDayEvUtils;

/**
 * Compares whole-session costs using a constant average-power estimate, limited
 * by battery headroom and compatible charging power. This is a tariff-choice
 * estimate, not a joint optimization of tariff and charging schedule.
 */
public class CheapestChargingTariffChooser implements ChargingTariffChooser {
    private final ChargingTariffRegistry registry;

    public CheapestChargingTariffChooser(ChargingTariffRegistry registry) {
        this.registry = registry;
    }

    @Override
    public Optional<ChargingTariff> chooseTariff(double now, Person person, ElectricVehicle vehicle,
            ChargerSpecification charger, double expectedEndTime) {
        double endTime = Math.max(now, expectedEndTime);
        double duration = endTime - now;
        double headroom = Math.max(0.0, WithinDayEvUtils.getMaximumSoc(vehicle, 1.0)
                * vehicle.getBattery().getCapacity() - vehicle.getBattery().getCharge());
        double maximumPower = vehicle.getChargingPower().calcChargingPower(charger);
        double power = duration > 0.0 ? Math.min(maximumPower, headroom / duration) : 0.0;
        return registry.getCheapestTariff(person.getId(), charger.getId(), now, endTime, TimeSequence.of(power));
    }
}
