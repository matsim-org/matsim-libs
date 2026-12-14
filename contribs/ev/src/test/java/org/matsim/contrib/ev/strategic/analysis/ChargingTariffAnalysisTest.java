package org.matsim.contrib.ev.strategic.analysis;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.reservation.AdvanceReservationEvent;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.vehicles.Vehicle;

class ChargingTariffAnalysisTest {
    private static final Id<Person> PERSON = Id.createPersonId("person");
    private static final Id<Vehicle> VEHICLE = Id.createVehicleId("vehicle");
    private static final Id<Charger> CHARGER = Id.create("charger", Charger.class);

    private ChargingTariffAnalysis analysis(double interval) {
        var config = new StrategicChargingConfigGroup();
        config.setAnalysisInterval(interval);
        return new ChargingTariffAnalysis(config, 30);
    }

    @Test
    void allocatesActualBillsIncludingConnectionDurationBlockingAndChangingPrices() {
        var analysis = analysis(60);
        var parameters = new UniformChargingTariffParameters();
        parameters.setCostPerUse(2);
        parameters.setCostPerDuration_min(0.6);
        parameters.setCostPerBlockingDuration_min(0.3);
        parameters.setBlockingDuration_min(1);
        parameters.setChargingPrice_kWh(TimeSequence.builder(0.2).breakpoint(75, 0.4).build());
        var tariff = new UniformChargingTariff(parameters);
        // The last tick is fully applied, even though unplugging happens at 135.
        var power = TimeSequence.builder(0.0).breakpoint(30, 60000.0).breakpoint(90, -60000.0)
                .breakpoint(150, 0.0).build();
        double cost = tariff.calculateChargingCost(PERSON, CHARGER, 30, 135, power);
        analysis.recordChargingCost(PERSON, VEHICLE, CHARGER, tariff, 30, 135, power, cost);

        var bins = analysis.getTariffs().get(tariff.getId());
        assertEquals(2.4, bins.get(0L).expenditure(), 1e-10);
        assertEquals(0.9, bins.get(1L).expenditure(), 1e-10);
        assertEquals(0.225, bins.get(2L).expenditure(), 1e-10);
        assertEquals(cost, bins.values().stream().mapToDouble(s -> s.expenditure()).sum(), 1e-10);
        var session = analysis.getSessions().values().iterator().next();
        assertEquals(1, session.importEnergy_kWh(), 1e-10);
        assertEquals(1, session.exportEnergy_kWh(), 1e-10);
        assertEquals(3.525, session.expenditure(), 1e-10);
        assertEquals(3, analysis.getBinCount());
    }

    @Test
    void netCustomerCreditsAreSeparateFromGridTradingAndFrozenBeforePriceUpdates() {
        var analysis = analysis(60);
        var tariff = new SignedTariff();
        var power = TimeSequence.builder(0.0).breakpoint(0, 60000.0).breakpoint(60, -120000.0)
                .breakpoint(120, 0.0).build();
        double cost = tariff.calculateChargingCost(PERSON, CHARGER, 0, 120, power);
        analysis.recordChargingCost(PERSON, VEHICLE, CHARGER, tariff, 0, 120, power, cost);
        analysis.recordGridTransfer("operator", tariff.getId(), 0, EvUnits.J_PER_kWh / 2, 0.05);
        analysis.recordGridTransfer("operator", tariff.getId(), 30, EvUnits.J_PER_kWh / 2, 0.05);
        analysis.recordGridTransfer("operator", tariff.getId(), 60, -EvUnits.J_PER_kWh, 0.8);
        analysis.recordGridTransfer("operator", tariff.getId(), 90, -EvUnits.J_PER_kWh, 0.8);
        tariff.price = 42; // simulates the iteration-end V2G price update

        var bins = analysis.getTariffs().get(tariff.getId());
        assertEquals(0.3, bins.get(0L).expenditure(), 1e-10);
        assertEquals(-0.6, bins.get(1L).expenditure(), 1e-10);
        var grid = analysis.getGrid().get(new ChargingTariffAnalysis.GridKey("operator", tariff.getId()));
        assertEquals(0.1, grid.get(0L).purchasingCost(), 1e-10);
        assertEquals(1.6, grid.get(1L).feedingRevenue(), 1e-10);
        assertEquals(0, bins.get(0L).purchasingCost());
        assertEquals(0, grid.get(0L).expenditure());
    }

    @Test
    void reservationsAreRecordedAtBookingTimeWithoutRequiringASession() {
        var analysis = analysis(60);
        var tariffId = UniformChargingTariff.ID;
        analysis.recordReservationCost(new AdvanceReservationEvent(90, PERSON, VEHICLE, CHARGER, tariffId,
                300, 600, true), 4.0);
        assertEquals(4, analysis.getTariffs().get(tariffId).get(1L).expenditure());
        assertTrue(analysis.getSessions().isEmpty());
        analysis.finishCosts(90000);
        assertEquals(1500, analysis.getBinCount());
        analysis.reset();
        assertTrue(analysis.getTariffs().isEmpty());
        assertTrue(analysis.getGrid().isEmpty());
        assertEquals(1, analysis.getBinCount());
    }

    @Test
    void exactBoundariesAndZeroDurationConnectionFeesDoNotCreateAnExtraBin() {
        var analysis = analysis(60);
        var parameters = new UniformChargingTariffParameters();
        parameters.setCostPerUse(2);
        var tariff = new UniformChargingTariff(parameters);
        var power = TimeSequence.builder(0.0).breakpoint(0, 60000.0).breakpoint(60, 0.0).build();
        analysis.recordChargingCost(PERSON, VEHICLE, CHARGER, tariff, 0, 60, power, 2);
        assertEquals(1, analysis.getTariffs().get(tariff.getId()).size());
        analysis.recordChargingCost(PERSON, VEHICLE, CHARGER, tariff, 90, 90, TimeSequence.of(0.0), 2);
        assertEquals(2, analysis.getTariffs().get(tariff.getId()).get(1L).expenditure());
    }

    @Test
    void instantaneousBillsAtTheFinalBoundaryAreIncluded() {
        var analysis = analysis(60);
        analysis.recordReservationCost(new AdvanceReservationEvent(60, PERSON, VEHICLE, CHARGER,
                UniformChargingTariff.ID, 300, 600, true), 4);
        assertEquals(2, analysis.getBinCount());
        analysis.reset();
        var tariff = new UniformChargingTariff(new UniformChargingTariffParameters());
        analysis.recordChargingCost(PERSON, VEHICLE, CHARGER, tariff, 60, 60, TimeSequence.of(0.0), 2);
        assertEquals(2, analysis.getBinCount());
    }

    @Test
    void intervalMustBeAPositiveFiniteMultipleOfChargingStep() {
        for (double interval : new double[] { 0, -30, 45, Double.NaN, Double.POSITIVE_INFINITY }) {
            assertThrows(RuntimeException.class, () -> analysis(interval));
        }
        assertDoesNotThrow(() -> analysis(30));
        assertDoesNotThrow(() -> analysis(1800));
    }

    private static final class SignedTariff implements ChargingTariff {
        double price = 0.3;
        @Override public Id<ChargingTariff> getId() { return Id.create("signed", ChargingTariff.class); }
        @Override public boolean checkAvailability(Id<Person> person, Id<Charger> charger) { return true; }
        @Override public double calculateChargingCost(Id<Person> person, Id<Charger> charger, double start,
                double end, TimeSequence<Double> power) {
            double stop = power.last().map(p -> Math.max(end, p.time())).orElse(end);
            return power.slots(start, stop).stream().mapToDouble(s -> s.duration() * s.value()).sum()
                    / EvUnits.J_PER_kWh * price;
        }
        @Override public TimeSequence<Double> getChargingPrice_kWh(Id<Person> person, Id<Charger> charger) {
            return TimeSequence.of(price);
        }
        @Override public double calculateReservationCost(Id<Person> person, Id<Charger> charger, double duration) { return 0; }
    }
}
