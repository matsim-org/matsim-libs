package org.matsim.contrib.ev.strategic.propagation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.google.inject.Inject;
import com.google.inject.Injector;
import com.google.inject.Key;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.EvModule;
import org.matsim.contrib.ev.fleet.ElectricFleetSpecification;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotProvider;
import org.matsim.contrib.ev.strategic.power.StrategicChargingStrategyProvider;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.mobsim.qsim.AbstractQSimModule;
import org.matsim.core.mobsim.framework.events.MobsimInitializedEvent;
import org.matsim.core.mobsim.framework.listeners.MobsimInitializedListener;
import org.matsim.core.config.groups.ReplanningConfigGroup.StrategySettings;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.contrib.ev.withinday.ChargingSlotProvider;
import org.matsim.contrib.ev.withinday.WithinDayChargingStrategyProvider;

class ChargingStatePersistenceIntegrationTest {
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @Test
    void restoresPluggedSessionAndBatteryOverThreeIterations() {
        runConsecutiveDays(true, false);
    }

    @Test
    void batteryContinuationWorksIndependentlyWithoutSessionPersistence() {
        runConsecutiveDays(false, false);
    }

    @Test
    void explicitlyDisabledPropagationKeepsStandardProvidersWithoutHelper() {
        runConsecutiveDays(false, true);
    }

    @Test
    void fullBatteryRemainsPluggedAcrossWholeDaySessions() {
        var test = new TestScenarioBuilder(utils).enableStrategicCharging(1)
                .addHomeCharger("person", 0, 0, 1, 1.0, "default")
                .setElectricVehicleRange(10000.0)
                .addPerson("person", 1.0).addActivity("home", 0, 0).build();
        test.scenario().getVehicles().getVehicleTypes().values().forEach(type ->
                ElectricFleetUtils.setChargerTypes(type, List.of("default")));
        EvConfigGroup.get(test.config()).setInitialSocBehavior(EvConfigGroup.InitialSocBehavior.UpdateAfterIteration);
        var config = StrategicChargingConfigGroup.get(test.config());
        config.addParameterSet(new UniformChargingTariffParameters());
        config.setPropagateChargingState(true);
        test.config().replanning().clearStrategySettings();
        var strategy = new StrategySettings();
        strategy.setStrategyName("KeepLastSelected");
        strategy.setWeight(1);
        test.config().replanning().addStrategySettings(strategy);
        var person = test.scenario().getPopulation().getPersons().get(Id.createPersonId("person"));
        var chargingPlan = new ChargingPlan();
        chargingPlan.addChargingActivity(new ChargingPlanActivity(0, 0,
                Id.create("charger:person:person", Charger.class), UniformChargingTariff.ID, false));
        ChargingPlans.get(person.getSelectedPlan()).addChargingPlan(chargingPlan);
        test.controller().run();
        assertEquals(1, test.controller().getInjector().getInstance(ChargingStateStore.class).getSessions().size());
        assertEquals(1, test.tracker().chargingStartEvents.size());
        assertTrue(test.tracker().chargingEndEvents.isEmpty());
        assertTrue(test.tracker().personStuckEvents.isEmpty());
    }

    @Test
    void continuedSessionReclaimsPlugBeforeFreshOvernightAttempt() {
        var test = new TestScenarioBuilder(utils).enableStrategicCharging(1)
                .addPublicCharger("shared", 0, 0, 1, 0.01, "default")
                .setElectricVehicleRange(100000.0)
                .addPerson("a-new", 0.5)
                .addActivity("home", 0, 0, 10 * 3600.0)
                .addActivity("work", 8, 8, 18 * 3600.0)
                .addActivity("home", 0, 0)
                .addPerson("z-carried", 0.5)
                .addActivity("home", 0, 0, 10 * 3600.0)
                .addActivity("work", 8, 8, 18 * 3600.0)
                .addActivity("home", 0, 0).build();
        test.scenario().getVehicles().getVehicleTypes().values().forEach(type ->
                ElectricFleetUtils.setChargerTypes(type, List.of("default")));
        EvConfigGroup.get(test.config()).setInitialSocBehavior(EvConfigGroup.InitialSocBehavior.UpdateAfterIteration);
        WithinDayEvConfigGroup.get(test.config()).setAbortAgents(false);
        var config = StrategicChargingConfigGroup.get(test.config());
        config.addParameterSet(new UniformChargingTariffParameters());
        config.setPropagateChargingState(true);
        test.config().replanning().clearStrategySettings();
        var strategy = new StrategySettings();
        strategy.setStrategyName("KeepLastSelected");
        strategy.setWeight(1);
        test.config().replanning().addStrategySettings(strategy);
        var persons = test.scenario().getPopulation().getPersons();
        var carried = persons.get(Id.createPersonId("z-carried"));
        var fresh = persons.get(Id.createPersonId("a-new"));
        var chargerId = Id.create("charger:publicshared", Charger.class);
        var evening = new ChargingPlan();
        evening.addChargingActivity(new ChargingPlanActivity(2, 2, chargerId, UniformChargingTariff.ID, false));
        ChargingPlans.get(carried.getSelectedPlan()).addChargingPlan(evening);
        test.controller().addControllerListener((IterationStartsListener) event -> {
            if (event.getIteration() == 1) {
                var morning = new ChargingPlan();
                morning.addChargingActivity(new ChargingPlanActivity(0, 0, chargerId, UniformChargingTariff.ID, false));
                ChargingPlans.get(fresh.getSelectedPlan()).addChargingPlan(morning);
            }
        });
        test.controller().run();
        assertTrue(test.tracker().chargingStartEvents.getFirst().getTime() < 60);
        assertEquals(VehicleUtils.getVehicleId(carried, "car"), test.tracker().chargingStartEvents.getFirst().getVehicleId());
        assertTrue(test.tracker().queuedAtChargerEvents.stream()
                .anyMatch(e -> e.getVehicleId().equals(VehicleUtils.getVehicleId(fresh, "car"))));
    }

    private void runConsecutiveDays(boolean persistSessions, boolean explicitlyDisabled) {
        var test = new TestScenarioBuilder(utils)
                .enableStrategicCharging(2)
                .addHomeCharger("person", 0, 0, 1, 0.01, "default")
                .setElectricVehicleRange(100000.0)
                .addPerson("person", 0.5)
                .addActivity("home", 0, 0, 10 * 3600.0)
                .addActivity("work", 8, 8, 18 * 3600.0)
                .addActivity("home", 0, 0)
                .build();
        test.scenario().getVehicles().getVehicleTypes().values().forEach(type ->
                ElectricFleetUtils.setChargerTypes(type, List.of("default")));
        EvConfigGroup.get(test.config()).setInitialSocBehavior(EvConfigGroup.InitialSocBehavior.UpdateAfterIteration);
        var config = StrategicChargingConfigGroup.get(test.config());
        config.addParameterSet(new UniformChargingTariffParameters());
        if (persistSessions || explicitlyDisabled) {
            config.setPropagateChargingState(persistSessions);
        }
        test.controller().addOverridingQSimModule(new AbstractQSimModule() {
            @Override
            protected void configureQSim() {
                addQSimComponentBinding(EvModule.EV_COMPONENT).to(WiringAssertions.class);
            }
        });
        // Keep exactly this charging plan; no innovation obscuring continuation.
        test.config().replanning().clearStrategySettings();
        var strategy = new StrategySettings();
        strategy.setStrategyName("KeepLastSelected");
        strategy.setWeight(1.0);
        test.config().replanning().addStrategySettings(strategy);
        var person = test.scenario().getPopulation().getPersons().get(Id.createPersonId("person"));
        var chargingPlan = new ChargingPlan();
        var chargerId = Id.create("charger:person:person", Charger.class);
        chargingPlan.addChargingActivity(new ChargingPlanActivity(2, 2, chargerId, UniformChargingTariff.ID, false));
        ChargingPlans.get(person.getSelectedPlan()).addChargingPlan(chargingPlan);

        List<Double> initialSocs = new ArrayList<>();
        List<Double> finalSocs = new ArrayList<>();
        List<Boolean> continued = new ArrayList<>();
        test.controller().addControllerListener((IterationStartsListener) event -> {
            var fleet = test.controller().getInjector().getInstance(ElectricFleetSpecification.class);
            initialSocs.add(fleet.getVehicleSpecifications().values().iterator().next().getInitialSoc());
        });
        test.controller().addControllerListener((IterationEndsListener) event -> {
            var fleet = test.controller().getInjector().getInstance(ElectricFleetSpecification.class);
            finalSocs.add(fleet.getVehicleSpecifications().values().iterator().next().getInitialSoc());
            if (persistSessions) {
                var sessions = test.controller().getInjector().getInstance(ChargingStateStore.class).getSessions();
                assertEquals(1, sessions.size());
                assertEquals(chargerId, sessions.values().iterator().next().chargerId());
                assertEquals(UniformChargingTariff.ID, sessions.values().iterator().next().tariffId());
            }
            // Each day's tracker is reset by the existing event handler.
            continued.add(test.tracker().chargingStartEvents.stream().anyMatch(e -> e.getTime() < 60));
            assertEquals(0, test.tracker().personStuckEvents.size());
        });
        test.controller().run();

        assertEquals(3, initialSocs.size());
        assertEquals(0.5, initialSocs.getFirst(), 1e-12);
        assertNotEquals(initialSocs.get(0), initialSocs.get(1));
        assertNotEquals(initialSocs.get(1), initialSocs.get(2));
        assertEquals(finalSocs.get(0), initialSocs.get(1));
        assertEquals(finalSocs.get(1), initialSocs.get(2));
        assertEquals(List.of(false, persistSessions, persistSessions), continued);
    }

    static final class WiringAssertions implements MobsimInitializedListener {
        private final ChargingSlotProvider slots;
        private final WithinDayChargingStrategyProvider strategies;
        private final Optional<ChargingStatePropagation> propagation;
        private final StrategicChargingConfigGroup config;
        private final Injector injector;

        @Inject
        WiringAssertions(ChargingSlotProvider slots, WithinDayChargingStrategyProvider strategies,
                Optional<ChargingStatePropagation> propagation, StrategicChargingConfigGroup config, Injector injector) {
            this.slots = slots;
            this.strategies = strategies;
            this.propagation = propagation;
            this.config = config;
            this.injector = injector;
        }

        @Override
        public void notifyMobsimInitialized(MobsimInitializedEvent event) {
            assertInstanceOf(StrategicChargingSlotProvider.class, slots);
            assertInstanceOf(StrategicChargingStrategyProvider.class, strategies);
            boolean enabled = config.getPropagateChargingState();
            assertEquals(enabled, propagation.isPresent());
            if (!enabled) {
                assertNull(injector.getExistingBinding(Key.get(ChargingStatePropagation.class)));
            } else {
                assertSame(propagation.orElseThrow(), injector.getInstance(ChargingStatePropagation.class));
            }
        }
    }
}
