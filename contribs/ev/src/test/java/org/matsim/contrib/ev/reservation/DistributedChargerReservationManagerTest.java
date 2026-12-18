package org.matsim.contrib.ev.reservation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.MobsimMessageCollector;
import org.matsim.api.core.v01.network.NetworkPartition;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructure;

class DistributedChargerReservationManagerTest {
    private DistributedChargerReservationManager manager;
    private final Id<Charger> chargerId = Id.create("charger", Charger.class);

    @BeforeEach
    void setUp() {
        var charger = mock(Charger.class, RETURNS_DEEP_STUBS);
        when(charger.getPlugCount()).thenReturn(1);
        when(charger.getLink().getId()).thenReturn(Id.createLinkId("link"));
        var infrastructure = mock(ChargingInfrastructure.class);
        when(infrastructure.getChargers()).thenReturn(ImmutableMap.of(chargerId, charger));
        var transfer = mock(MobsimMessageCollector.class);
        when(transfer.isLocal(any())).thenReturn(true);
        manager = new DistributedChargerReservationManager(transfer, mock(NetworkPartition.class), () -> infrastructure);
    }

    @Test
    void earlierRequestWithSameEndCannotOverlapAnotherVehiclesReservation() {
        assertTrue(manager.addLocalReservation(chargerId, Id.createVehicleId("reserved"), 100, 200).isPresent());
        assertTrue(manager.addLocalReservation(chargerId, Id.createVehicleId("other"), 50, 200).isEmpty());
        assertFalse(manager.isAvailable(chargerId, Id.createVehicleId("other"), 100, 200));
        assertFalse(manager.isAvailable(chargerId, Id.createVehicleId("other"), 50, 250));
        assertFalse(manager.isAvailable(chargerId, Id.createVehicleId("other"), 125, 175));
        assertTrue(manager.isAvailable(chargerId, Id.createVehicleId("reserved"), 50, 200));
    }

    @Test
    void touchingIntervalsDoNotConflictButInstantsInsideDo() {
        assertTrue(manager.addLocalReservation(chargerId, Id.createVehicleId("reserved"), 100, 200).isPresent());
        assertTrue(manager.isAvailable(chargerId, Id.createVehicleId("other"), 0, 100));
        assertTrue(manager.isAvailable(chargerId, Id.createVehicleId("other"), 200, 300));
        assertFalse(manager.isAvailable(chargerId, Id.createVehicleId("other"), 150, 150));
        assertFalse(manager.isAvailable(chargerId, Id.createVehicleId("other"), 100, 100));
        assertTrue(manager.isAvailable(chargerId, Id.createVehicleId("other"), 200, 200));
    }
}
