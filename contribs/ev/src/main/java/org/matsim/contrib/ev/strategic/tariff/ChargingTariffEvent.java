package org.matsim.contrib.ev.strategic.tariff;

import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.HasPersonId;
import org.matsim.api.core.v01.events.HasVehicleId;
import org.matsim.api.core.v01.population.Person;
import org.matsim.vehicles.Vehicle;

/**
 * Tariff selected for a vehicle's charging session. The customer is billing
 * metadata, not necessarily a person present on the charger's partition (for
 * example during overnight charging), so this event is vehicle-scoped rather
 * than implementing {@link HasPersonId}.
 */
public class ChargingTariffEvent extends Event implements HasVehicleId {
    static public final String EVENT_TYPE = "sevc:tariff";

    static public final String ATTRIBUTE_TARIFF = "tariff";

    private final Id<Person> personId;
    private final Id<Vehicle> vehicleId;
    private final Id<ChargingTariff> tariffId;

    public ChargingTariffEvent(double now, Id<Person> personId, Id<Vehicle> vehicleId, Id<ChargingTariff> tariffId) {
        super(now);

        this.personId = personId;
        this.vehicleId = vehicleId;
        this.tariffId = tariffId;
    }

    @Override
    public String getEventType() {
        return EVENT_TYPE;
    }

    @Override
    public Id<Vehicle> getVehicleId() {
        return vehicleId;
    }

    public Id<Person> getPersonId() {
        return personId;
    }

    public Id<ChargingTariff> getTariffId() {
        return tariffId;
    }

    @Override
    public Map<String, String> getAttributes() {
        Map<String, String> attributes = super.getAttributes();
        attributes.put(HasPersonId.ATTRIBUTE_PERSON, personId.toString());
        attributes.put(ATTRIBUTE_TARIFF, tariffId.toString());
        return attributes;
    }

    static public ChargingTariffEvent convert(Event event) {
        double now = event.getTime();
        Id<Person> personId = Id.createPersonId(event.getAttributes().get(HasPersonId.ATTRIBUTE_PERSON));
        Id<Vehicle> vehicleId = Id.createVehicleId(event.getAttributes().get(HasVehicleId.ATTRIBUTE_VEHICLE));
        Id<ChargingTariff> tariffId = Id.create(event.getAttributes().get(ATTRIBUTE_TARIFF), ChargingTariff.class);
        return new ChargingTariffEvent(now, personId, vehicleId, tariffId);
    }
}
