package org.matsim.contrib.ev.strategic.tariff;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;

public interface ChargingTariff {
    Id<ChargingTariff> getId();

    boolean checkAvailability(Id<Person> personId, Id<Charger> chargerId);

    double calculateChargingCost(Id<Person> personId, Id<Charger> charger, double startTime, double endTime,
            TimeSequence<Double> power_W);

    TimeSequence<Double> getChargingPrice_kWh(Id<Person> personId, Id<Charger> chargerId);

	double calculateReservationCost(Id<Person> personId, Id<Charger> charger, double duration);
}
