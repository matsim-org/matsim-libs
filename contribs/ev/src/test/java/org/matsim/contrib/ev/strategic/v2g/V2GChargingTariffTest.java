package org.matsim.contrib.ev.strategic.v2g;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;

class V2GChargingTariffTest {
    @Test
    void minimumPriceFloorsInitialPriceAndCanExceedRequiredProfit() {
        var tariff = tariffWithMinimumPrice(5.0);
        assertEquals(5.0, tariff.getStatistics().price_kWh());
        tariff.record(V2GOperatorTest.E, 3.0);
        assertTrue(tariff.updatePrice());
        // The required price is 3.6, but the floor earns more than 20% profit.
        assertEquals(5.0, tariff.getStatistics().price_kWh());
        assertTrue(tariff.getStatistics().price_kWh() - 3.0 > 0.2 * 3.0);
    }

    @Test
    void requiredProfitRaisesPriceAboveFloorAndProfitableSalesReturnItToFloor() {
        var tariff = tariffWithMinimumPrice(0.5);
        tariff.record(2 * V2GOperatorTest.E, 4.0);
        tariff.record(-V2GOperatorTest.E, 1.0);
        assertTrue(tariff.updatePrice());
        assertEquals(3.6, tariff.getStatistics().price_kWh(), 1e-9);
        tariff.resetAccounting();
        tariff.record(2 * V2GOperatorTest.E, 1.0);
        tariff.record(-V2GOperatorTest.E, 4.0);
        assertTrue(tariff.updatePrice());
        assertEquals(0.5, tariff.getStatistics().price_kWh());
    }

    @Test
    void noNetConsumptionRetainsAFlooredPrice() {
        var tariff = tariffWithMinimumPrice(0.5);
        assertFalse(tariff.updatePrice());
        assertEquals(0.5, tariff.getStatistics().price_kWh());
        tariff.record(-V2GOperatorTest.E, 1.0);
        assertFalse(tariff.updatePrice());
        assertEquals(0.5, tariff.getStatistics().price_kWh());
    }

    private V2GChargingTariff tariffWithMinimumPrice(double minimumPrice) {
        var f = new V2GOperatorTest.Fixture(10, 10, "2.0", "1.0");
        var parameters = new V2GOperatorParameters();
        parameters.setOperatorId("test");
        parameters.setMinimumProfitMargin(1.2);
        parameters.setMinimumPrice_kWh(minimumPrice);
        parameters.setInitialPrice_kWh(0.3);
        return new V2GChargingTariff(parameters, f.membership);
    }

    @Test
    void computesCostCoveringPriceAndProfitFactorFromNetEnergy() {
        var f = new V2GOperatorTest.Fixture(10, 10, "2.0", "1.0");
        f.tariff.record(2 * V2GOperatorTest.E, 4.0);
        f.tariff.record(-V2GOperatorTest.E, 1.0);
        assertEquals(0.3, f.tariff.getChargingPrice_kWh(f.person("a").getId(), f.charger.getId()).at(0.0));
        assertTrue(f.tariff.updatePrice());
        assertEquals(3.6, f.tariff.getStatistics().price_kWh(), 1e-9);
        // 1 kWh net delivered recovers the 3 currency-unit net cost, plus 20%.
        assertEquals(3.6, f.tariff.calculateChargingCost(f.person("a").getId(), f.charger.getId(), 0, 7200,
                TimeSequence.readDouble("2000.0;3600=-1000.0;7200=0.0")), 1e-9);
    }

    @Test
    void restrictsAvailabilityAndProvidesCreditsForFeeding() {
        var f = new V2GOperatorTest.Fixture(10, 10, "2.0", "1.0");
        assertTrue(f.tariff.checkAvailability(f.person("a").getId(), f.charger.getId()));
        assertFalse(f.tariff.checkAvailability(Id.createPersonId("outsider"), f.charger.getId()));
        assertFalse(f.tariff.checkAvailability(f.person("a").getId(), Id.create("other", Charger.class)));
        assertEquals(-0.3, f.tariff.calculateChargingCost(f.person("a").getId(), f.charger.getId(), 0, 3600,
                TimeSequence.of(-1000.0)), 1e-9);
        assertThrows(IllegalArgumentException.class,
                () -> f.tariff.getChargingPrice_kWh(Id.createPersonId("outsider"), f.charger.getId()));
    }

    @Test
    void noNetConsumptionRetainsPriceAndProfitableSalesCanMakeChargingFree() {
        var f = new V2GOperatorTest.Fixture(10, 10, "2.0", "1.0");
        f.tariff.record(-V2GOperatorTest.E, 1.0);
        assertFalse(f.tariff.updatePrice());
        assertEquals(0.3, f.tariff.getStatistics().price_kWh());
        f.tariff.record(2 * V2GOperatorTest.E, -1.0);
        assertTrue(f.tariff.updatePrice());
        assertEquals(0.0, f.tariff.getStatistics().price_kWh());
        f.tariff.resetAccounting();
        assertEquals(0.0, f.tariff.getStatistics().netDeliveredEnergy());
    }
}
