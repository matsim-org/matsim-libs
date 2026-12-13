package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.discharging.DrivingEnergyConsumptionEvent;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlansConverter;
import org.matsim.contrib.ev.strategic.power.DailySmartPowerStrategy;
import org.matsim.contrib.ev.strategic.power.DailySmartPowerStrategy.DailyInformation;
import org.matsim.contrib.ev.strategic.power.MyopicSmartPowerStrategy;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.MinimalCostChargerSelector;
import org.matsim.contrib.ev.strategic.tariff.ChargingCostHelper;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.contrib.ev.strategic.utils.EnergyEventCollector;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.population.io.PopulationReader;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.testcases.MatsimTestUtils;

class DailySmartChargingIntegrationTest {
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @ParameterizedTest
    @ValueSource(strings = { "qsim", "dsim" })
    void dailyTargetsBeatFullAndMyopicWithoutChangingFinalSoc(String mobsim) {
        // All agents travel the same route, with identical batteries and no shared
        // plug bottleneck. Daily charging can defer the first session entirely.
        var builder = new TestScenarioBuilder(utils)
                .setMobsim(mobsim).setNumberOfThreads(2)
                .enableStrategicCharging(1)
                .addWorkCharger(4, 4, 5, 2.0 / 3.0, "default")
                .addWorkCharger(8, 8, 5, 2.0 / 3.0, "default")
                .setElectricVehicleRange(10000.0);
        for (String id : List.of("daily", "myopic", "conventional")) {
            builder.addPerson(id, 0.48)
                    .addActivity("home", 0, 0, 8.0 * 3600.0)
                    .addActivity("work", 4, 4, 14.0 * 3600.0)
                    .addActivity("work", 8, 8, 22.0 * 3600.0)
                    .addActivity("home", 0, 0);
        }
        var scenario = builder.build();
        EvConfigGroup.get(scenario.config()).setChargeTimeStep(600);
        ConfigUtils.addOrGetModule(scenario.config(), WithinDayEvConfigGroup.class).setMaximumQueueTime(1200.0);
        var config = StrategicChargingConfigGroup.get(scenario.config());
        config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);
        config.setChargerSelector(MinimalCostChargerSelector.NAME);
        config.getScoringParameters().setCost(-2.0);
        ((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters()).setActivityInclusionProbability(1.0);
        var prices = TimeSequence.builder(0.8)
                .breakpoint(12.0 * 3600.0, 0.6).breakpoint(13.0 * 3600.0, 0.8)
                .breakpoint(16.0 * 3600.0, 0.2).breakpoint(21.0 * 3600.0, 0.8).build();
        var costs = new UniformChargingTariffParameters();
        costs.setChargingPrice_kWh(prices);
        config.addParameterSet(costs);
        for (var person : scenario.scenario().getPopulation().getPersons().values()) {
            StrategicChargingUtils.setMinimumSoc(person, 0.1);
            // The final drive consumes 3600 J; full departure leaves 6400 J.
            StrategicChargingUtils.setMinimumEndSoc(person, 0.64);
        }
        var daily = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("daily"));
        var myopic = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("myopic"));
        StrategicChargingUtils.setPowerStrategy(daily, DailySmartPowerStrategy.NAME);
        StrategicChargingUtils.setPowerStrategy(myopic, MyopicSmartPowerStrategy.NAME);
        var collector = new EnergyEventCollector();
        List<EnergyChargedEvent> events = collector.charging;
        List<DrivingEnergyConsumptionEvent> driving = collector.driving;
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                addEventHandlerBinding().toInstance(collector);
                addControllerListenerBinding().toInstance((IterationStartsListener) event -> {
                    events.clear();
                    driving.clear();
                });
            }
        });

        scenario.controller().run();

        assertTrue(scenario.tracker().personStuckEvents.isEmpty());
        assertTrue(scenario.tracker().abortCharingProcessEvents.isEmpty());
        assertTrue(scenario.tracker().queuedAtChargerEvents.isEmpty());
        assertEquals(6, scenario.tracker().chargingStartEvents.size());
        assertEquals(6, scenario.tracker().chargingEndEvents.size());
        assertEquals(6, scenario.tracker().finishChargingProcessEvents.size());

        Map<String, Double> netCosts = new HashMap<>();
        for (String id : List.of("daily", "myopic", "conventional")) {
            var vehicleId = Id.createVehicleId(id);
            var transfers = events.stream().filter(e -> e.getVehicleId().equals(vehicleId)).toList();
            assertEquals(8400.0, transfers.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum(), 1e-7, id);
            var sessions = scenario.tracker().chargingEndEvents.stream()
                    .filter(e -> e.getVehicleId().equals(vehicleId)).toList();
            assertEquals(10000.0, sessions.getLast().getCharge(), 1e-7, id);
            var drives = driving.stream().filter(e -> e.getVehicleId().equals(vehicleId)).toList();
            assertEquals(6800.0, drives.stream().mapToDouble(DrivingEnergyConsumptionEvent::getEnergy).sum(), 1e-7, id);
            assertEquals(6400.0, drives.getLast().getEndCharge(), 1e-7, id);
            assertTrue(drives.stream().allMatch(e -> e.getEndCharge() >= 1000.0 - 1e-7), id);
            transfers.forEach(event -> {
                assertEquals(0.0, event.getTime() % 600.0);
                assertTrue(Math.abs(event.getEnergy()) <= 400.0 + 1e-7);
                assertTrue(event.getEnergy() > 0.0);
            });
            double actualCost = transfers.stream().mapToDouble(event -> ChargingCostHelper.calculateChargingCost(
                             event.getTime(), event.getTime() + 600.0,
                             TimeSequence.of(Math.abs(event.getEnergy()) / 600.0),
                              prices)).sum();
            netCosts.put(id, actualCost);
            var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId(id));
            var chargingPlan = ChargingPlans.get(person.getSelectedPlan()).getSelectedPlan();
            double expectedCost = switch (id) {
                case "daily" -> EvUnits.J_to_kWh(8400.0) * 0.2;
                case "myopic" -> EvUnits.J_to_kWh(2400.0) * 0.6
                        + EvUnits.J_to_kWh(4400.0) * 0.8 + EvUnits.J_to_kWh(1600.0) * 0.2;
                default -> EvUnits.J_to_kWh(8400.0) * 0.8;
            };
            assertEquals(expectedCost, actualCost, 1e-10, id);
            assertEquals(-2.0 * expectedCost, chargingPlan.getScore(), 1e-10, id);
        }
        var dailyPlan = ChargingPlans.get(daily.getSelectedPlan()).getSelectedPlan();
        var myopicPlan = ChargingPlans.get(myopic.getSelectedPlan()).getSelectedPlan();
        var conventional = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("conventional"));
        assertTrue(dailyPlan.getScore() > myopicPlan.getScore());
        assertTrue(myopicPlan.getScore() > ChargingPlans.get(conventional.getSelectedPlan()).getSelectedPlan().getScore());
        var information = assertInstanceOf(DailyInformation.class, dailyPlan.getPowerInformation());
        assertEquals(2, information.targetSocs.size());
        assertEquals(0.32, information.targetSocs.get(0), 1e-9);
        assertEquals(1.0, information.targetSocs.get(1), 1e-9);
        assertTrue(events.stream().filter(e -> e.getVehicleId().equals(Id.createVehicleId("daily")))
                .allMatch(e -> e.getTime() >= 16.0 * 3600.0 && e.getTime() < 21.0 * 3600.0));

        var restored = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        var reader = new PopulationReader(restored);
        reader.putAttributeConverter(ChargingPlans.class, new ChargingPlansConverter(Map.of(
                DailySmartPowerStrategy.NAME, DailyInformation.class,
                MyopicSmartPowerStrategy.NAME, MyopicSmartPowerStrategy.Information.class)));
        reader.readFile(utils.getOutputDirectory() + "/output_plans.xml.gz");
        var restoredPlan = ChargingPlans.get(restored.getPopulation().getPersons().get(daily.getId()).getSelectedPlan())
                .getSelectedPlan();
        assertEquals(information.targetSocs, ((DailyInformation) restoredPlan.getPowerInformation()).targetSocs);
    }
}
