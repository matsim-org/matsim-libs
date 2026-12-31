package org.matsim.contrib.ev.strategic.tariff;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.reservation.AdvanceReservationEvent;
import org.matsim.vehicles.Vehicle;

/** Observes actual customer bills, before iteration-lagged tariffs update their prices. */
public interface ChargingCostListener {
    default void recordChargingCost(Id<Person> personId, Id<Vehicle> vehicleId, Id<Charger> chargerId,
            ChargingTariff tariff, double startTime, double endTime, TimeSequence<Double> power_W, double cost) {
    }

    default void recordReservationCost(AdvanceReservationEvent event, double cost) {
    }

    default void finishCosts(double simulationEndTime) {
    }
}
