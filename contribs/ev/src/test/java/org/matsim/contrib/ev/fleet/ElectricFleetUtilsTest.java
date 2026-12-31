package org.matsim.contrib.ev.fleet;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureUtils;
import org.matsim.contrib.ev.infrastructure.ImmutableChargerSpecification;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.MatsimVehicleReader;
import org.matsim.vehicles.MatsimVehicleWriter;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;

class ElectricFleetUtilsTest {
    @RegisterExtension
    final MatsimTestUtils utils = new MatsimTestUtils();

    @Test
    void absentLimitUsesLegacyChargingPower() {
        var ev = ev();
        assertNull(ElectricFleetUtils.getMaximumFeedingPower(ev.getVehicleSpecification().getMatsimVehicle()));
        assertEquals(1000, ElectricFleetUtils.calculateMaximumFeedingPower(ev, charger()));
    }

    @Test
    void explicitLimitIsIndependentOfChargingPowerButBoundedByFeedingPlug() {
        var ev = ev();
        var vehicle = ev.getVehicleSpecification().getMatsimVehicle();
        var charger = charger();
        charger.getAttributes().putAttribute(ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 3000.0);
        for (double limit : new double[] { 0, 500, 2000, 4000 }) {
            ElectricFleetUtils.setMaximumFeedingPower(vehicle, limit);
            assertEquals(Math.min(limit, 3000), ElectricFleetUtils.calculateMaximumFeedingPower(ev, charger));
        }
        verifyNoInteractions(ev.getChargingPower());
    }

    @Test
    void missingVehicleLimitStillRespectsFeedingPlugLimit() {
        var charger = charger();
        charger.getAttributes().putAttribute(ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 250.0);
        assertEquals(250, ElectricFleetUtils.calculateMaximumFeedingPower(ev(), charger));
    }

    @Test
    void validatesNumericAttributesAndSetter() {
        var vehicle = ev().getVehicleSpecification().getMatsimVehicle();
        vehicle.getAttributes().putAttribute(ElectricFleetUtils.MAXIMUM_FEEDING_POWER_W, 750);
        assertEquals(750.0, ElectricFleetUtils.getMaximumFeedingPower(vehicle));
        for (Object value : new Object[] { -1.0, Double.NaN, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, "750", true }) {
            vehicle.getAttributes().putAttribute(ElectricFleetUtils.MAXIMUM_FEEDING_POWER_W, value);
            var error = assertThrows(IllegalArgumentException.class,
                    () -> ElectricFleetUtils.getMaximumFeedingPower(vehicle));
            assertTrue(error.getMessage().contains("maximumFeedingPower_W"));
            assertTrue(error.getMessage().contains(vehicle.getId().toString()));
            if (value instanceof Number number) {
                assertThrows(IllegalArgumentException.class,
                        () -> ElectricFleetUtils.setMaximumFeedingPower(vehicle, number.doubleValue()));
            }
        }
    }

    @Test
    void vehicleXmlRoundTrip() {
        var vehicles = VehicleUtils.createVehiclesContainer();
        var vehicle = ev().getVehicleSpecification().getMatsimVehicle();
        vehicles.addVehicleType(vehicle.getType());
        vehicles.addVehicle(vehicle);
        ElectricFleetUtils.setMaximumFeedingPower(vehicle, 7400);
        String path = utils.getOutputDirectory() + "vehicles.xml";
        new MatsimVehicleWriter(vehicles).writeFile(path);
        var restored = VehicleUtils.createVehiclesContainer();
        new MatsimVehicleReader(restored).readFile(path);
        assertEquals(7400.0, ElectricFleetUtils.getMaximumFeedingPower(restored.getVehicles().get(vehicle.getId())));
    }

    private static ElectricVehicle ev() {
        var ev = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
        Vehicle vehicle = VehicleUtils.createVehicle(Id.createVehicleId("ev"),
                VehicleUtils.createVehicleType(Id.createVehicleTypeId("type")));
        when(ev.getVehicleSpecification().getMatsimVehicle()).thenReturn(vehicle);
        when(ev.getChargingPower().calcChargingPower(any())).thenReturn(1000.0);
        clearInvocations(ev.getChargingPower());
        return ev;
    }

    private static ChargerSpecification charger() {
        return ImmutableChargerSpecification.newBuilder().id(Id.create("charger", Charger.class))
                .linkId(Id.createLinkId("link")).chargerType("default").plugCount(1).plugPower(1000).build();
    }
}
