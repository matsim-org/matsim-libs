package org.matsim.contrib.ev.strategic.tariff;

import java.util.Optional;

import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;

/** Chooses a tariff before committing to an online charging alternative. */
public interface ChargingTariffChooser {
    /** Empty means the charger has no eligible tariff and must not be selected. */
    Optional<ChargingTariff> chooseTariff(double now, Person person, ElectricVehicle vehicle,
            ChargerSpecification charger, double expectedEndTime);
}
