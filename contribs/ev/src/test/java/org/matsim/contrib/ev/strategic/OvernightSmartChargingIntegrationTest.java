package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;

import org.apache.commons.csv.CSVFormat;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysisListener;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.power.DailySmartPowerStrategy.DailyInformation;
import org.matsim.contrib.ev.strategic.power.MyopicSmartPowerStrategy;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.utils.EnergyEventCollector;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.core.controler.AbstractModule;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.core.utils.io.IOUtils;

class OvernightSmartChargingIntegrationTest {
    @RegisterExtension public MatsimTestUtils utils = new MatsimTestUtils();

    @ParameterizedTest
    @CsvSource({ "qsim, false, myopic", "dsim, false, myopic", "qsim, false, daily", "dsim, false, daily",
            "qsim, true, daily", "dsim, true, daily" })
    void alreadyConnectedVehiclesUseTheirPolicyAndTariff(String mobsim, boolean wholeDay, String policy) throws IOException {
        var scenario = TestScenarioBuilder.forParameterizedTest(utils).enableStrategicCharging(0)
                .setMobsim(mobsim).setNumberOfThreads(2)
                // Driver starts at home; the already-connected EV starts far away.
                .addCharger("charger", 8, 8, 1, 1)
                .addPerson("driver", 0.5)
                .addActivity("home", 0, 0, 10 * 3600)
                .addActivity("work", wholeDay ? 0 : 4, wholeDay ? 0 : 4, 18 * 3600, wholeDay ? "walk" : "car")
                .addActivity("home", 0, 0, wholeDay ? "walk" : "car").build();
        EvConfigGroup.get(scenario.config()).setChargeTimeStep(60);
        var parameters = new UniformChargingTariffParameters();
        parameters.setChargingPrice_kWh(TimeSequence.builder(0.8)
                .breakpoint(3600, 0.2).breakpoint(3 * 3600, 0.8).build());
        StrategicChargingConfigGroup.get(scenario.config()).addParameterSet(parameters);
        var person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("driver"));
        var chargingPlan = new ChargingPlan();
        chargingPlan.addChargingActivity(new ChargingPlanActivity(0, wholeDay ? 2 : 0,
                Id.create("charger", Charger.class), UniformChargingTariff.ID, false));
        if (policy.equals("daily")) {
            // A persisted daily agreement, deliberately below the default full-charge target.
            var information = new DailyInformation();
            information.targetSocs.add(0.6);
            chargingPlan.setPowerInformation(information);
        } else {
            chargingPlan.setPowerInformation(new MyopicSmartPowerStrategy.Information());
        }
        ChargingPlans.get(person.getSelectedPlan()).addChargingPlan(chargingPlan);
        var collector = new EnergyEventCollector();
        scenario.controller().addOverridingModule(new AbstractModule() {
            @Override public void install() { addEventHandlerBinding().toInstance(collector); }
        });

        scenario.controller().run();

        assertTrue(scenario.tracker().personStuckEvents.isEmpty());
        assertTrue(scenario.tracker().abortCharingProcessEvents.isEmpty());
        assertEquals(1, scenario.tracker().chargingStartEvents.size());
        assertFalse(collector.charging.isEmpty());
        double expectedEnergy = policy.equals("daily") ? 1000 : 5000;
        assertEquals(expectedEnergy, collector.charging.stream().mapToDouble(EnergyChargedEvent::getEnergy).sum(), 1e-8);
        assertTrue(collector.charging.stream().allMatch(e -> e.getTime() >= 3600 && e.getTime() < 3 * 3600));
        assertEquals(wholeDay ? 0 : 1, scenario.tracker().chargingEndEvents.size());
        String path = utils.getOutputDirectory() + "ITERS/it.0/0." + ChargingTariffAnalysisListener.DETAILS_FILE;
        try (var parser = CSVFormat.DEFAULT.withDelimiter(';').withFirstRecordAsHeader().parse(IOUtils.getBufferedReader(path))) {
            var rows = parser.getRecords();
            assertEquals(1, rows.size(), "Overnight and whole-day charging are known WEVC attempts");
            var row = rows.getFirst();
            assertFalse(row.isMapped("record_type"));
            assertEquals("driver", row.get("person_id"));
            assertEquals("0", row.get("process_index"));
            assertEquals("0", row.get("attempt_index"));
            assertEquals(UniformChargingTariff.ID.toString(), row.get("tariff_id"));
            assertEquals(EvUnits.J_to_kWh(expectedEnergy), Double.parseDouble(row.get("import_energy_kWh")), 1e-10);
        }
    }
}
