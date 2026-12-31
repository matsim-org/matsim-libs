package org.matsim.contrib.ev.strategic.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureUtils;
import org.matsim.contrib.ev.infrastructure.ImmutableChargerSpecification;
import org.matsim.vehicles.VehicleUtils;

class MinMaxChargingStrategyTest {
    @Test
    void usesIndependentFeedingCapabilityAndPreservesChargingAndEnergyTargets() {
        var ev = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
        var vehicle = VehicleUtils.createVehicle(Id.createVehicleId("ev"),
                VehicleUtils.createVehicleType(Id.createVehicleTypeId("type")));
        when(ev.getVehicleSpecification().getMatsimVehicle()).thenReturn(vehicle);
        var charger = ImmutableChargerSpecification.newBuilder().id(Id.create("charger", Charger.class))
                .linkId(Id.createLinkId("link")).chargerType("default").plugCount(1).plugPower(1000).build();
        charger.getAttributes().putAttribute(ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 3000.0);
        when(ev.getChargingPower().calcChargingPower(charger)).thenReturn(1000.0);
        var strategy = new MinMaxChargingStrategy(ev, charger, 2000, 8000);

        when(ev.getBattery().getCharge()).thenReturn(9000.0);
        assertEquals(-1000, strategy.getPower(0, 1)); // legacy fallback
        ElectricFleetUtils.setMaximumFeedingPower(vehicle, 2000);
        assertEquals(-2000, strategy.getPower(0, 1));
        assertEquals(-1000, strategy.calcRemainingEnergyToCharge(0));
        ElectricFleetUtils.setMaximumFeedingPower(vehicle, 4000);
        assertEquals(-3000, strategy.getPower(0, 1)); // plug limit
        ElectricFleetUtils.setMaximumFeedingPower(vehicle, 0);
        assertEquals(0.0, strategy.getPower(0, 1), 0.0);

        when(ev.getBattery().getCharge()).thenReturn(1000.0);
        assertEquals(1000, strategy.getPower(0, 1));
        assertEquals(1000, strategy.calcRemainingEnergyToCharge(0));
        when(ev.getBattery().getCharge()).thenReturn(5000.0);
        assertEquals(0, strategy.getPower(0, 1));
    }
}
