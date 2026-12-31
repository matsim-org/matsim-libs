package org.matsim.contrib.ev.strategic.tariff;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.HasPersonId;
import org.matsim.api.core.v01.events.HasVehicleId;

class ChargingTariffEventTest {
    @Test
    void customerMetadataSurvivesConversionWithoutRequiringCustomerOnChargerPartition() {
        var event = new ChargingTariffEvent(60, Id.createPersonId("customer"),
                Id.createVehicleId("ev"), Id.create("tariff", ChargingTariff.class));

        assertFalse(HasPersonId.class.isInstance(event));
        assertEquals("customer", event.getAttributes().get(HasPersonId.ATTRIBUTE_PERSON));
        assertEquals("ev", event.getAttributes().get(HasVehicleId.ATTRIBUTE_VEHICLE));

        var converted = ChargingTariffEvent.convert(event);
        assertEquals(event.getTime(), converted.getTime());
        assertEquals(event.getPersonId(), converted.getPersonId());
        assertEquals(event.getVehicleId(), converted.getVehicleId());
        assertEquals(event.getTariffId(), converted.getTariffId());
        assertEquals(event.getAttributes(), converted.getAttributes());
    }
}
