package org.matsim.contrib.ev.strategic.v2g;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.EnergyChargedEventHandler;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlansConverter;
import org.matsim.contrib.ev.strategic.power.MyopicSmartPowerStrategy;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.contrib.ev.strategic.v2g.V2GOperatorParameters.ResolutionAlgorithm;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.controler.listener.StartupListener;
import org.matsim.testcases.MatsimTestUtils;

import com.google.inject.Key;

class V2GIntegrationTest {
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void moduleDispatchesSignedEnergyAndRegistersTariffAndSerializableStrategy(ResolutionAlgorithm algorithm) {
        var scenario = new TestScenarioBuilder(utils).enableStrategicCharging(1)
                .setSimulationEndTime(36000)
                .addWorkCharger(4, 4, 2, 2.0 / 3.0, "default")
                .addWorkCharger(6, 6, 2, 2.0 / 3.0, "default")
                .addPerson("operator-user", 0.8)
                .addActivity("home", 0, 0, 3600)
                .addActivity("work", 4, 4, 28800)
                .addActivity("home", 0, 0)
                .addPerson("second-user", 0.8)
                .addActivity("home", 0, 0, 3600)
                .addActivity("work", 6, 6, 28800)
                .addActivity("home", 0, 0)
                .build();
        EvConfigGroup.get(scenario.config()).setChargeTimeStep(300);
        WithinDayEvConfigGroup.get(scenario.config()).setMaximumQueueTime(600);
        var strategic = StrategicChargingConfigGroup.get(scenario.config());
        strategic.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);
        ((RandomChargingPlanInnovator.Parameters) strategic.getInnovationParameters()).setActivityInclusionProbability(1.0);
        var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("operator-user"));
        V2GAttributes.setOperator(person, "operator");
        V2GAttributes.setMinimumSoc(person, 0.2);
        V2GAttributes.setMaximumSoc(person, 0.8);
        StrategicChargingUtils.setPowerStrategy(person, MyopicSmartPowerStrategy.NAME);
        var secondPerson = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("second-user"));
        V2GAttributes.setOperator(secondPerson, "second");
        V2GAttributes.setMinimumSoc(secondPerson, 0.2);
        V2GAttributes.setMaximumSoc(secondPerson, 0.8);
        StrategicChargingUtils.setPowerStrategy(secondPerson, MyopicSmartPowerStrategy.NAME);
        var infrastructure = (ChargingInfrastructureSpecification) scenario.scenario().getScenarioElement("infrastructure");
        infrastructure.getChargerSpecifications().values().forEach(c -> V2GAttributes.setOperator(c,
                c.getId().toString().contains("6:6") ? "second" : "operator"));
        var parameters = new V2GOperatorParameters();
        parameters.setOperatorId("operator");
        parameters.setTimestep(900);
        parameters.setMaximumChargingPower_kW(TimeSequence.of(600.0 / 900.0 / 1000.0));
        parameters.setMaximumFeedingPower_kW(TimeSequence.of(600.0 / 900.0 / 1000.0));
        parameters.setMinimumProfitMargin(1.2);
        parameters.setInitialPrice_kWh(0.3);
        parameters.setChargingPrice_kWh(TimeSequence.of(0.1));
        parameters.setRawFeedingPrice_kWh("0.0;15000=1.0;18000=0.0");
        parameters.setResolutionAlgorithm(algorithm);
        var v2gConfig = new V2GConfigGroup();
        v2gConfig.addOperator(parameters);
        var secondParameters = new V2GOperatorParameters();
        secondParameters.setOperatorId("second");
        secondParameters.setTimestep(900);
        secondParameters.setMaximumChargingPower_kW(TimeSequence.of(300.0 / 900.0 / 1000.0));
        secondParameters.setMaximumFeedingPower_kW(TimeSequence.of(300.0 / 900.0 / 1000.0));
        secondParameters.setInitialPrice_kWh(0.4);
        secondParameters.setMinimumProfitMargin(1.1);
        secondParameters.setChargingPrice_kWh(TimeSequence.of(0.2));
        secondParameters.setRawFeedingPrice_kWh("0.0;15000=1.0;18000=0.0");
        secondParameters.setResolutionAlgorithm(algorithm);
        v2gConfig.addOperator(secondParameters);
        scenario.config().addModule(v2gConfig);
        List<EnergyChargedEvent> transfers = new ArrayList<>();
        V2GChargingTariff[] tariff = new V2GChargingTariff[1];
        V2GOperator[] operator = new V2GOperator[1];
        V2GChargingTariff[] secondTariff = new V2GChargingTariff[1];
        V2GOperator[] secondOperator = new V2GOperator[1];
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                addEventHandlerBinding().toInstance((EnergyChargedEventHandler) transfers::add);
                addControllerListenerBinding().toInstance((IterationStartsListener) event -> transfers.clear());
                var tariffProvider = binder().getProvider(Key.get(V2GChargingTariff.class, V2GOps.operator("operator")));
                var operatorProvider = binder().getProvider(Key.get(V2GOperator.class, V2GOps.operator("operator")));
                var secondTariffProvider = binder().getProvider(Key.get(V2GChargingTariff.class, V2GOps.operator("second")));
                var secondOperatorProvider = binder().getProvider(Key.get(V2GOperator.class, V2GOps.operator("second")));
                var registryProvider = binder().getProvider(ChargingTariffRegistry.class);
                addControllerListenerBinding().toInstance((StartupListener) event -> {
                    tariff[0] = tariffProvider.get();
                    operator[0] = operatorProvider.get();
                    secondTariff[0] = secondTariffProvider.get();
                    secondOperator[0] = secondOperatorProvider.get();
                    assertNotSame(operator[0], secondOperator[0]);
                    assertSame(operator[0], operatorProvider.get());
                    assertSame(secondOperator[0], secondOperatorProvider.get());
                    assertSame(secondTariff[0], registryProvider.get().getTariff(secondTariff[0].getId()));
                    assertSame(tariff[0], registryProvider.get().getTariff(tariff[0].getId()));
                    for (var charger : infrastructure.getChargerSpecifications().values()) {
                        boolean firstOperator = "operator".equals(V2GAttributes.getOperator(charger));
                        assertEquals(firstOperator, tariff[0].checkAvailability(person.getId(), charger.getId()));
                        assertEquals(!firstOperator, secondTariff[0].checkAvailability(secondPerson.getId(), charger.getId()));
                        assertFalse(tariff[0].checkAvailability(secondPerson.getId(), charger.getId()));
                        assertFalse(secondTariff[0].checkAvailability(person.getId(), charger.getId()));
                    }
                    assertEquals(1, registryProvider.get().getAvailableTariffs(person.getId(),
                            infrastructure.getChargerSpecifications().values().stream()
                                    .filter(c -> "operator".equals(V2GAttributes.getOperator(c))).findFirst().orElseThrow().getId()).stream()
                            .filter(t -> t == tariff[0]).count());
                });
            }
        });
        scenario.controller().run();

        assertTrue(scenario.tracker().personStuckEvents.isEmpty());
        assertTrue(transfers.stream().anyMatch(e -> e.getEnergy() > 0.0));
        assertTrue(transfers.stream().anyMatch(e -> e.getEnergy() < 0.0));
        assertEquals(0, operator[0].getInfeasibleReplans());
        assertEquals(0, secondOperator[0].getInfeasibleReplans());
        var firstTransfers = transfers.stream().filter(e -> "operator".equals(V2GAttributes.getOperator(
                infrastructure.getChargerSpecifications().get(e.getChargerId())))).toList();
        var secondTransfers = transfers.stream().filter(e -> "second".equals(V2GAttributes.getOperator(
                infrastructure.getChargerSpecifications().get(e.getChargerId())))).toList();
        assertTrue(firstTransfers.stream().allMatch(e -> Math.abs(e.getEnergy()) <= 200.0 + 1e-6));
        assertTrue(secondTransfers.stream().allMatch(e -> Math.abs(e.getEnergy()) <= 100.0 + 1e-6));
        assertTrue(secondTransfers.stream().anyMatch(e -> e.getEnergy() > 0));
        assertTrue(secondTransfers.stream().anyMatch(e -> e.getEnergy() < 0));
        assertEquals(secondTransfers.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum(),
                secondTariff[0].getStatistics().netDeliveredEnergy(), 1e-6);
        assertEquals(firstTransfers.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum(),
                tariff[0].getStatistics().netDeliveredEnergy(), 1e-6);
        for (long interval : firstTransfers.stream().map(e -> (long) (e.getTime() / 900)).distinct().toList()) {
            var inInterval = firstTransfers.stream().filter(e -> (long) (e.getTime() / 900) == interval).toList();
            assertTrue(inInterval.stream().mapToDouble(e -> Math.max(0.0, e.getEnergy())).sum() <= 600 + 1e-6);
            assertTrue(inInterval.stream().mapToDouble(e -> Math.max(0.0, -e.getEnergy())).sum() <= 600 + 1e-6);
        }
        for (long interval : secondTransfers.stream().map(e -> (long) (e.getTime() / 900)).distinct().toList()) {
            var inInterval = secondTransfers.stream().filter(e -> (long) (e.getTime() / 900) == interval).toList();
            assertTrue(inInterval.stream().mapToDouble(e -> Math.max(0.0, e.getEnergy())).sum() <= 300 + 1e-6);
            assertTrue(inInterval.stream().mapToDouble(e -> Math.max(0.0, -e.getEnergy())).sum() <= 300 + 1e-6);
        }
        var selected = ChargingPlans.get(person.getSelectedPlan()).getSelectedPlan();
        assertInstanceOf(MyopicSmartPowerStrategy.Information.class, selected.getPowerInformation());
        assertEquals(tariff[0].getId(), selected.getChargingActivities().getFirst().getTariffId());
        var secondSelected = ChargingPlans.get(secondPerson.getSelectedPlan()).getSelectedPlan();
        assertEquals(secondTariff[0].getId(), secondSelected.getChargingActivities().getFirst().getTariffId());
        var converter = new ChargingPlansConverter(Map.of(MyopicSmartPowerStrategy.NAME, MyopicSmartPowerStrategy.Information.class));
        var restored = converter.convert(converter.convertToString(ChargingPlans.get(person.getSelectedPlan())));
        assertInstanceOf(MyopicSmartPowerStrategy.Information.class, restored.getSelectedPlan().getPowerInformation());
    }
}
