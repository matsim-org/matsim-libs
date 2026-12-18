package org.matsim.contrib.ev.strategic.tariff;

import java.util.function.DoubleUnaryOperator;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;

/**
 * A tariff coupled to an explicitly managed charging service. The customer
 * planner supplies only the current session's desired departure energy (J) and
 * estimated departure time, not its remaining itinerary. The service controls
 * dispatch and may deliver less when physical or shared constraints prevent it.
 */
public interface ManagedChargingTariff extends ChargingTariff {
    /**
     * The target callback is evaluated once when dispatch first starts, with the
     * actual charging-tick time. It must not be evaluated while merely preparing
     * or queueing a session: the live battery may still receive driving events.
     * The departure callback may be evaluated repeatedly and receives the current
     * dispatch time, rather than the time at which the strategy was constructed.
     */
    ChargingStrategy createChargingStrategy(Person person, ElectricVehicle vehicle, Charger charger,
            DoubleUnaryOperator departureEnergyAtStart, DoubleUnaryOperator estimatedEndTime);

    /** Advertised upper bound, not a reservation of shared fleet capacity. */
    default TimeSequence<Double> getMaximumChargingPower_W(Id<Person> personId, Id<Charger> chargerId) {
        return TimeSequence.of(Double.POSITIVE_INFINITY);
    }
}
