package org.matsim.contrib.ev.strategic.tariff;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;

class ChargingCostHelperTest {
    @Test
    void testConstantPredictivePowerStillUsesTheRequestedSessionWindow() {
        var parameters = new UniformChargingTariffParameters();
        parameters.setChargingPrice_kWh(TimeSequence.of(0.2));

        assertEquals(500.0 * 77.0 * 0.2 / 3_600_000.0, new UniformChargingTariff(parameters)
                .calculateChargingCost(Id.createPersonId("person"), null, 0.0, 77.0, TimeSequence.of(500.0)), 1e-12);
    }

    @Test
    void testMidIntervalDepartureBillsAppliedEnergyButNotExtraConnectionTime() {
        var parameters = new UniformChargingTariffParameters();
        parameters.setChargingPrice_kWh(TimeSequence.readDouble("0.2;90.0=0.8"));
        parameters.setCostPerDuration_min(2.0);
        parameters.setCostPerUse(3.0);

        for (double power_W : new double[] { 500.0, -500.0 }) {
            var power = TimeSequence.slotBuilder(0.0).slot(60.0, 120.0, power_W).build();
            // All 30 kJ have been applied at t=60, even though unplugging is at t=77.
            // Customer tariffs do not remunerate export; connection fees still apply.
            double energyCost = Math.max(0.0, power_W) * (30.0 * 0.2 + 30.0 * 0.8) / 3_600_000.0;
            double connectionCost = 77.0 / 60.0 * 2.0 + 3.0;
            assertEquals(energyCost, ChargingCostHelper.calculateChargingCost(0.0, 77.0, power,
                    parameters.getChargingPrice_kWh()), 1e-12);
            assertEquals(connectionCost + energyCost, new UniformChargingTariff(parameters)
                    .calculateChargingCost(Id.createPersonId("person"), null, 0.0, 77.0, power), 1e-12);
        }
    }

    @Test
    void testConstantPowerAcrossNonGridAlignedPriceChanges() {
        var power = TimeSequence.of(2000.0);
        var price = TimeSequence.readDouble("0.6;17.5=0.2;93.25=0.4");

        double expectedCost = 2000.0 * (17.5 * 0.6 + 75.75 * 0.2 + 26.75 * 0.4) / 3_600_000.0;
        assertEquals(expectedCost, ChargingCostHelper.calculateChargingCost(0.0, 120.0, power, price), 1e-12);
    }

    @Test
    void testIndependentNonGridAlignedPowerAndPriceChanges() {
        var power = TimeSequence.readDouble("0.0;17.5=1000.0;82.5=2000.0;143.25=0.0");
        var price = TimeSequence.readDouble("0.6;45.25=0.2;110.5=0.4;160.0=0.8");

        // Split at the union of power and price breakpoints, not at 60-second grid ticks.
        double expectedCost = (1000.0 * (27.75 * 0.6 + 37.25 * 0.2)
                + 2000.0 * (28.0 * 0.2 + 32.75 * 0.4)) / 3_600_000.0;
        assertEquals(expectedCost, ChargingCostHelper.calculateChargingCost(0.0, 180.0, power, price), 1e-12);

        // The start clips the trajectory, but departure must not truncate an
        // already-applied final interval extending to 143.25.
        double clippedCost = (1000.0 * (15.25 * 0.6 + 37.25 * 0.2)
                + 2000.0 * (28.0 * 0.2 + 32.75 * 0.4)) / 3_600_000.0;
        assertEquals(clippedCost, ChargingCostHelper.calculateChargingCost(30.0, 130.0, power, price), 1e-12);
    }

    @Test
    void testNonGridAlignedExportDoesNotProduceCustomerRevenue() {
        var power = TimeSequence.readDouble("0.0;17.5=1000.0;82.5=-500.0;143.25=0.0");
        var chargingPrice = TimeSequence.readDouble("0.6;45.25=0.2;110.5=0.4");

        double expectedCost = 1000.0 * (27.75 * 0.6 + 37.25 * 0.2) / 3_600_000.0;
        assertEquals(expectedCost,
                ChargingCostHelper.calculateChargingCost(0.0, 180.0, power, chargingPrice), 1e-12);
    }
}
