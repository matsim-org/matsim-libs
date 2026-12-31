package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.discharging.DrivingEnergyConsumptionEvent;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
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
import org.matsim.contrib.ev.strategic.v2g.V2GAttributes;
import org.matsim.contrib.ev.strategic.v2g.V2GChargingTariff;
import org.matsim.contrib.ev.strategic.v2g.V2GConfigGroup;
import org.matsim.contrib.ev.strategic.v2g.V2GOperatorParameters;
import org.matsim.contrib.ev.strategic.v2g.V2GOperatorParameters.ResolutionAlgorithm;
import org.matsim.contrib.ev.strategic.v2g.V2GOps;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.controler.listener.StartupListener;
import org.matsim.core.population.io.PopulationReader;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.testcases.MatsimTestUtils;

import com.google.inject.Key;

class DailySmartChargingIntegrationTest {
    static java.util.stream.Stream<Arguments> executionModes() {
        return java.util.Arrays.stream(ResolutionAlgorithm.values()).flatMap(algorithm ->
                java.util.stream.Stream.of("qsim", "dsim").map(mobsim -> Arguments.of(algorithm, mobsim)));
    }
    private static final Logger log = LogManager.getLogger(DailySmartChargingIntegrationTest.class);

    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @ParameterizedTest
    @MethodSource("executionModes")
    void dailyTargetsBeatFullAndMyopicAndV2GTradesWithoutChangingDepartureSocs(ResolutionAlgorithm algorithm, String mobsim) {
        // All agents travel the same route, with identical batteries and no shared
        // plug bottleneck. Daily charging can defer the first session entirely.
        var builder = TestScenarioBuilder.forParameterizedTest(utils)
                .setMobsim(mobsim).setNumberOfThreads(2)
                .enableStrategicCharging(1)
                .addWorkCharger(4, 4, 5, 2.0 / 3.0, "default")
                .addWorkCharger(8, 8, 5, 2.0 / 3.0, "default")
                .setElectricVehicleRange(10000.0);
        for (String id : List.of("daily", "myopic", "conventional", "myopic-v2g", "daily-v2g")) {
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
        config.setAnalysisInterval(1800); // multiple of the 600-second charging step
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
        for (String strategy : List.of(MyopicSmartPowerStrategy.NAME, DailySmartPowerStrategy.NAME)) {
            var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId(strategy + "-v2g"));
            StrategicChargingUtils.setPowerStrategy(person, strategy);
            V2GAttributes.setOperator(person, "operator");
            V2GAttributes.setMaximumSoc(person, 1.0);
        }
        // Each V2G user supplies targets from its own power strategy.
        var infrastructure = (ChargingInfrastructureSpecification) scenario.scenario().getScenarioElement("infrastructure");
        infrastructure.getChargerSpecifications().values().forEach(c -> V2GAttributes.setOperator(c, "operator"));
        // Export earnings must offset the costly myopic departure targets and the
        // operator's markup before V2G can beat daily charging at 0.2/kWh.
        var feedingPrices = TimeSequence.builder(0.0).breakpoint(13 * 3600, 1.6).breakpoint(14 * 3600, 0.0)
                .breakpoint(15 * 3600, 1.6).breakpoint(16 * 3600, 0.0).build();
        var operator = new V2GOperatorParameters();
        operator.setOperatorId("operator");
        operator.setTimestep(1200);
        operator.setChargingPrice_kWh(prices);
        operator.setFeedingPrice_kWh(feedingPrices);
        operator.setInitialPrice_kWh(0.1);
        operator.setMinimumProfitMargin(1.1);
        operator.setResolutionAlgorithm(algorithm);
        var v2gConfig = new V2GConfigGroup();
        v2gConfig.addOperator(operator);
        scenario.config().addModule(v2gConfig);
        var collector = new EnergyEventCollector();
        List<EnergyChargedEvent> events = collector.charging;
        List<DrivingEnergyConsumptionEvent> driving = collector.driving;
        V2GChargingTariff[] tariff = new V2GChargingTariff[1];
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                var tariffProvider = binder().getProvider(Key.get(V2GChargingTariff.class, V2GOps.operator("operator")));
                addControllerListenerBinding().toInstance((StartupListener) event -> tariff[0] = tariffProvider.get());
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
        assertEquals(10, scenario.tracker().chargingStartEvents.size());
        assertEquals(10, scenario.tracker().chargingEndEvents.size());
        assertEquals(10, scenario.tracker().finishChargingProcessEvents.size());

        Map<String, Double> netCosts = new HashMap<>();
        for (String id : List.of("daily", "myopic", "conventional", "myopic-v2g", "daily-v2g")) {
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
                if (!id.endsWith("-v2g")) {
                    assertTrue(event.getEnergy() > 0.0);
                }
            });
            // ChargingCostHelper ignores negative power, so evaluate exported
            // energy as a positive quantity at the feeding price, then subtract it.
            double actualCost = transfers.stream().mapToDouble(event -> Math.signum(event.getEnergy())
                     * ChargingCostHelper.calculateChargingCost(
                             event.getTime(), event.getTime() + 600.0,
                             TimeSequence.of(Math.abs(event.getEnergy()) / 600.0),
                             event.getEnergy() >= 0 ? prices : feedingPrices)).sum();
            netCosts.put(id, actualCost);
            if (id.endsWith("-v2g")) {
                assertTrue(transfers.stream().anyMatch(e -> e.getEnergy() < 0.0));
                assertTrue(transfers.stream().mapToDouble(e -> Math.max(0.0, e.getEnergy())).sum() > 8400.0);
                // Compare wholesale costs, not V2G's iteration-lagged retail score.
                continue;
            }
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
        var myopicSessions = scenario.tracker().chargingEndEvents.stream()
                .filter(e -> e.getVehicleId().equals(Id.createVehicleId("myopic"))).toList();
        var v2gSessions = scenario.tracker().chargingEndEvents.stream()
                .filter(e -> e.getVehicleId().equals(Id.createVehicleId("myopic-v2g"))).toList();
        assertEquals(2, v2gSessions.size());
        for (int i = 0; i < myopicSessions.size(); i++) {
            assertEquals(myopicSessions.get(i).getCharge(), v2gSessions.get(i).getCharge(), 1e-7,
                    algorithm + " departure SoC at slot " + i);
        }
        // The iteration-end update applies to the next iteration; explicitly reprice
        // today's realized transfers without changing the recorded plan scores.
        // Both members share a tariff based on the operator's aggregate costs.
        var statistics = tariff[0].getStatistics();
        double operatorNetCost = netCosts.get("myopic-v2g") + netCosts.get("daily-v2g");
        assertEquals(operatorNetCost, statistics.purchasingCost() - statistics.feedingRevenue(), 1e-10);
        assertEquals(2 * 8400.0, statistics.netDeliveredEnergy(), 1e-7);
        double totalUpdatedV2GCost = 0.0;
        for (String strategy : List.of("myopic", "daily")) {
            String id = strategy + "-v2g";
            var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId(id));
            var plan = ChargingPlans.get(person.getSelectedPlan()).getSelectedPlan();
            assertTrue(plan.getChargingActivities().stream().allMatch(a -> a.getTariffId().equals(tariff[0].getId())), id);
            if (strategy.equals("daily")) {
                // The flat managed tariff can produce different targets from the
                // time-varying ordinary tariff. Check its own optimized targets.
                var managedInformation = assertInstanceOf(DailyInformation.class, plan.getPowerInformation());
                var sessions = scenario.tracker().chargingEndEvents.stream()
                        .filter(e -> e.getVehicleId().equals(Id.createVehicleId(id))).toList();
                assertEquals(2, managedInformation.targetSocs.size());
                for (int i = 0; i < sessions.size(); i++) {
                    assertEquals(managedInformation.targetSocs.get(i) * 10000.0, sessions.get(i).getCharge(), 1e-7, id);
                }
            } else {
                assertInstanceOf(MyopicSmartPowerStrategy.Information.class, plan.getPowerInformation());
            }
            assertTrue(netCosts.get(id) < netCosts.get(strategy), algorithm + " wholesale net costs: " + netCosts);
            double updatedV2GCost = events.stream()
                    .filter(e -> e.getVehicleId().equals(Id.createVehicleId(id)))
                    .mapToDouble(e -> tariff[0].calculateChargingCost(person.getId(), e.getChargerId(),
                            e.getTime(), e.getTime() + 600.0, TimeSequence.of(e.getEnergy() / 600.0))).sum();
            assertEquals(EvUnits.J_to_kWh(8400.0) * statistics.price_kWh(), updatedV2GCost, 1e-10, id);
            totalUpdatedV2GCost += updatedV2GCost;
            log.info("{}: {} bill = {}; {} bill recalculated at updated tariff = {} ({} per kWh)",
                    algorithm, strategy, netCosts.get(strategy), id, updatedV2GCost, statistics.price_kWh());
            assertTrue(updatedV2GCost < netCosts.get(strategy),
                    algorithm + " " + id + " updated bill: " + updatedV2GCost + "; baseline bill: " + netCosts.get(strategy));
        }
        assertEquals(operator.getMinimumProfitMargin() * Math.max(0.0, operatorNetCost), totalUpdatedV2GCost, 1e-10);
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
