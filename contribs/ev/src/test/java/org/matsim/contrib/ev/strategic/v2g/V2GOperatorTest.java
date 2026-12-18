package org.matsim.contrib.ev.strategic.v2g;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.ChargingEndEvent;
import org.matsim.contrib.ev.charging.ChargingLogic;
import org.matsim.contrib.ev.charging.ChargingLogic.ChargingVehicle;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.Battery;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureUtils;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.infrastructure.ImmutableChargerSpecification;
import org.matsim.contrib.ev.strategic.v2g.V2GOperatorParameters.ResolutionAlgorithm;
import org.matsim.core.population.PopulationUtils;
import org.matsim.vehicles.VehicleUtils;

class V2GOperatorTest {
    static final double E = EvUnits.J_PER_kWh;
    static final double DT = 10.0;

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void vehicleFeedingLimitAppliesDuringTradingAndRecovery(ResolutionAlgorithm algorithm) {
        for (double initial : new double[] { 8 * E, 9 * E }) {
            Fixture f = new Fixture(6 * E, 6 * E, "100.0", "1000.0", algorithm);
            Car car = f.car("a", initial, 20, true);
            ElectricFleetUtils.setMaximumFeedingPower(car.vehicle.getVehicleSpecification().getMatsimVehicle(),
                    0.25 * E / DT);
            f.tick(0, car);
            assertEquals(initial - 0.25 * E, car.battery.getCharge(), 1e-4);
            f.tick(10, car);
            assertEquals(initial - 0.5 * E, car.battery.getCharge(), 1e-4);
        }
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void zeroVehicleFeedingLimitDisablesExportButNotCharging(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "1000.0", algorithm);
        Car exporting = f.car("a", 9 * E, 10, true);
        V2GAttributes.setDepartureSoc(f.activity("b"), 0.3);
        Car charging = f.car("b", 2 * E, 10, true);
        for (Car car : List.of(exporting, charging)) {
            ElectricFleetUtils.setMaximumFeedingPower(car.vehicle.getVehicleSpecification().getMatsimVehicle(), 0);
        }
        f.tick(0, exporting, charging);
        assertEquals(9 * E, exporting.battery.getCharge(), 1e-4);
        assertEquals(3 * E, charging.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void explicitVehicleFeedingLimitCanExceedChargingPower(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 18 * E, "100.0", "1000.0", algorithm);
        f.charger.getSpecification().getAttributes().putAttribute(
                ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 3 * E / DT);
        Car car = f.car("a", 8 * E, 10, true);
        ElectricFleetUtils.setMaximumFeedingPower(car.vehicle.getVehicleSpecification().getMatsimVehicle(), 2 * E / DT);
        f.tick(0, car);
        assertEquals(6 * E, car.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void planningDoesNotBuyMoreEnergyThanTheVehicleCanLaterFeed(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "1.0;60=1000.0", "0.0;60=100.0", algorithm);
        Car car = f.car("a", 2 * E, 70, true);
        ElectricFleetUtils.setMaximumFeedingPower(car.vehicle.getVehicleSpecification().getMatsimVehicle(),
                0.25 * E / DT);
        for (int time = 0; time < 60; time += DT) {
            f.tick(time, car);
        }
        assertEquals(2.25 * E, car.battery.getCharge(), 1e-4);
        f.tick(60, car);
        assertEquals(2 * E, car.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void feedingPlugLimitAppliesPerVehicleDuringTrading(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "1000.0", algorithm);
        f.charger.getSpecification().getAttributes().putAttribute(
                ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 0.25 * E / DT);
        Car a = f.car("a", 8 * E, 20, true);
        Car b = f.car("b", 8 * E, 20, true);
        for (int time = 0; time < 20; time += DT) {
            f.tick(time, a, b);
            assertEquals((8 - 0.25 * (time / DT + 1)) * E, a.battery.getCharge(), 1e-4);
            assertEquals(a.battery.getCharge(), b.battery.getCharge(), 1e-4);
        }
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void planningDoesNotBuyMoreEnergyThanThePlugCanLaterFeed(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "1.0;60=1000.0", "0.0;60=100.0", algorithm);
        f.charger.getSpecification().getAttributes().putAttribute(
                ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 0.25 * E / DT);
        Car car = f.car("a", 2 * E, 70, true);
        // Charging and feeding must occur in different operator intervals.
        for (int time = 0; time < 60; time += DT) {
            f.tick(time, car);
        }
        assertEquals(2.25 * E, car.battery.getCharge(), 1e-4);
        f.tick(60, car);
        assertEquals(2 * E, car.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void zeroFeedingPlugPowerDisablesExportButNotCharging(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "1000.0", algorithm);
        f.charger.getSpecification().getAttributes().putAttribute(
                ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 0.0);
        Car aboveMaximum = f.car("a", 9 * E, 10, true);
        V2GAttributes.setDepartureSoc(f.activity("b"), 0.3);
        Car charging = f.car("b", 2 * E, 10, true);
        f.tick(0, aboveMaximum, charging);
        assertEquals(9 * E, aboveMaximum.battery.getCharge(), 1e-4);
        assertEquals(3 * E, charging.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void emergencyExportRespectsFeedingPlugPower(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "0.0", algorithm);
        f.charger.getSpecification().getAttributes().putAttribute(
                ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 0.25 * E / DT);
        Car car = f.car("a", 9 * E, 20, true);
        f.tick(0, car);
        assertEquals(8.75 * E, car.battery.getCharge(), 1e-4);
        f.tick(10, car);
        assertEquals(8.5 * E, car.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void feedingCanExceedChargingPlugPowerButNotVehiclePower(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 18 * E, "100.0", "1000.0", algorithm);
        f.charger.getSpecification().getAttributes().putAttribute(
                ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 3 * E / DT);
        Car car = f.car("a", 8 * E, 10, true);
        when(car.vehicle.getChargingPower().calcChargingPower(f.charger.getSpecification())).thenReturn(2 * E / DT);
        f.tick(0, car);
        assertEquals(6 * E, car.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void delegatedAgreementIsResolvedOnceAtFirstPluggedTick(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "0.0", algorithm);
        Car car = f.car("a", 2 * E, 30, false);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        List<Double> departureQueries = new ArrayList<>();
        var controller = f.operator.createChargingStrategy(f.person("a"), car.vehicle, f.charger, time -> {
                    departureQueries.add(time);
                    return 30;
                },
                time -> {
                    assertEquals(0.0, time);
                    calls.incrementAndGet();
                    return 5 * E;
                });
        assertEquals(0, calls.get());
        f.plugged.add(new ChargingVehicle(car.vehicle, controller));
        var managed = new Car(car.vehicle, car.battery, controller);
        for (int time = 0; time < 30; time += DT) {
            f.tick(time, managed);
        }
        assertEquals(1, calls.get());
        assertEquals(List.of(0.0, 10.0, 20.0), departureQueries);
        assertEquals(5 * E, car.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void unreachableMinimumStillReceivesMaximumPossibleCharge(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "1000.0", algorithm);
        Car car = f.car("a", 0, 10, true);
        f.tick(0, car);
        assertEquals(E, car.battery.getCharge(), 1e-4);
        assertEquals(1, f.operator.getInfeasibleReplans());
        assertEquals(E, f.tariff.getStatistics().netDeliveredEnergy(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void unreachableDepartureChargesAtFullPowerInsteadOfDroppingToSafetyTarget(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "1000.0", algorithm);
        V2GAttributes.setDepartureSoc(f.activity("a"), 0.8);
        Car car = f.car("a", 2 * E, 20, true);
        f.tick(0, car);
        assertEquals(3 * E, car.battery.getCharge(), 1e-4);
        f.tick(10, car);
        assertEquals(4 * E, car.battery.getCharge(), 1e-4);
        assertTrue(f.operator.getInfeasibleReplans() > 0);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void emergencyCanContinueChargingPastMinimumWithinSameTick(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "1000.0", algorithm);
        V2GAttributes.setDepartureSoc(f.activity("a"), 0.8);
        Car car = f.car("a", 1.9 * E, 20, true);
        f.tick(0, car);
        assertEquals(2.9 * E, car.battery.getCharge(), 1e-4);
        f.tick(10, car);
        assertEquals(3.9 * E, car.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void oneUnreachableVehicleDoesNotDiscardOtherVehiclesDepartureRequirements(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(TimeSequence.of(180.0), TimeSequence.of(0.0), "100.0", "0.0", algorithm);
        V2GAttributes.setDepartureSoc(f.activity("a"), 0.8);
        V2GAttributes.setDepartureSoc(f.activity("b"), 0.3);
        Car shortSlot = f.car("a", 2 * E, 10, true);
        Car longSlot = f.car("b", 2 * E, 60, true);
        f.tick(0, longSlot, shortSlot);
        assertEquals(2.5 * E, shortSlot.battery.getCharge(), 1e-4);
        for (int time = 10; time < 60; time += DT) {
            f.tick(time, longSlot);
        }
        assertEquals(3 * E, longSlot.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void fleetShortfallIsMinimizedWithoutExceedingSharedPower(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(TimeSequence.of(180.0), TimeSequence.of(0.0), "100.0", "0.0", algorithm);
        V2GAttributes.setDepartureSoc(f.activity("a"), 0.8);
        V2GAttributes.setDepartureSoc(f.activity("b"), 0.8);
        Car a = f.car("a", 2 * E, 20, true);
        Car b = f.car("b", 2 * E, 20, true);
        for (int time = 0; time < 20; time += DT) {
            double before = a.battery.getCharge() + b.battery.getCharge();
            f.tick(time, b, a);
            assertEquals(0.5 * E, a.battery.getCharge() + b.battery.getCharge() - before, 1e-4);
        }
        assertEquals(5 * E, a.battery.getCharge() + b.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void unreachableMinimumWaitsThroughPowerOutageThenChargesAsMuchAsPossible(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(TimeSequence.readDouble("0.0;10=180.0;20=360.0"), TimeSequence.of(0.0),
                "100.0", "0.0", algorithm);
        Car car = f.car("a", 0, 30, true);
        f.tick(0, car);
        assertEquals(0.0, car.battery.getCharge(), 1e-4);
        f.tick(10, car);
        assertEquals(0.5 * E, car.battery.getCharge(), 1e-4);
        f.tick(20, car);
        assertEquals(1.5 * E, car.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void zeroVehiclePowerDoesNotRejectAnUnreachableVehicle(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "100.0", "0.0", algorithm);
        Car car = f.car("a", 0, 20, true);
        when(car.vehicle.getChargingPower().calcChargingPower(f.charger.getSpecification())).thenReturn(0.0);
        f.tick(0, car);
        f.tick(10, car);
        assertEquals(0.0, car.battery.getCharge());
        assertTrue(f.operator.getInfeasibleReplans() > 0);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void timeVaryingChargingPowerIsSharedPerTickWithoutBanking(ResolutionAlgorithm algorithm) {
        var limit = TimeSequence.readDouble("0.0;20=180.0;40=0.0;60=360.0");
        Fixture f = new Fixture(limit, TimeSequence.of(0.0), "-1.0", "0.0", algorithm);
        Car first = f.car("a", 2 * E, 120, true);
        Car second = f.car("b", 2 * E, 120, true);
        for (int time = 0; time < 80; time += DT) {
            double before = first.battery.getCharge() + second.battery.getCharge();
            f.tick(time, second, first);
            double delivered = first.battery.getCharge() + second.battery.getCharge() - before;
            assertEquals(limit.at((double) time) * 1000.0 * DT, delivered, 1e-4);
        }
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void timeVaryingFeedingPowerAlsoConstrainsEmergencyRecovery(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(TimeSequence.of(0.0), TimeSequence.readDouble("180.0;10=0.0;20=180.0"),
                "10.0", "0.0", algorithm);
        Car high = f.car("a", 9 * E, 60, true);
        f.tick(0, high);
        assertEquals(8.5 * E, high.battery.getCharge(), 1e-4);
        f.tick(10, high);
        assertEquals(8.5 * E, high.battery.getCharge(), 1e-4);
        f.tick(20, high);
        assertEquals(8 * E, high.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void reservesDepartureEnergyBeforeAnUpcomingPowerOutage(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(TimeSequence.readDouble("180.0;20=0.0;60=360.0"), TimeSequence.of(0.0),
                "-1.0", "0.0", algorithm);
        V2GAttributes.setDepartureSoc(f.activity("b"), 0.3);
        Car longer = f.car("a", 2 * E, 120, true);
        Car shorter = f.car("b", 2 * E, 40, true);
        for (int time = 0; time < 40; time += DT) {
            f.tick(time, longer, shorter);
        }
        assertEquals(3 * E, shorter.battery.getCharge(), 1e-4);
        assertEquals(2 * E, longer.battery.getCharge(), 1e-4);
        assertEquals(0, f.operator.getInfeasibleReplans());
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void chargingAndFeedingLimitsAreGrossNotNetted(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(TimeSequence.of(180.0), TimeSequence.of(90.0), "10.0", "0.0", algorithm);
        Car low = f.car("a", 0, 120, true);
        Car high = f.car("b", 9 * E, 120, true);
        f.tick(0, low, high);
        assertEquals(0.5 * E, low.battery.getCharge(), 1e-4);
        assertEquals(8.75 * E, high.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void powerLimitBreakpointsDoNotAllowDirectionChangesWithinOperatorInterval(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(TimeSequence.readDouble("360.0;20=180.0"), TimeSequence.of(360.0),
                "-1.0;20=10.0", "0.0;20=100.0", algorithm);
        Car car = f.car("a", 2 * E, 120, true);
        f.tick(0, car);
        assertTrue(car.battery.getCharge() > 2 * E);
        for (int time = 10; time < 60; time += DT) {
            assertTrue(car.strategy.getPower(time, DT) >= -1e-5);
            f.tick(time, car);
        }
        assertTrue(car.strategy.getPower(60, DT) < 0.0);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void invalidOrMisalignedPowerLimitsFailFast(ResolutionAlgorithm algorithm) {
        for (String invalid : List.of("-1.0", "NaN", "1.0;15=0.0")) {
            assertThrows(IllegalArgumentException.class, () -> new Fixture(TimeSequence.readDouble(invalid),
                    TimeSequence.of(0.0), "1.0", "0.0", algorithm));
            assertThrows(IllegalArgumentException.class, () -> new Fixture(TimeSequence.of(0.0),
                    TimeSequence.readDouble(invalid), "1.0", "0.0", algorithm));
        }
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void unlimitedConfigBudgetsStillRespectVehicleBounds(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, "-1.0", "-100.0", algorithm);
        Car car = f.car("a", 2 * E, 60, true);
        for (int time = 0; time < 60; time += DT) {
            f.tick(time, car);
        }
        assertEquals(8 * E, car.battery.getCharge(), 1e-4);
        assertEquals(0, f.operator.getInfeasibleReplans());
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void repairsEmptyArrivalAtFullPowerBeforeOptionalTrading(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "10.0", "0.0", algorithm);
        Car low = f.car("a", 0, 120, true);
        assertEquals(E / DT, low.strategy.getPower(0, DT), 1e-5);
        f.tick(0, low);
        assertEquals(E, low.battery.getCharge(), 1e-5);
        f.tick(10, low);
        assertEquals(2 * E, low.battery.getCharge(), 1e-5);
        assertEquals(2 * E, f.tariff.getStatistics().netDeliveredEnergy(), 1e-5);
        assertEquals(20.0, f.tariff.getStatistics().purchasingCost(), 1e-9);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void sellsExcessImmediatelyAndDoesNotOvershootMaximum(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "10.0", "0.0", algorithm);
        Car high = f.car("a", 8.5 * E, 60, true);
        assertEquals(-0.5 * E / DT, high.strategy.getPower(0, DT), 1e-5);
        f.tick(0, high);
        assertEquals(8 * E, high.battery.getCharge(), 1e-5);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void longestSlotWinsRegardlessOfCallbackOrder(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(E, E, "-1.0;60=10.0", "-100.0", algorithm);
        Car longer = f.car("a", 2 * E, 120, true);
        Car shorter = f.car("b", 2 * E, 60, true);
        for (int time = 0; time < 60; time += DT) {
            f.tick(time, shorter, longer); // query the lower priority car first
        }
        assertEquals(3 * E, longer.battery.getCharge(), 1e-4);
        assertEquals(2 * E, shorter.battery.getCharge(), 1e-4);
        assertEquals(0, f.operator.getInfeasibleReplans());
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void longestSlotCannotConsumeAnotherCarsDepartureReservation(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(2 * E, 2 * E, "-1.0", "-100.0", algorithm);
        V2GAttributes.setDepartureSoc(f.activity("b"), 0.4);
        Car longer = f.car("a", 2 * E, 120, true);
        Car shorter = f.car("b", 2 * E, 60, true);
        for (int time = 0; time < 60; time += DT) {
            f.tick(time, longer, shorter);
        }
        assertEquals(2 * E, longer.battery.getCharge(), 1e-4);
        assertEquals(4 * E, shorter.battery.getCharge(), 1e-4);
        assertEquals(0, f.operator.getInfeasibleReplans());
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void emergencyDemandNeverExceedsPowerLimit(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(1.5 * E, E, "10.0", "0.0", algorithm);
        Car low = f.car("a", 0, 120, true);
        for (int time = 0; time < 60; time += DT) {
            f.tick(time, low);
        }
        assertEquals(1.5 * E, low.battery.getCharge(), 1e-4);
        f.tick(60, low);
        assertEquals(1.75 * E, low.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void infeasibleDepartureTargetsAreReportedWithoutViolatingSafety(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(E, E, "10.0", "0.0", algorithm);
        V2GAttributes.setDepartureSoc(f.activity("a"), 0.8);
        Car car = f.car("a", 2 * E, 10, true);
        f.tick(0, car);
        assertTrue(f.operator.getInfeasibleReplans() > 0);
        assertTrue(car.battery.getCharge() >= 2 * E - 1e-4);
        assertTrue(car.battery.getCharge() <= 8 * E + 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void queuedCarsAreNotDispatchedOrAllowedToConsumeCapacity(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(E, E, "-1.0", "-100.0", algorithm);
        Car queued = f.car("a", 2 * E, 120, false);
        Car plugged = f.car("b", 2 * E, 60, true);
        assertEquals(0.0, queued.strategy.getPower(0, DT));
        for (int time = 0; time < 60; time += DT) {
            f.tick(time, queued, plugged);
        }
        assertEquals(2 * E, queued.battery.getCharge(), 1e-4);
        assertEquals(3 * E, plugged.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void midIntervalArrivalSharesPowerWithoutReusingSameTickCapacity(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(E, E, "10.0", "0.0", algorithm);
        Car first = f.car("a", 0, 120, true);
        f.tick(0, first);
        assertEquals(E / 6, first.battery.getCharge(), 1e-4);
        Car second = f.car("b", 0, 60, true);
        f.tick(10, second, first);
        assertEquals(E / 6, second.battery.getCharge(), 1e-4);
        assertEquals(E / 6, first.battery.getCharge(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void signedActualEventsDriveAccountingAndNotTheRequestedEnergy(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "2.0;5=4.0", "1.0", algorithm);
        Car low = f.car("a", 0, 60, true);
        low.strategy.getPower(0, DT);
        // Simulate a charger clipping the requested 1 kWh to 0.25 kWh.
        low.battery.setCharge(0.25 * E);
        f.operator.handleEvent(new EnergyChargedEvent(0, f.charger.getId(), low.vehicle.getId(), 0.25 * E, 0.25 * E));
        assertEquals(0.75, f.tariff.getStatistics().purchasingCost(), 1e-9);
        assertEquals(0.25 * E, f.tariff.getStatistics().netDeliveredEnergy(), 1e-5);
        assertEquals(E / DT, low.strategy.getPower(10, DT), 1e-5);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void delayedTransferIsAccountedAfterDispatchMovesToAnotherSession(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "2.0;10=4.0", "1.0;10=3.0", algorithm);
        Car exporting = f.car("a", 8 * E, 10, true);
        double exported = exporting.strategy.getPower(0, DT) * DT;
        assertEquals(-E, exported, 1e-4);
        exporting.battery.setCharge(8 * E + exported);
        f.plugged.clear();
        V2GAttributes.setDepartureSoc(f.activity("b"), 0.4);
        Car charging = f.car("b", 2 * E, 30, true);
        charging.strategy.getPower(10, DT);

        // DSim delivers the old tick after the shared operator has moved on.
        var event = new EnergyChargedEvent(0, f.charger.getId(), exporting.vehicle.getId(),
                exported, exporting.battery.getCharge());
        f.operator.handleEvent(event);
        assertEquals(1.0, f.tariff.getStatistics().feedingRevenue(), 1e-9);
        assertEquals(-E, f.tariff.getStatistics().netDeliveredEnergy(), 1e-4);
        f.operator.handleEvent(event);
        assertEquals(-E, f.tariff.getStatistics().netDeliveredEnergy(), 1e-4,
                "A dispatch must not be accounted twice");
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void delayedTransferIsAccountedAfterSessionEnds(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "2.0", "1.0", algorithm);
        Car car = f.car("a", 0, 60, true);
        double energy = car.strategy.getPower(0, DT) * DT;
        assertTrue(energy > 0.0);
        car.battery.setCharge(energy);
        f.plugged.clear();
        f.operator.handleEvent(new ChargingEndEvent(10, f.charger.getId(), car.vehicle.getId(), energy));
        f.operator.handleEvent(new EnergyChargedEvent(0, f.charger.getId(), car.vehicle.getId(), energy, energy));
        assertEquals(2.0 * energy / E, f.tariff.getStatistics().purchasingCost(), 1e-9);
        assertEquals(energy, f.tariff.getStatistics().netDeliveredEnergy(), 1e-4);
        assertEquals(0.0, car.strategy.getPower(10, DT), "Accounting must not reactivate an ended session");
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void delayedClippedTransferIsAccountedAfterSessionEndsAndIsReplaced(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "2.0;10=4.0", "1.0", algorithm);
        Car first = f.car("a", 0, 60, true);
        assertTrue(first.strategy.getPower(0, DT) > 0.0);
        // Only a quarter kWh was actually delivered, not the full dispatch command.
        first.battery.setCharge(0.25 * E);
        f.plugged.clear();
        f.operator.handleEvent(new ChargingEndEvent(10, f.charger.getId(), first.vehicle.getId(), 0.25 * E));
        Car replacement = f.car("a", 2 * E, 60, true);
        replacement.strategy.getPower(10, DT);
        f.operator.handleEvent(new EnergyChargedEvent(0, f.charger.getId(), first.vehicle.getId(), 0.25 * E, 0.25 * E));
        assertEquals(0.5, f.tariff.getStatistics().purchasingCost(), 1e-9);
        assertEquals(0.25 * E, f.tariff.getStatistics().netDeliveredEnergy(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void onlyMatchingDispatchedTransfersAreAccounted(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "2.0", "1.0", algorithm);
        Car car = f.car("a", 0, 60, true);
        car.strategy.getPower(0, DT);
        f.operator.handleEvent(new EnergyChargedEvent(0, Id.create("other", Charger.class), car.vehicle.getId(), E, E));
        f.operator.handleEvent(new EnergyChargedEvent(0, f.charger.getId(), Id.createVehicleId("b"), E, E));
        f.operator.handleEvent(new EnergyChargedEvent(10, f.charger.getId(), car.vehicle.getId(), E, E));
        assertEquals(0.0, f.tariff.getStatistics().netDeliveredEnergy());
        f.operator.handleEvent(new EnergyChargedEvent(0, f.charger.getId(), car.vehicle.getId(), E, E));
        assertEquals(E, f.tariff.getStatistics().netDeliveredEnergy(), 1e-4);
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void resetClearsOutstandingDispatchAccounting(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "2.0", "1.0", algorithm);
        Car car = f.car("a", 0, 60, true);
        car.strategy.getPower(0, DT);
        f.operator.reset(1);
        f.operator.handleEvent(new EnergyChargedEvent(0, f.charger.getId(), car.vehicle.getId(), E, E));
        assertEquals(0.0, f.tariff.getStatistics().netDeliveredEnergy());
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void completeChargerClippingIsDetectedEvenWithoutAnEnergyEvent(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "10.0", "0.0", algorithm);
        V2GAttributes.setDepartureSoc(f.activity("a"), 0.3);
        Car car = f.car("a", 2 * E, 30, true);
        // Ask for all dispatch ticks but suppress energy application, as if a
        // charger with no available power clips the commands to zero.
        car.strategy.getPower(0, DT);
        car.strategy.getPower(10, DT);
        assertEquals(E / DT, car.strategy.getPower(20, DT), 1e-5);
        assertEquals(2 * E, car.battery.getCharge(), 1e-5);
        assertEquals(0.0, f.tariff.getStatistics().netDeliveredEnergy());
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void endEventsAndIterationResetRetireOldAdapters(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(6 * E, 6 * E, "2.0", "1.0", algorithm);
        Car car = f.car("a", 0, 60, true);
        f.tick(0, car);
        f.operator.handleEvent(new ChargingEndEvent(10, f.charger.getId(), car.vehicle.getId(), car.battery.getCharge()));
        assertEquals(0.0, car.strategy.getPower(10, DT));
        f.operator.reset(1);
        assertEquals(0.0, car.strategy.getPower(0, DT));
        assertEquals(0.0, f.tariff.getStatistics().purchasingCost());
        assertEquals(0.3, f.tariff.getStatistics().price_kWh());
    }

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void validatesMembershipAndOperatorTickAlignment(ResolutionAlgorithm algorithm) {
        Fixture f = new Fixture(E, E, "1.0", "0.0", algorithm);
        Person outsider = PopulationUtils.getFactory().createPerson(Id.createPersonId("outsider"));
        Car car = f.car("a", 2 * E, 60, true);
        assertThrows(IllegalArgumentException.class, () -> f.operator.createChargingStrategy(
                outsider, f.activity("a"), car.vehicle, f.charger, () -> 60));
        assertThrows(IllegalArgumentException.class, () -> car.strategy.getPower(1, DT));
    }

    static class Fixture {
        final Population population = PopulationUtils.createPopulation(org.matsim.core.config.ConfigUtils.createConfig());
        final List<ChargingVehicle> plugged = new ArrayList<>();
        final Map<String, Activity> activities = new HashMap<>();
        final Charger charger = mock(Charger.class);
        final V2GMembership membership;
        final V2GChargingTariff tariff;
        final V2GOperator operator;

        Fixture(double imports, double exports, String chargingPrice, String feedingPrice) {
            this(imports, exports, chargingPrice, feedingPrice, ResolutionAlgorithm.Joint);
        }

        Fixture(double imports, double exports, String chargingPrice, String feedingPrice, ResolutionAlgorithm algorithm) {
            this(TimeSequence.of(imports / 60.0 / 1000.0), TimeSequence.of(exports / 60.0 / 1000.0),
                    chargingPrice, feedingPrice, algorithm);
        }

        Fixture(TimeSequence<Double> chargingLimit, TimeSequence<Double> feedingLimit,
                String chargingPrice, String feedingPrice, ResolutionAlgorithm algorithm) {
            for (String id : List.of("a", "b")) {
                Person person = population.getFactory().createPerson(Id.createPersonId(id));
                V2GAttributes.setOperator(person, "test");
                V2GAttributes.setMinimumSoc(person, 0.2);
                V2GAttributes.setMaximumSoc(person, 0.8);
                Activity activity = PopulationUtils.createActivityFromLinkId("work", Id.createLinkId("link"));
                V2GAttributes.setDepartureSoc(activity, 0.2);
                activities.put(id, activity);
                population.addPerson(person);
            }
            var spec = ImmutableChargerSpecification.newBuilder().id(Id.create("charger", Charger.class))
                    .linkId(Id.createLinkId("link")).chargerType("default").plugPower(E / DT).plugCount(2).build();
            V2GAttributes.setOperator(spec, "test");
            var infrastructure = mock(ChargingInfrastructureSpecification.class);
            when(infrastructure.getChargerSpecifications()).thenReturn(Map.of(spec.getId(), spec));
            when(charger.getId()).thenReturn(spec.getId());
            when(charger.getSpecification()).thenReturn(spec);
            when(charger.getPlugPower()).thenReturn(spec.getPlugPower());
            var logic = mock(ChargingLogic.class);
            when(logic.getPluggedVehicles()).thenReturn(plugged);
            when(charger.getLogic()).thenReturn(logic);
            membership = new V2GMembership("test", population, infrastructure);
            var parameters = new V2GOperatorParameters();
            parameters.setOperatorId("test");
            parameters.setTimestep(60);
            parameters.setMaximumChargingPower_kW(chargingLimit);
            parameters.setMaximumFeedingPower_kW(feedingLimit);
            parameters.setMinimumProfitMargin(1.2);
            parameters.setInitialPrice_kWh(0.3);
            parameters.setRawChargingPrice_kWh(chargingPrice);
            parameters.setRawFeedingPrice_kWh(feedingPrice);
            parameters.setResolutionAlgorithm(algorithm);
            tariff = new V2GChargingTariff(parameters, membership);
            operator = new V2GOperator(parameters, membership, tariff, DT, 180);
        }

        Person person(String id) {
            return population.getPersons().get(Id.createPersonId(id));
        }

        Activity activity(String id) {
            return activities.get(id);
        }

        Car car(String id, double energy, double end, boolean isPlugged) {
            ElectricVehicle vehicle = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
            when(vehicle.getId()).thenReturn(Id.createVehicleId(id));
            Battery battery = new Battery() {
                double charge = energy;
                public double getCapacity() { return 10 * E; }
                public double getCharge() { return charge; }
                public void setCharge(double charge) { this.charge = charge; }
            };
            when(vehicle.getBattery()).thenReturn(battery);
            when(vehicle.getChargingPower().calcChargingPower(charger.getSpecification())).thenReturn(E / DT);
            var matsimVehicle = VehicleUtils.createVehicle(vehicle.getId(),
                    VehicleUtils.createVehicleType(Id.createVehicleTypeId("type")));
            when(vehicle.getVehicleSpecification().getMatsimVehicle()).thenReturn(matsimVehicle);
            ChargingStrategy strategy = operator.createChargingStrategy(person(id), activity(id), vehicle, charger, () -> end);
            if (isPlugged) {
                plugged.add(new ChargingVehicle(vehicle, strategy));
            }
            return new Car(vehicle, battery, strategy);
        }

        void tick(double now, Car... cars) {
            for (Car car : cars) {
                double power = car.strategy.getPower(now, DT);
                double energy = power * DT;
                if (energy != 0.0) {
                    car.battery.setCharge(car.battery.getCharge() + energy);
                    operator.handleEvent(new EnergyChargedEvent(now, charger.getId(), car.vehicle.getId(),
                            energy, car.battery.getCharge()));
                }
            }
        }
    }

    record Car(ElectricVehicle vehicle, Battery battery, ChargingStrategy strategy) {
    }
}
