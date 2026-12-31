package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.power.DailySmartPowerStrategy;
import org.matsim.contrib.ev.strategic.power.MyopicSmartPowerStrategy;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.MinimalCostChargerSelector;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.contrib.ev.strategic.utils.EnergyEventCollector;
import org.matsim.contrib.ev.strategic.v2g.V2GAttributes;
import org.matsim.contrib.ev.strategic.v2g.V2GConfigGroup;
import org.matsim.contrib.ev.strategic.v2g.V2GOperatorParameters;
import org.matsim.contrib.ev.strategic.v2g.V2GOperatorParameters.ResolutionAlgorithm;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.testcases.MatsimTestUtils;

class ManagedChargingIntegrationTest {
    static java.util.stream.Stream<Arguments> executionModes() {
        return java.util.Arrays.stream(ResolutionAlgorithm.values()).flatMap(algorithm ->
                java.util.stream.Stream.of("qsim", "dsim").map(mobsim -> Arguments.of(algorithm, mobsim)));
    }
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @ParameterizedTest
    @MethodSource("executionModes")
    void dailyAndMyopicDelegateOnlyTheSelectedManagedSession(ResolutionAlgorithm algorithm, String mobsim) {
        run(algorithm, false, mobsim);
    }

    @ParameterizedTest
    @MethodSource("executionModes")
    void dailyReplansOrdinaryChargingAfterSharedV2GCapacityCausesShortfall(ResolutionAlgorithm algorithm, String mobsim) {
        run(algorithm, true, mobsim);
    }

    private void run(ResolutionAlgorithm algorithm, boolean constrained, String mobsim) {
        var builder = TestScenarioBuilder.forParameterizedTest(utils).enableStrategicCharging(1)
                .setMobsim(mobsim).setNumberOfThreads(2)
                .addWorkCharger(4, 4, 2, 2.0 / 3.0, "default")
                .addWorkCharger(8, 8, 2, 2.0 / 3.0, "default").setElectricVehicleRange(10000.0);
        for (String id : List.of("a-myopic", "z-daily")) {
            builder.addPerson(id, 0.48).addActivity("home", 0, 0, 8 * 3600)
                    .addActivity("work", 4, 4, 14 * 3600).addActivity("work", 8, 8, 22 * 3600)
                    .addActivity("home", 0, 0);
        }
        var scenario = builder.build();
        EvConfigGroup.get(scenario.config()).setChargeTimeStep(600);
        WithinDayEvConfigGroup.get(scenario.config()).setMaximumQueueTime(1200);
        var config = StrategicChargingConfigGroup.get(scenario.config());
        config.setAnalysisInterval(1800); // multiple of the 600-second charging step
        config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);
        config.setChargerSelector(MinimalCostChargerSelector.NAME);
        ((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters()).setActivityInclusionProbability(1.0);
        var ordinary = new UniformChargingTariffParameters();
        ordinary.setChargingPrice_kWh(TimeSequence.of(0.8));
        config.addParameterSet(ordinary);
        for (var person : scenario.scenario().getPopulation().getPersons().values()) {
            StrategicChargingUtils.setMinimumSoc(person, 0.1);
            StrategicChargingUtils.setMinimumEndSoc(person, 0.64);
            StrategicChargingUtils.setPowerStrategy(person, person.getId().toString().equals("z-daily")
                    ? DailySmartPowerStrategy.NAME : MyopicSmartPowerStrategy.NAME);
            V2GAttributes.setOperator(person, "operator");
            V2GAttributes.setMaximumSoc(person, 1.0);
            // No V2G departure attributes and no V2G PowerStrategy selection.
        }
        var infrastructure = (ChargingInfrastructureSpecification) scenario.scenario().getScenarioElement("infrastructure");
        infrastructure.getChargerSpecifications().values().stream().filter(c -> c.getId().toString().contains("4:4"))
                .forEach(c -> V2GAttributes.setOperator(c, "operator"));
        var parameters = new V2GOperatorParameters();
        parameters.setOperatorId("operator");
        parameters.setTimestep(1200);
        parameters.setInitialPrice_kWh(0.1);
        parameters.setMinimumProfitMargin(1.1);
        parameters.setChargingPrice_kWh(TimeSequence.of(0.1));
        parameters.setFeedingPrice_kWh(constrained ? TimeSequence.of(0.0)
                : TimeSequence.readDouble("0.0;39600=1.0;43200=0.0"));
        parameters.setMaximumChargingPower_kW(TimeSequence.of(constrained ? 0.0004 : Double.POSITIVE_INFINITY));
        parameters.setResolutionAlgorithm(algorithm);
        var v2g = new V2GConfigGroup();
        v2g.addOperator(parameters);
        scenario.config().addModule(v2g);
        var collector = new EnergyEventCollector();
        List<EnergyChargedEvent> transfers = collector.charging;
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                addEventHandlerBinding().toInstance(collector);
                addControllerListenerBinding().toInstance((IterationStartsListener) event -> transfers.clear());
            }
        });
        scenario.controller().run();
        assertTrue(scenario.tracker().personStuckEvents.isEmpty());
        assertTrue(scenario.tracker().abortCharingProcessEvents.isEmpty());
        for (String id : List.of("a-myopic", "z-daily")) {
            var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId(id));
            var plan = ChargingPlans.getSelected(person);
            assertEquals(2, plan.getChargingActivities().size());
            assertEquals("v2g:operator", plan.getChargingActivities().getFirst().getTariffId().toString());
            assertEquals(UniformChargingTariff.ID, plan.getChargingActivities().getLast().getTariffId());
            assertEquals(id.equals("z-daily") ? "daily" : "myopic", plan.getPowerInformation().getStrategy());
            var sessions = scenario.tracker().chargingEndEvents.stream()
                    .filter(e -> e.getVehicleId().equals(Id.createVehicleId(id))).toList();
            assertEquals(2, sessions.size());
            assertEquals(10000.0, sessions.getLast().getCharge(), 1e-6);
            if (!constrained) {
                assertEquals(10000.0, sessions.getFirst().getCharge(), 1e-6);
                assertTrue(transfers.stream().anyMatch(e -> e.getVehicleId().equals(Id.createVehicleId(id)) && e.getEnergy() < 0));
            } else if (id.equals("z-daily")) {
                assertTrue(sessions.getFirst().getCharge() < 10000.0 - 1e-6);
                double laterEnergy = transfers.stream().filter(e -> e.getVehicleId().equals(Id.createVehicleId(id))
                        && e.getChargerId().equals(sessions.getLast().getChargerId())).mapToDouble(EnergyChargedEvent::getEnergy).sum();
                assertTrue(laterEnergy > 1600.0 + 1e-6, "ordinary charging must compensate the V2G shortfall");
            }
        }
    }
}
