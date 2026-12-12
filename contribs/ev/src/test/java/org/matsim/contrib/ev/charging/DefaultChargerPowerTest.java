package org.matsim.contrib.ev.charging;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureUtils;
import org.matsim.contrib.ev.infrastructure.ImmutableChargerSpecification;

class DefaultChargerPowerTest {
    private static final double DT = 60.0;

    @Test
    void missingAttributeDefaultsToChargingPlugPower() {
        var power = new DefaultChargerPower(charger(), DT);
        assertEquals(11000.0 * DT, power.calcMaximumEnergyToCharge(0, null));
        assertEquals(11000.0 * DT, power.calcMaximumEnergyToReceive(0, null));
    }

    @ParameterizedTest
    @ValueSource(doubles = { 0.0, 7400.0, 22000.0 })
    void feedingLimitIsIndependentOfChargingPowerAndPlugCount(double feedingPower) {
        var charger = charger();
        charger.getAttributes().putAttribute(ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, feedingPower);
        var power = new DefaultChargerPower(charger, DT);
        assertEquals(feedingPower * DT, power.calcMaximumEnergyToReceive(0, null));
        assertEquals(11000.0 * DT, power.calcMaximumEnergyToCharge(0, null));
    }

    @Test
    void acceptsOtherNumericAttributeTypes() {
        var charger = charger();
        charger.getAttributes().putAttribute(ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 7400);
        assertEquals(7400.0 * DT, new DefaultChargerPower(charger, DT).calcMaximumEnergyToReceive(0, null));
    }

    @Test
    void rejectsInvalidAttributesAtConstruction() {
        for (Object value : new Object[] { -1.0, Double.NaN, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, "7400", true }) {
            var charger = charger();
            charger.getAttributes().putAttribute(ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, value);
            var error = assertThrows(IllegalArgumentException.class, () -> new DefaultChargerPower(charger, DT));
            assertTrue(error.getMessage().contains("feedingPlugPower_W"));
            assertTrue(error.getMessage().contains(charger.getId().toString()));
        }
    }

    private static ChargerSpecification charger() {
        return ImmutableChargerSpecification.newBuilder().id(Id.create("charger", Charger.class))
                .linkId(Id.createLinkId("link")).chargerType("default").plugCount(2).plugPower(11000.0).build();
    }
}
