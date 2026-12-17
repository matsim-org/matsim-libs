package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlansConverter;
import org.matsim.contrib.ev.strategic.power.MyopicSmartPowerStrategy;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.contrib.ev.strategic.utils.EnergyEventCollector;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder.TestScenario;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.population.io.PopulationReader;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.testcases.MatsimTestUtils;

class MyopicSmartChargingIntegrationTest {
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @ParameterizedTest
    @ValueSource(strings = { "qsim", "dsim" })
    void smartChargingImprovesScoreForSameJourneyEnergyAndDepartureSoc(String mobsim) {
        // Identical agents and two plugs eliminate queueing/energy differences as explanations for savings.
        TestScenario scenario = TestScenarioBuilder.forParameterizedTest(utils)
                .setMobsim(mobsim).setNumberOfThreads(2)
                .enableStrategicCharging(1)
                .addWorkCharger(8, 8, 2, 1.0, "default")
                .setElectricVehicleRange(10000.0)
                .addPerson("smart", 0.5)
                .addActivity("home", 0, 0, 10.0 * 3600.0)
                .addActivity("work", 8, 8, 18.0 * 3600.0)
                .addActivity("home", 0, 0)
                .addPerson("conventional", 0.5)
                .addActivity("home", 0, 0, 10.0 * 3600.0)
                .addActivity("work", 8, 8, 18.0 * 3600.0)
                .addActivity("home", 0, 0)
                .build();
        EvConfigGroup.get(scenario.config()).setChargeTimeStep(60);
        var config = StrategicChargingConfigGroup.get(scenario.config());
        config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);
        config.getScoringParameters().setCost(-2.0);
        ((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters()).setActivityInclusionProbability(1.0);
        double cheapStart = 14.0 * 3600.0;
        double cheapEnd = 17.0 * 3600.0;
        var costs = new UniformChargingTariffParameters();
        costs.setChargingPrice_kWh(TimeSequence.builder(0.8).breakpoint(cheapStart, 0.2).breakpoint(cheapEnd, 0.8).build());
        config.addParameterSet(costs);
        Person smart = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("smart"));
        Person conventional = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("conventional"));
        StrategicChargingUtils.setPowerStrategy(smart, MyopicSmartPowerStrategy.NAME);
        List<EnergyChargedEvent> energyEvents = collectFinalIterationEnergy(scenario);

        // Iteration 0 innovates both charging plans. Iteration 1 executes the selected policies.
        scenario.controller().run();

        assertTrue(scenario.tracker().personStuckEvents.isEmpty());
        assertTrue(scenario.tracker().abortCharingProcessEvents.isEmpty());
        assertTrue(scenario.tracker().queuedAtChargerEvents.isEmpty());
        assertEquals(2, scenario.tracker().chargingStartEvents.size());
        assertEquals(2, scenario.tracker().chargingEndEvents.size());
        assertEquals(2, scenario.tracker().finishChargingProcessEvents.size());
        double smartEnergy = assertSession(scenario, smart, energyEvents, cheapStart, cheapEnd);
        double conventionalEnergy = assertSession(scenario, conventional, energyEvents, 0.0, cheapStart);
        assertEquals(conventionalEnergy, smartEnergy, 1e-8, "Savings must not come from charging less");

        var smartPlan = ChargingPlans.get(smart.getSelectedPlan()).getSelectedPlan();
        var conventionalPlan = ChargingPlans.get(conventional.getSelectedPlan()).getSelectedPlan();
        assertInstanceOf(MyopicSmartPowerStrategy.Information.class, smartPlan.getPowerInformation());
        assertNull(conventionalPlan.getPowerInformation());
        double expectedSmartCost = EvUnits.J_to_kWh(smartEnergy) * 0.2;
        double expectedConventionalCost = EvUnits.J_to_kWh(conventionalEnergy) * 0.8;
        assertEquals(-2.0 * expectedSmartCost, smartPlan.getScore(), 1e-10);
        assertEquals(-2.0 * expectedConventionalCost, conventionalPlan.getScore(), 1e-10);
        assertTrue(smartPlan.getScore() > conventionalPlan.getScore(),
                "Smart charging must earn a better charging-plan score for the same energy and departure SoC");
        assertEquals(4.0 * expectedSmartCost, expectedConventionalCost, 1e-12);
        assertEquals(2.0 * (expectedConventionalCost - expectedSmartCost),
                smartPlan.getScore() - conventionalPlan.getScore(), 1e-10);

        // Exercise the population output converter configured from registered strategies, then read it back.
        var restored = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        var reader = new PopulationReader(restored);
        reader.putAttributeConverter(ChargingPlans.class, new ChargingPlansConverter(
                Map.of(MyopicSmartPowerStrategy.NAME, MyopicSmartPowerStrategy.Information.class)));
        reader.readFile(utils.getOutputDirectory() + "/output_plans.xml.gz");
        var restoredPerson = restored.getPopulation().getPersons().get(smart.getId());
        var restoredPlan = ChargingPlans.get(restoredPerson.getSelectedPlan()).getSelectedPlan();
        assertInstanceOf(MyopicSmartPowerStrategy.Information.class, restoredPlan.getPowerInformation());
        assertEquals(smartPlan.getScore(), restoredPlan.getScore());
    }

    @ParameterizedTest
    @ValueSource(strings = { "qsim", "dsim" })
    void enrouteSessionsUseScheduledWaitingDeadlineAndRemainGridAligned(String mobsim) {
        TestScenario scenario = TestScenarioBuilder.forParameterizedTest(utils)
                .setMobsim(mobsim).setNumberOfThreads(2)
                .enableStrategicCharging(1)
                .addPublicCharger("charger", 6, 6, 1, 1.0, "default")
                .setElectricVehicleRange(10000.0)
                .addPerson("smart", 0.5)
                .addActivity("home", 0, 0, 10.0 * 3600.0)
                .addActivity("work", 8, 8, 18.0 * 3600.0)
                .addActivity("home", 0, 0)
                .build();
        EvConfigGroup.get(scenario.config()).setChargeTimeStep(60);
        var config = StrategicChargingConfigGroup.get(scenario.config());
        config.setMaximumActivityChargingDuration(0.0);
        config.setMinimumEnrouteDriveTime(0.0);
        config.setMinimumEnrouteChargingDuration(1800.0);
        config.setMaximumEnrouteChargingDuration(1800.0);
        config.getScoringParameters().setCost(-2.0);
        ((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters()).setLegInclusionProbability(1.0);
        var costs = new UniformChargingTariffParameters();
        costs.setChargingPrice_kWh(TimeSequence.of(0.5));
        config.addParameterSet(costs);
        var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("smart"));
        StrategicChargingUtils.setPowerStrategy(person, MyopicSmartPowerStrategy.NAME);
        List<EnergyChargedEvent> energyEvents = collectFinalIterationEnergy(scenario);
        scenario.controller().run();

        assertTrue(scenario.tracker().personStuckEvents.isEmpty());
        assertTrue(scenario.tracker().abortCharingProcessEvents.isEmpty());
        assertEquals(2, scenario.tracker().chargingStartEvents.size());
        assertEquals(2, scenario.tracker().chargingEndEvents.size());
        assertEquals(2, scenario.tracker().finishChargingProcessEvents.size());
        assertFalse(energyEvents.isEmpty());
        for (int index = 0; index < 2; index++) {
            var start = scenario.tracker().chargingStartEvents.get(index);
            var end = scenario.tracker().chargingEndEvents.get(index);
            var sessionEvents = energyEvents.stream()
                    .filter(e -> e.getTime() > start.getTime() && e.getTime() < end.getTime()).toList();
            assertFalse(sessionEvents.isEmpty());
            assertEquals(end.getCharge() - start.getCharge(),
                    sessionEvents.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum(), 1e-8);
            sessionEvents.forEach(e -> {
                assertEquals(0.0, e.getTime() % 60.0);
                assertTrue(e.getEnergy() > 0.0 && e.getEnergy() <= 60.0);
            });
        }
        double energy = energyEvents.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum();
        assertEquals(-2.0 * EvUnits.J_to_kWh(energy) * 0.5,
                ChargingPlans.get(person.getSelectedPlan()).getSelectedPlan().getScore(), 1e-10);
    }

    private static List<EnergyChargedEvent> collectFinalIterationEnergy(TestScenario scenario) {
        var collector = new EnergyEventCollector();
        List<EnergyChargedEvent> events = collector.charging;
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                addEventHandlerBinding().toInstance(collector);
                addControllerListenerBinding().toInstance((IterationStartsListener) event -> events.clear());
            }
        });
        return events;
    }

    private static double assertSession(TestScenario scenario, Person person, List<EnergyChargedEvent> events,
            double chargingWindowStart, double chargingWindowEnd) {
        var vehicleId = Id.createVehicleId(person.getId());
        var start = scenario.tracker().chargingStartEvents.stream()
                .filter(e -> e.getVehicleId().equals(vehicleId)).findFirst().orElseThrow();
        var end = scenario.tracker().chargingEndEvents.stream()
                .filter(e -> e.getVehicleId().equals(vehicleId)).findFirst().orElseThrow();
        assertTrue(start.getTime() < 14.0 * 3600.0);
        assertTrue(end.getTime() > 17.0 * 3600.0);
        assertEquals(10000.0, end.getCharge(), 1e-8, "Both policies must reach the same full departure charge");
        var transfers = events.stream().filter(e -> e.getVehicleId().equals(vehicleId)).toList();
        assertFalse(transfers.isEmpty());
        for (var event : transfers) {
            assertTrue(event.getTime() >= chargingWindowStart && event.getTime() < chargingWindowEnd);
            assertTrue(event.getTime() > start.getTime() && event.getTime() < end.getTime());
            assertEquals(0.0, event.getTime() % 60.0);
            assertTrue(event.getEnergy() > 0.0 && event.getEnergy() <= 60.0);
        }
        double energy = transfers.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum();
        assertEquals(end.getCharge() - start.getCharge(), energy, 1e-8);
        return energy;
    }
}
