package org.matsim.contrib.ev.strategic.analysis;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.reservation.AdvanceReservationEvent;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.withinday.analysis.WithinDayChargingAnalysisHandler;
import org.matsim.contrib.ev.withinday.analysis.WithinDayChargingAnalysisHandler.ChargingAttemptItem;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.config.groups.ControllerConfigGroup.CompressionType;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.utils.io.IOUtils;

class ChargingTariffAnalysisListenerTest {
    @TempDir Path directory;

    @Test
    void exportsOnlyKnownAttemptsAndRetainsAllBillsInAggregates() throws IOException {
        var config = new StrategicChargingConfigGroup();
        config.setAnalysisInterval(60);
        var analysis = new ChargingTariffAnalysis(config, 30);
        var output = new OutputDirectoryHierarchy(directory.toString(), OverwriteFileSetting.overwriteExistingFiles,
                CompressionType.none);
        output.createIterationDirectory(0);
        output.createIterationDirectory(1);
        var person = Id.createPersonId("person");
        var vehicle = Id.createVehicleId("vehicle");
        var charger = Id.create("charger;quoted", Charger.class);
        var parameters = new UniformChargingTariffParameters();
        parameters.setCostPerUse(2);
        parameters.setChargingPrice_kWh(0.2);
        var tariff = new UniformChargingTariff(parameters);
        var unused = new UniformChargingTariff(parameters) {
            @Override public Id<ChargingTariff> getId() { return Id.create("unused", ChargingTariff.class); }
        };
        var registry = ChargingTariffRegistry.build(List.of(() -> List.of(tariff, unused)));
        var attempts = mock(WithinDayChargingAnalysisHandler.class);
        when(attempts.getChargingAttemptItems()).thenReturn(List.of(
                new ChargingAttemptItem(person, vehicle, 0, 0, true, 10, Double.NaN, 90,
                        Double.NaN, Double.NaN, false, 30, 60, true, charger, charger, false, false, 1),
                new ChargingAttemptItem(person, vehicle, 1, 0, false, 100, Double.NaN, 110,
                        Double.NaN, Double.NaN, false, Double.NaN, Double.NaN, false, charger, charger, false, false, 0)));
        var listener = new ChargingTariffAnalysisListener(analysis, attempts, registry, Map.of(), output);
        listener.notifyIterationStarts(null);
        var power = TimeSequence.builder(0.0).breakpoint(30, 60000.0).breakpoint(90, 0.0).build();
        analysis.recordChargingCost(person, vehicle, charger, tariff, 30, 90, power, 2.2);
        var overnight = TimeSequence.builder(0.0).breakpoint(120, 60000.0).breakpoint(180, 0.0).build();
        analysis.recordChargingCost(person, Id.createVehicleId("overnight"), charger, tariff, 120, 180, overnight, 2.2);
        analysis.recordReservationCost(new AdvanceReservationEvent(60, person, vehicle, charger, tariff.getId(), 300, 600, true), 4);
        analysis.finishCosts(180);
        listener.notifyIterationEnds(new IterationEndsEvent(null, 0, false));

        var details = read(output.getIterationFilename(0, ChargingTariffAnalysisListener.DETAILS_FILE));
        assertEquals(2, details.size());
        assertFalse(details.getFirst().isMapped("record_type"));
        assertEquals("uniform", details.get(0).get("tariff_id"));
        assertEquals("0", details.get(0).get("process_index"));
        assertEquals("0", details.get(0).get("attempt_index"));
        assertEquals("charger;quoted", details.get(0).get("charger_id"));
        assertEquals("", details.get(1).get("tariff_id"));
        assertEquals(2.2, details.stream().mapToDouble(r -> number(r, "expenditure_EUR")).sum(), 1e-10);
        var profiles = read(output.getIterationFilename(0, ChargingTariffAnalysisListener.PROFILES_FILE));
        assertEquals(6, profiles.size());
        assertEquals(8.4, profiles.stream().mapToDouble(r -> number(r, "expenditure_EUR")).sum(), 1e-10);
        assertTrue(profiles.stream().filter(r -> r.get("tariff_id").equals("unused"))
                .allMatch(r -> number(r, "expenditure_EUR") == 0 && number(r, "import_energy_kWh") == 0));
        assertTrue(read(output.getIterationFilename(0, ChargingTariffAnalysisListener.V2G_FILE)).isEmpty());

        listener.notifyIterationStarts(null);
        when(attempts.getChargingAttemptItems()).thenReturn(List.of());
        analysis.finishCosts(60);
        listener.notifyIterationEnds(new IterationEndsEvent(null, 1, true));
        var totals = read(output.getOutputFilename(ChargingTariffAnalysisListener.TOTALS_FILE));
        assertEquals(4, totals.size());
        assertEquals(8.4, totals.stream().mapToDouble(r -> number(r, "expenditure_EUR")).sum(), 1e-10);
        assertTrue(totals.stream().filter(r -> r.get("iteration").equals("1"))
                .allMatch(r -> number(r, "expenditure_EUR") == 0 && number(r, "import_energy_kWh") == 0));
    }

    private static List<CSVRecord> read(String path) throws IOException {
        try (var parser = CSVFormat.DEFAULT.withDelimiter(';').withFirstRecordAsHeader().parse(IOUtils.getBufferedReader(path))) {
            return parser.getRecords();
        }
    }

    private static double number(CSVRecord record, String column) {
        return Double.parseDouble(record.get(column));
    }
}
