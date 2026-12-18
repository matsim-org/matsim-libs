package org.matsim.contrib.ev.strategic.v2g;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.ev.charging.ChargingLogic.ChargingVehicle;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.contrib.ev.withinday.WithinDayEvUtils;

/** Tests SoC resolution through session creation rather than a separate resolver. */
class V2GSocRequirementsTest {
    @Test
    void standardMinimumAndVehicleMaximumAreUsedWhenV2GAttributesAreAbsent() {
        var f = new V2GOperatorTest.Fixture(6 * V2GOperatorTest.E, 6 * V2GOperatorTest.E, "10.0", "0.0");
        var car = f.car("a", 0, 60, false);
        var person = f.person("a");
        person.getAttributes().removeAttribute(V2GAttributes.MINIMUM_SOC_ATTRIBUTE);
        person.getAttributes().removeAttribute(V2GAttributes.MAXIMUM_SOC_ATTRIBUTE);
        f.activity("a").getAttributes().removeAttribute(V2GAttributes.DEPARTURE_SOC_ATTRIBUTE);
        StrategicChargingUtils.setMinimumSoc(person, 0.25);
        WithinDayEvUtils.setMaximumSoc(car.vehicle().getVehicleSpecification().getMatsimVehicle(), 0.75);
        var strategy = f.operator.createChargingStrategy(person, f.activity("a"), car.vehicle(), f.charger, () -> 60);
        f.plugged.add(new ChargingVehicle(car.vehicle(), strategy));
        assertEquals(V2GOperatorTest.E / V2GOperatorTest.DT, strategy.getPower(0, V2GOperatorTest.DT), 1e-5);
        var active = new V2GOperatorTest.Car(car.vehicle(), car.battery(), strategy);
        for (int time = 0; time < 60; time += V2GOperatorTest.DT) {
            f.tick(time, active);
        }
        assertEquals(2.5 * V2GOperatorTest.E, car.battery().getCharge(), 1e-4);
    }

    @Test
    void personMaximumWorksWithoutVehicleMaximumAndDepartureIsActivitySpecific() {
        var f = new V2GOperatorTest.Fixture(6 * V2GOperatorTest.E, 6 * V2GOperatorTest.E, "10.0", "0.0");
        var car = f.car("a", 2 * V2GOperatorTest.E, 60, false);
        car.vehicle().getVehicleSpecification().getMatsimVehicle().getAttributes()
                .removeAttribute(WithinDayEvUtils.MAXIMUM_SOC_VEHICLE_ATTRIBUTE);
        V2GAttributes.setDepartureSoc(f.activity("a"), 0.9);
        assertThrows(IllegalArgumentException.class, () -> f.operator.createChargingStrategy(
                f.person("a"), f.activity("a"), car.vehicle(), f.charger, () -> 60));
        V2GAttributes.setDepartureSoc(f.activity("a"), 0.4);
        assertDoesNotThrow(() -> f.operator.createChargingStrategy(
                f.person("a"), f.activity("a"), car.vehicle(), f.charger, () -> 60));
        assertDoesNotThrow(() -> f.operator.createChargingStrategy(
                f.person("a"), null, car.vehicle(), f.charger, () -> 60));
    }

    @Test
    void invalidAndContradictoryBoundsFailAtSessionCreation() {
        for (double minimum : new double[] { Double.NaN, -0.1, 0.9 }) {
            var f = new V2GOperatorTest.Fixture(1, 1, "1.0", "0.0");
            var car = f.car("a", 0, 60, false);
            V2GAttributes.setMinimumSoc(f.person("a"), minimum);
            assertThrows(IllegalArgumentException.class, () -> f.operator.createChargingStrategy(
                    f.person("a"), f.activity("a"), car.vehicle(), f.charger, () -> 60));
        }
    }
}
