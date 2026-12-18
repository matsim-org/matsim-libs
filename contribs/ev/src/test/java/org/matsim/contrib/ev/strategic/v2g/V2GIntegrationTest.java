package org.matsim.contrib.ev.strategic.v2g;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.io.IOException;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysisListener;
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
import org.matsim.core.utils.io.IOUtils;

import com.google.inject.Key;

class V2GIntegrationTest {
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @ParameterizedTest
    @EnumSource(ResolutionAlgorithm.class)
    void moduleDispatchesSignedEnergyAndRegistersTariffAndSerializableStrategy(ResolutionAlgorithm algorithm) throws IOException {
        var scenario = TestScenarioBuilder.forParameterizedTest(utils).enableStrategicCharging(1)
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
        strategic.setAnalysisInterval(1800);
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
        double[] customerPrices = new double[2];
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                addEventHandlerBinding().toInstance((EnergyChargedEventHandler) transfers::add);
                addControllerListenerBinding().toInstance((IterationStartsListener) event -> {
                    transfers.clear();
                    customerPrices[0] = tariff[0].getStatistics().price_kWh();
                    customerPrices[1] = secondTariff[0].getStatistics().price_kWh();
                });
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

        var totals = readCsv(utils.getOutputDirectory() + ChargingTariffAnalysisListener.TOTALS_FILE);
        var profiles = readCsv(utils.getOutputDirectory() + "ITERS/it.1/1." + ChargingTariffAnalysisListener.PROFILES_FILE);
        var gridProfiles = readCsv(utils.getOutputDirectory() + "ITERS/it.1/1." + ChargingTariffAnalysisListener.V2G_FILE);
        var details = readCsv(utils.getOutputDirectory() + "ITERS/it.1/1." + ChargingTariffAnalysisListener.DETAILS_FILE);
        for (int i = 0; i < 2; i++) {
            var actualTariff = i == 0 ? tariff[0] : secondTariff[0];
            var actualTransfers = i == 0 ? firstTransfers : secondTransfers;
            String tariffId = actualTariff.getId().toString();
            var total = totals.stream().filter(r -> r.get("iteration").equals("1") && r.get("tariff_id").equals(tariffId))
                    .findFirst().orElseThrow();
            var tariffProfile = profiles.stream().filter(r -> r.get("tariff_id").equals(tariffId)).toList();
            var gridProfile = gridProfiles.stream().filter(r -> r.get("tariff_id").equals(tariffId)).toList();
            var tariffDetails = details.stream().filter(r -> r.get("tariff_id").equals(tariffId)).toList();
            assertFalse(tariffProfile.isEmpty());
            assertEquals(tariffProfile.size(), gridProfile.size());
            assertTrue(tariffProfile.stream().allMatch(r -> number(r, "interval_end_time") - number(r, "interval_start_time") == 1800));
            assertEquals(actualTransfers.stream().mapToDouble(e -> Math.max(0, e.getEnergy()) / EvUnits.J_PER_kWh).sum(),
                    number(total, "import_energy_kWh"), 1e-10);
            assertEquals(actualTransfers.stream().mapToDouble(e -> Math.max(0, -e.getEnergy()) / EvUnits.J_PER_kWh).sum(),
                    number(total, "export_energy_kWh"), 1e-10);
            assertEquals(actualTransfers.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum() / EvUnits.J_PER_kWh * customerPrices[i],
                    number(total, "expenditure_EUR"), 1e-10);
            for (String column : List.of("import_energy_kWh", "export_energy_kWh", "expenditure_EUR")) {
                assertEquals(number(total, column), tariffProfile.stream().mapToDouble(r -> number(r, column)).sum(), 1e-10);
                assertEquals(number(total, column), tariffDetails.stream().mapToDouble(r -> number(r, column)).sum(), 1e-10);
            }
            assertEquals(actualTariff.getStatistics().purchasingCost(),
                    gridProfile.stream().mapToDouble(r -> number(r, "purchasing_cost")).sum(), 1e-10);
            assertEquals(actualTariff.getStatistics().feedingRevenue(),
                    gridProfile.stream().mapToDouble(r -> number(r, "feeding_revenue")).sum(), 1e-10);
            assertTrue(tariffDetails.stream().allMatch(r -> !r.get("attempt_index").isEmpty()));
            assertFalse(tariffDetails.getFirst().isMapped("record_type"));
        }
    }

    private static List<CSVRecord> readCsv(String path) throws IOException {
        try (var parser = CSVFormat.DEFAULT.withDelimiter(';').withFirstRecordAsHeader().parse(IOUtils.getBufferedReader(path))) {
            return parser.getRecords();
        }
    }

    private static double number(CSVRecord record, String column) {
        return Double.parseDouble(record.get(column));
    }
}
