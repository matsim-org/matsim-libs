package org.matsim.contrib.ev.strategic.analysis;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysis.GridKey;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysis.Session;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysis.SessionKey;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysis.Statistics;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.v2g.V2GChargingTariff;
import org.matsim.contrib.ev.strategic.v2g.V2GOp;
import org.matsim.contrib.ev.withinday.analysis.WithinDayChargingAnalysisHandler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.IterationStartsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.utils.io.IOUtils;

import com.google.inject.Inject;

/** Writes strategic analysis without adding tariff dependencies to within-day charging. */
public final class ChargingTariffAnalysisListener implements IterationStartsListener, IterationEndsListener {
    public static final String DETAILS_FILE = "sevc_charging_tariffs.csv";
    public static final String TOTALS_FILE = "sevc_tariff_analysis.csv";
    public static final String PROFILES_FILE = "sevc_tariff_time_profiles.csv";
    public static final String V2G_FILE = "sevc_v2g_cost_time_profiles.csv";

    private static final CSVFormat FORMAT = CSVFormat.DEFAULT.withDelimiter(';');
    private final ChargingTariffAnalysis analysis;
    private final WithinDayChargingAnalysisHandler attempts;
    private final ChargingTariffRegistry registry;
    private final Map<V2GOp, V2GChargingTariff> operators;
    private final OutputDirectoryHierarchy output;

    @Inject
    public ChargingTariffAnalysisListener(ChargingTariffAnalysis analysis, WithinDayChargingAnalysisHandler attempts,
            ChargingTariffRegistry registry, Map<V2GOp, V2GChargingTariff> operators, OutputDirectoryHierarchy output) {
        this.analysis = analysis;
        this.attempts = attempts;
        this.registry = registry;
        this.operators = operators;
        this.output = output;
    }

    @Override
    public void notifyIterationStarts(IterationStartsEvent event) {
        analysis.reset();
    }

    @Override
    public void notifyIterationEnds(IterationEndsEvent event) {
        try {
            writeDetails(event.getIteration());
            writeTariffs(event.getIteration());
            writeGrid(event.getIteration());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private CSVPrinter iterationWriter(int iteration, String file, String... header) throws IOException {
        return new CSVPrinter(IOUtils.getBufferedWriter(output.getIterationFilename(iteration, file)),
                FORMAT.withHeader(header));
    }

    private void writeDetails(int iteration) throws IOException {
        Map<SessionKey, Session> sessions = analysis.getSessions();
        try (var writer = iterationWriter(iteration, DETAILS_FILE, "person_id", "vehicle_id",
                "process_index", "attempt_index", "charger_id", "tariff_id", "start_time", "end_time",
                "import_energy_kWh", "export_energy_kWh", "expenditure_EUR")) {
            var items = new ArrayList<>(attempts.getChargingAttemptItems());
            items.sort(Comparator.comparing((WithinDayChargingAnalysisHandler.ChargingAttemptItem a) -> a.personId().toString())
                    .thenComparingInt(a -> a.processIndex()).thenComparingInt(a -> a.attemptIndex()));
            for (var attempt : items) {
                Session session = sessions.get(new SessionKey(attempt.vehicleId(), attempt.chargerId(),
                        attempt.chargingStartTime()));
                writer.printRecord(attempt.personId(), attempt.vehicleId(), attempt.processIndex(),
                        attempt.attemptIndex(), attempt.chargerId(), session == null ? "" : session.tariffId(),
                        attempt.startTime(), attempt.endTime(), session == null ? 0.0 : session.importEnergy_kWh(),
                        session == null ? 0.0 : session.exportEnergy_kWh(), session == null ? 0.0 : session.expenditure());
            }
        }
    }

    private void writeTariffs(int iteration) throws IOException {
        Set<Id<ChargingTariff>> tariffIds = new HashSet<>(analysis.getTariffs().keySet());
        registry.getTariffs().forEach(t -> tariffIds.add(t.getId()));
        File totals = new File(output.getOutputFilename(TOTALS_FILE));
        boolean header = !totals.exists();
        try (var summary = new CSVPrinter(IOUtils.getAppendingBufferedWriter(totals.toString()), FORMAT);
                var profile = iterationWriter(iteration, PROFILES_FILE, "tariff_id", "interval_start_time",
                        "interval_end_time", "import_energy_kWh", "export_energy_kWh", "expenditure_EUR")) {
            if (header) {
                summary.printRecord("iteration", "tariff_id", "import_energy_kWh", "export_energy_kWh", "expenditure_EUR");
            }
            for (var tariffId : tariffIds.stream().sorted(Comparator.comparing(Id::toString)).toList()) {
                Map<Long, Statistics> bins = analysis.getTariffs().getOrDefault(tariffId, Map.of());
                Statistics total = new Statistics();
                for (long bin = 0; bin < analysis.getBinCount(); bin++) {
                    Statistics item = bins.getOrDefault(bin, new Statistics());
                    total.add(item);
                    profile.printRecord(tariffId, bin * analysis.getInterval(), (bin + 1) * analysis.getInterval(),
                            item.importEnergy_kWh(), item.exportEnergy_kWh(), item.expenditure());
                }
                summary.printRecord(iteration, tariffId, total.importEnergy_kWh(), total.exportEnergy_kWh(), total.expenditure());
            }
        }
    }

    private void writeGrid(int iteration) throws IOException {
        Set<GridKey> keys = new HashSet<>(analysis.getGrid().keySet());
        operators.forEach((op, tariff) -> keys.add(new GridKey(op.value(), tariff.getId())));
        try (var writer = iterationWriter(iteration, V2G_FILE, "operator_id", "tariff_id", "interval_start_time",
                "interval_end_time", "import_energy_kWh", "export_energy_kWh", "purchasing_cost", "feeding_revenue")) {
            for (var key : keys.stream().sorted(Comparator.comparing(GridKey::operatorId)
                    .thenComparing(k -> k.tariffId().toString())).toList()) {
                Map<Long, Statistics> bins = analysis.getGrid().getOrDefault(key, Map.of());
                for (long bin = 0; bin < analysis.getBinCount(); bin++) {
                    Statistics item = bins.getOrDefault(bin, new Statistics());
                    writer.printRecord(key.operatorId(), key.tariffId(), bin * analysis.getInterval(),
                            (bin + 1) * analysis.getInterval(), item.importEnergy_kWh(), item.exportEnergy_kWh(),
                            item.purchasingCost(), item.feedingRevenue());
                }
            }
        }
    }
}
