package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.apache.commons.csv.CSVFormat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.EnergyChargedEventHandler;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysisListener;
import org.matsim.contrib.ev.strategic.power.DailySmartPowerStrategy;
import org.matsim.contrib.ev.strategic.power.MyopicSmartPowerStrategy;
import org.matsim.contrib.ev.strategic.replanning.innovator.ChargerWithTariff;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.ChargerSelector;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffEvent;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffEventListener;
import org.matsim.contrib.ev.strategic.tariff.attribute_based.AttributeBasedChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder.TestScenario;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder.ActivityBasedCandidate;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder.LegBasedCandidate;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.core.utils.io.IOUtils;

class OnlineChargingTariffIntegrationTest {
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @ParameterizedTest
    @ValueSource(strings = { "qsim", "dsim" })
    void spontaneousDailyRecoveryHasATariffAndSettlesActualEnergy(String mobsim) {
        var scenario = TestScenarioBuilder.forParameterizedTest(utils).enableStrategicCharging(1)
                .setMobsim(mobsim).setNumberOfThreads(2)
                .addPublicCharger("recovery", 6, 6, 1, 1, "default")
                .setElectricVehicleRange(10000)
                .addPerson("daily", 0.5)
                .addActivity("home", 0, 0, 10 * 3600)
                .addActivity("work", 8, 8, 18 * 3600)
                .addActivity("home", 0, 0).build();
        var config = StrategicChargingConfigGroup.get(scenario.config());
        var innovation = (RandomChargingPlanInnovator.Parameters) config.getInnovationParameters();
        innovation.setActivityInclusionProbability(0);
        innovation.setLegInclusionProbability(0);
        config.setMinimumEnrouteChargingDuration(1800);
        config.getScoringParameters().setCost(-2);
        var tariff = new UniformChargingTariffParameters();
        tariff.setChargingPrice_kWh(0.5);
        config.addParameterSet(tariff);
        ConfigUtils.addOrGetModule(scenario.config(), WithinDayEvConfigGroup.class).setAllowSpoantaneousCharging(true);
        EvConfigGroup.get(scenario.config()).setChargeTimeStep(60);
        var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("daily"));
        CriticalAlternativeProvider.setCriticalSoC(person, 0.6);
        StrategicChargingUtils.setPowerStrategy(person, DailySmartPowerStrategy.NAME);
        var collected = collect(scenario);

        scenario.controller().run();

        assertTrue(scenario.tracker().personStuckEvents.isEmpty());
        assertTrue(scenario.tracker().abortCharingProcessEvents.isEmpty());
        assertFalse(collected.energy.isEmpty());
        assertFalse(collected.tariffs.isEmpty());
        assertTrue(collected.tariffs.stream().allMatch(e -> e.getTariffId().equals(UniformChargingTariff.ID)));
        var chargingPlan = ChargingPlans.getSelected(person);
        assertTrue(chargingPlan.getChargingActivities().isEmpty(), "All sessions are unplanned recovery charging");
        double energy = collected.energy.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum();
        assertEquals(-2 * EvUnits.J_to_kWh(energy) * 0.5, chargingPlan.getScore(), 1e-10);
    }

    @ParameterizedTest
    @ValueSource(strings = { "qsim", "dsim" })
    void queuedMyopicSessionSwitchesTariffWithoutChangingItsPlannedTariff(String mobsim) throws Exception {
        var scenario = TestScenarioBuilder.forParameterizedTest(utils).enableStrategicCharging(1)
                .setMobsim(mobsim).setNumberOfThreads(2)
                .addWorkCharger(8, 8, 1, 1, "default")
                .addPublicCharger("alternative", 8, 8, 1, 1, "default")
                .setElectricVehicleRange(10000)
                .addPerson("blocker", 0.9)
                .addActivity("home", 0, 0, 9 * 3600)
                .addActivity("work", 8, 8, 18 * 3600)
                .addActivity("home", 0, 0)
                .addPerson("switch", 0.5)
                .addActivity("home", 0, 0, 10 * 3600)
                .addActivity("work", 8, 8, 18 * 3600)
                .addActivity("home", 0, 0).build();
        var config = StrategicChargingConfigGroup.get(scenario.config());
        config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);
        ((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters()).setActivityInclusionProbability(1);
        config.getScoringParameters().setCost(-2);
        config.getScoringParameters().setFailedChargingAttempt(0);
        var parameters = new UniformChargingTariffParameters();
        parameters.setChargingPrice_kWh(0.8);
        config.addParameterSet(parameters);
        EvConfigGroup.get(scenario.config()).setChargeTimeStep(60);
        var infrastructure = (ChargingInfrastructureSpecification) scenario.scenario().getScenarioElement("infrastructure");
        var alternativeId = Id.create("charger:publicalternative", Charger.class);
        var tariff = new AttributeBasedChargingTariff.TariffData();
        tariff.chargingPrice_kWh = TimeSequence.of(0.2);
        AttributeBasedChargingTariff.setTariff(infrastructure.getChargerSpecifications().get(alternativeId), tariff);
        var work = infrastructure.getChargerSpecifications().get(Id.create("charger:facility:8:8::9:8", Charger.class));
        var plannedTariff = new UniformChargingTariff(parameters);
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                bind(ChargerSelector.Factory.class).toInstance((person, plan, random, helper) -> new ChargerSelector() {
                    @Override
                    public ChargerWithTariff select(ActivityBasedCandidate slot, List<ChargerSpecification> chargers) {
                        return chargers.contains(work) ? new ChargerWithTariff(work, plannedTariff) : null;
                    }

                    @Override
                    public ChargerWithTariff select(LegBasedCandidate slot, double duration, List<ChargerSpecification> chargers) {
                        return null;
                    }
                });
            }
        });
        var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("switch"));
        StrategicChargingUtils.setPowerStrategy(person, MyopicSmartPowerStrategy.NAME);
        var collected = collect(scenario);

        scenario.controller().run();

        assertTrue(scenario.tracker().personStuckEvents.isEmpty());
        assertTrue(scenario.tracker().abortCharingProcessEvents.isEmpty());
        assertFalse(scenario.tracker().queuedAtChargerEvents.isEmpty());
        var transfers = collected.energy.stream().filter(e -> e.getVehicleId().equals(Id.createVehicleId("switch"))).toList();
        assertFalse(transfers.isEmpty());
        assertTrue(transfers.stream().allMatch(e -> e.getChargerId().equals(alternativeId)));
        var tariffEvents = collected.tariffs.stream().filter(e -> e.getPersonId().equals(person.getId())).toList();
        assertEquals(1, tariffEvents.size());
        assertEquals(AttributeBasedChargingTariff.ID, tariffEvents.getFirst().getTariffId());
        var chargingPlan = ChargingPlans.getSelected(person);
        assertEquals(UniformChargingTariff.ID, chargingPlan.getChargingActivities().getFirst().getTariffId());
        double energy = transfers.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum();
        assertEquals(-2 * EvUnits.J_to_kWh(energy) * 0.2, chargingPlan.getScore(), 1e-10);
        // The analysis must report the executed alternative, not the tariff retained in the plan.
        String path = utils.getOutputDirectory() + "ITERS/it.1/1." + ChargingTariffAnalysisListener.DETAILS_FILE;
        try (var parser = CSVFormat.DEFAULT.withDelimiter(';').withFirstRecordAsHeader().parse(IOUtils.getBufferedReader(path))) {
            var actual = parser.getRecords().stream().filter(r -> r.get("person_id").equals("switch")
                    && !r.get("tariff_id").isEmpty()).toList();
            assertEquals(1, actual.size());
            assertEquals(AttributeBasedChargingTariff.ID.toString(), actual.getFirst().get("tariff_id"));
            assertEquals(alternativeId.toString(), actual.getFirst().get("charger_id"));
            assertEquals(EvUnits.J_to_kWh(energy) * 0.2, Double.parseDouble(actual.getFirst().get("expenditure_EUR")), 1e-10);
        }
    }

    @org.matsim.api.core.v01.events.handler.DistributedEventHandler(
            processing = org.matsim.api.core.v01.events.handler.ProcessingMode.DIRECT)
    public static class Collected implements EnergyChargedEventHandler, ChargingTariffEventListener {
        final List<EnergyChargedEvent> energy = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<ChargingTariffEvent> tariffs = java.util.Collections.synchronizedList(new ArrayList<>());
        @Override public void handleEvent(EnergyChargedEvent event) { energy.add(event); }
        @Override public void handleEvent(ChargingTariffEvent event) { tariffs.add(event); }
    }

    private Collected collect(TestScenario scenario) {
        var result = new Collected();
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                addEventHandlerBinding().toInstance(result);
                addControllerListenerBinding().toInstance((IterationStartsListener) event -> {
                    result.energy.clear();
                    result.tariffs.clear();
                });
            }
        });
        return result;
    }
}
