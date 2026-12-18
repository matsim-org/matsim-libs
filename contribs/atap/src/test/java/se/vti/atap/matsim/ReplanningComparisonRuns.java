package se.vti.atap.matsim;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.config.groups.ReplanningConfigGroup.StrategySettings;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.charts.XYLineChart;

import se.vti.atap.matsim.EmulationGapListener.ReplanningSettings;
import se.vti.emulation.EmulationConfigGroup;
import se.vti.emulation.EmulationModule;
import se.vti.emulation.EmulationParameters;

/**
 * Long-running, on-demand comparison of two replanning logics on the same
 * scenario:
 * <ul>
 * <li><b>matsim</b>: standard MATSim replanning (innovation rate
 * {@code 1 / (1 + iteration)}, see
 * {@link EmulationGapRuns.InnovationRateSchedule}),</li>
 * <li><b>atap</b>: the ATAP replanning ({@link ATAP}, default
 * {@link ATAPConfigGroup}).</li>
 * </ul>
 * Both runs are measured identically by {@link EmulationGapListener}: the gap
 * is computed with the same, run-independent replanning (the scenario's
 * innovative strategies, {@link #GAP_ITERATIONS_PER_CYCLE} cycles), and the
 * quality of the emulation (car trip travel times, scores) is evaluated against
 * the mobsim.
 * <p>
 * Not named {@code *Test}; run one scenario explicitly, e.g.
 *
 * <pre>
 * mvn -o -pl contribs/atap -am test -Dtest='ReplanningComparisonRuns#equil' -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * Output goes to {@code target/emulation-gap-runs/comparison/<scenario>/}:
 * the two run directories {@code matsim/} and {@code atap/} (each with
 * {@code emulationGap.csv/png} and {@code emulationQuality.csv/png}) and the
 * comparison {@code comparison_gap.png}, {@code comparison_quality.png} and
 * {@code comparison_summary.txt}.
 */
@Disabled // long running tests without automatic assertions
class ReplanningComparisonRuns {

	/** Number of replanning cycles per iteration in the gap measurement. */
	static final int GAP_ITERATIONS_PER_CYCLE = 2;

	/** Plans per agent kept during the gap measurement. */
	static final int GAP_MAX_PLANS_PER_AGENT = 5;

	/** Number of final iterations over which the summary averages. */
	private static final int SUMMARY_WINDOW = 10;

	@Test
	void equil() throws IOException {
		this.compare("equil", 0.1);
	}

	@Test
	void berlin() throws IOException {
		this.compare("berlin", 1.0);
	}

	private void compare(String scenarioName, double scaleCapacities) throws IOException {
		final Path root = EmulationGapRuns.OUTPUT_ROOT.resolve("comparison").resolve(scenarioName);

		// The measurement replanning is fixed by the scenario's original config, before
		// ATAP rewrites the strategy weights.
		final ReplanningSettings gapReplanning = newGapReplanning(EmulationGapRuns.newConfig(scenarioName,
				"config.xml", scaleCapacities, root.resolve("matsim"), new EmulationConfigGroup()));

		this.runMatsim(scenarioName, scaleCapacities, root.resolve("matsim"), gapReplanning);
		this.runAtap(scenarioName, scaleCapacities, root.resolve("atap"), gapReplanning);

		writeComparison(root);
	}

	/** All innovative strategies of the config, relatively weighted as configured. */
	static ReplanningSettings newGapReplanning(Config config) {
		final Map<String, Double> name2weight = new LinkedHashMap<>();
		for (StrategySettings s : config.replanning().getStrategySettings()) {
			if (s.getSubpopulation() == null && s.getWeight() > 0.0
					&& EmulationGapRuns.InnovationRateSchedule.isInnovation(s.getStrategyName())) {
				name2weight.merge(s.getStrategyName(), s.getWeight(), Double::sum);
			}
		}
		return new ReplanningSettings(name2weight, GAP_ITERATIONS_PER_CYCLE, GAP_MAX_PLANS_PER_AGENT);
	}

	private void runMatsim(String scenarioName, double scaleCapacities, Path outputDir,
			ReplanningSettings gapReplanning) {
		final Config config = EmulationGapRuns.newConfig(scenarioName, "config.xml", scaleCapacities, outputDir,
				new EmulationConfigGroup());
		final Scenario scenario = ScenarioUtils.loadScenario(config);
		final Controler controler = new Controler(scenario);
		controler.addOverridingModule(new EmulationModule(new EmulationParameters()));
		controler.addOverridingModule(new EmulationGapModule(gapReplanning));
		controler.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				this.addControlerListenerBinding().to(EmulationGapRuns.InnovationRateSchedule.class);
			}
		});
		controler.run();
	}

	private void runAtap(String scenarioName, double scaleCapacities, Path outputDir,
			ReplanningSettings gapReplanning) {
		final Config config = EmulationGapRuns.newConfig(scenarioName, "config.xml", scaleCapacities, outputDir,
				new ATAPConfigGroup(), new EmulationConfigGroup());
		final ATAP atap = new ATAP();
		atap.configure(config); // reweights strategies, sets plan memory, ...
		final Scenario scenario = ScenarioUtils.loadScenario(config);
		final Controler controler = new Controler(scenario);
		atap.configure(controler); // installs ATAP replanning and the emulation module
		controler.addOverridingModule(new EmulationGapModule(gapReplanning));
		controler.run();
	}

	// -------------------- COMPARISON --------------------

	private static Map<String, double[]> readCsv(Path file) throws IOException {
		final List<String> lines = Files.readAllLines(file);
		final String[] header = lines.get(0).split(",");
		final Map<String, double[]> result = new LinkedHashMap<>();
		for (int c = 0; c < header.length; c++) {
			final double[] column = new double[lines.size() - 1];
			for (int r = 1; r < lines.size(); r++) {
				column[r - 1] = Double.parseDouble(lines.get(r).split(",")[c]);
			}
			result.put(header[c], column);
		}
		return result;
	}

	private static double mean(double[] v, int from, int to) {
		double sum = 0.0;
		for (int i = from; i < to; i++) {
			sum += v[i];
		}
		return sum / (to - from);
	}

	private static void writeComparison(Path root) throws IOException {
		final Map<String, Map<String, double[]>> gaps = new LinkedHashMap<>();
		final Map<String, Map<String, double[]>> qualities = new LinkedHashMap<>();
		for (String run : List.of("matsim", "atap")) {
			gaps.put(run, readCsv(root.resolve(run).resolve("emulationGap.csv")));
			qualities.put(run, readCsv(root.resolve(run).resolve("emulationQuality.csv")));
		}

		final XYLineChart gapChart = new XYLineChart("Gap: MATSim vs. ATAP replanning", "iteration",
				"emulation gap (sum over agents)");
		final XYLineChart qualityChart = new XYLineChart("Emulation vs. mobsim", "iteration",
				"mean |relative car trip travel time difference|");
		for (String run : gaps.keySet()) {
			gapChart.addSeries(run, gaps.get(run).get("iteration"), gaps.get(run).get("gap"));
			qualityChart.addSeries(run, qualities.get(run).get("iteration"),
					qualities.get(run).get("tripTtRelDiffMeanAbs"));
		}
		gapChart.saveAsPng(root.resolve("comparison_gap.png").toString(), 900, 600);
		qualityChart.saveAsPng(root.resolve("comparison_quality.png").toString(), 900, 600);

		final List<String> lines = new ArrayList<>();
		lines.add(String.format(Locale.ROOT,
				"Averages over all iterations and over the last %d iterations (gap and executed score are sums over agents).",
				SUMMARY_WINDOW));
		lines.add(String.format(Locale.ROOT, "%-28s %14s %14s", "", "matsim", "atap"));
		final String[][] rows = { { "gap", "gap" }, { "executedScoreSum", "executedScoreSum" } };
		for (String[] row : rows) {
			lines.add(summaryLine("mean " + row[0] + " (all)", gaps, row[1], false));
			lines.add(summaryLine("mean " + row[0] + " (last)", gaps, row[1], true));
		}
		for (String column : List.of("tripTtRelDiffMeanAbs", "tripTtRelDiffMean", "tripTtDiffMeanAbs_s",
				"scoreDiffMeanAbs", "scoreDiffMean", "skippedPersons")) {
			lines.add(summaryLine("mean " + column + " (all)", qualities, column, false));
			lines.add(summaryLine("mean " + column + " (last)", qualities, column, true));
		}
		final String text = String.join(System.lineSeparator(), lines);
		System.out.println(text);
		try (BufferedWriter w = Files.newBufferedWriter(root.resolve("comparison_summary.txt"))) {
			w.write(text);
			w.newLine();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static String summaryLine(String label, Map<String, Map<String, double[]>> data, String column,
			boolean lastOnly) {
		final StringBuilder line = new StringBuilder(String.format("%-28s", label));
		for (String run : List.of("matsim", "atap")) {
			final double[] v = data.get(run).get(column);
			final int from = lastOnly ? Math.max(0, v.length - SUMMARY_WINDOW) : 0;
			line.append(String.format(Locale.ROOT, " %14.4f", mean(v, from, v.length)));
		}
		return line.toString();
	}
}
