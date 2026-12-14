package se.vti.atap.matsim;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ReplanningConfigGroup.StrategySettings;
import org.matsim.core.controler.MatsimServices;
import org.matsim.core.controler.events.AfterMobsimEvent;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.ShutdownEvent;
import org.matsim.core.controler.listener.AfterMobsimListener;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.ShutdownListener;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.replanning.PlanStrategy;
import org.matsim.core.replanning.ReplanningContext;
import org.matsim.core.replanning.StrategyManager;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scoring.ScoringFunctionFactory;
import org.matsim.core.utils.charts.XYLineChart;
import org.matsim.core.utils.io.IOUtils;

import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.TypeLiteral;

import se.vti.atap.matsim.CarTripCollector.TripTimes;
import se.vti.emulation.EmulationConfigGroup;
import se.vti.emulation.EmulationEngine;
import se.vti.emulation.emulators.PlanEmulator;
import se.vti.emulation.handlers.EmulationHandler;

/**
 * Logs the gap of the current plans, and how well the emulation reproduces the
 * mobsim, in every MATSim iteration, without influencing the MATSim loop.
 * <p>
 * <b>Gap.</b> Per iteration, with the most recent (realized) travel times:
 * <ol>
 * <li>Every agent's selected plan is re-emulated and scored. The sum over all
 * agents is the <em>executed score</em>.</li>
 * <li>Replanning is run on the emulated population and the best plan of every
 * agent is selected. The sum of the emulated scores of these plans over all
 * agents is the <em>optimized score</em>.</li>
 * <li>{@code gap = optimized score - executed score}.</li>
 * </ol>
 * All scores are computed from emulated events. Written to
 * {@code emulationGap.csv} and {@code emulationGap.png}.
 * <p>
 * <b>Replanning used for the gap.</b> Without {@link ReplanningSettings}, the
 * strategies of the MATSim run are used (their weights, plan memory and
 * emulation cycles then influence the gap). With {@link ReplanningSettings}, a
 * separate strategy manager is used, so that the gap is measured the same way
 * no matter how the run itself replans. This is required to compare different
 * replanning logics (e.g. standard MATSim vs. ATAP).
 * <p>
 * <b>Emulation quality.</b> The re-emulation of the executed plans is also
 * compared with what the mobsim realized: per car trip, the travel time, and
 * per agent, the score. Statistics of the differences (emulation minus mobsim)
 * are written to {@code emulationQuality.csv} and the mean absolute relative
 * trip travel time difference is plotted in {@code emulationQuality.png}.
 * Persons whose number of completed car trips differs between mobsim and
 * emulation are left out and counted.
 * <p>
 * <b>Non-interference.</b> Runs after the mobsim and scoring of an iteration
 * (iteration-ends listener). Each person's plans are replaced by a copy of the
 * selected plan, emulation, scoring and replanning work on these copies, and
 * finally the original plan objects (same instances, same order, same
 * selection, untouched scores and times) are put back. MATSim's random number
 * generator is reset at the start of every iteration and before every mobsim,
 * so random numbers drawn here do not affect the regular run.
 * <p>
 * Requires {@link se.vti.emulation.EmulationModule} to be installed.
 */
public class EmulationGapListener implements AfterMobsimListener, IterationEndsListener, ShutdownListener {

	/**
	 * Replanning used to measure the gap, independent of the MATSim run's own
	 * replanning: the given strategies (by name, default subpopulation, relative
	 * weights), applied {@code iterationsPerCycle} times in a row, with at most
	 * {@code maxPlansPerAgent} plans per agent.
	 */
	public static class ReplanningSettings {
		private final Map<String, Double> strategyName2weight = new LinkedHashMap<>();
		private final int iterationsPerCycle;
		private final int maxPlansPerAgent;

		public ReplanningSettings(final Map<String, Double> strategyName2weight, final int iterationsPerCycle,
				final int maxPlansPerAgent) {
			if (strategyName2weight.isEmpty() || strategyName2weight.values().stream().anyMatch(w -> w < 0.0)
					|| strategyName2weight.values().stream().mapToDouble(w -> w).sum() <= 0.0) {
				throw new IllegalArgumentException("Need strategies with non-negative weights and a positive sum.");
			}
			this.strategyName2weight.putAll(strategyName2weight);
			this.iterationsPerCycle = iterationsPerCycle;
			this.maxPlansPerAgent = maxPlansPerAgent;
		}
	}

	private static final Logger logger = LogManager.getLogger(EmulationGapListener.class);

	private static final String GAP_FILENAME = "emulationGap.csv";
	private static final String GAP_CHART_FILENAME = "emulationGap.png";
	private static final String QUALITY_FILENAME = "emulationQuality.csv";
	private static final String QUALITY_CHART_FILENAME = "emulationQuality.png";

	private final ReplanningSettings replanningSettings;

	private final CarTripCollector mobsimTrips = new CarTripCollector();

	private EmulationEngine measurementEngine = null;

	private Map<String, TravelTime> realizedTravelTimes = null;

	private BufferedWriter gapWriter = null;
	private BufferedWriter qualityWriter = null;

	private final List<Double> iterations = new ArrayList<>();
	private final List<Double> gaps = new ArrayList<>();
	private final List<Double> meanAbsRelTripTtDiffs = new ArrayList<>();

	/** Uses the replanning of the MATSim run. */
	public EmulationGapListener() {
		this(null);
	}

	/** @param replanningSettings if not null, a separate replanning is used */
	public EmulationGapListener(final ReplanningSettings replanningSettings) {
		this.replanningSettings = replanningSettings;
	}

	/** Event handler that has to be registered for the mobsim. */
	CarTripCollector getMobsimTripCollector() {
		return this.mobsimTrips;
	}

	@Override
	public void notifyAfterMobsim(final AfterMobsimEvent event) {
		final Map<String, TravelTime> realized = event.getServices().getInjector()
				.getInstance(Key.get(new TypeLiteral<Map<String, TravelTime>>() {
				}));
		final Map<String, TravelTime> copies = new LinkedHashMap<>();
		realized.forEach((mode, tt) -> copies.put(mode, new LinkTravelTimeCopy(tt, event.getServices().getConfig(),
				event.getServices().getScenario().getNetwork())));
		this.realizedTravelTimes = copies;
	}

	@Override
	public void notifyIterationEnds(final IterationEndsEvent event) {
		final var population = event.getServices().getScenario().getPopulation();
		final EmulationEngine engine = this.getEngine(event.getServices());

		// What the mobsim realized (scores are available after the scoring step).
		final Map<Id<Person>, Double> mobsimScores = new LinkedHashMap<>();
		for (Person person : population.getPersons().values()) {
			mobsimScores.put(person.getId(), person.getSelectedPlan().getScore());
		}

		final CarTripCollector emulatedTrips = new CarTripCollector();
		final Map<Id<Person>, Double> emulatedScores = new LinkedHashMap<>();

		final Map<Person, List<Plan>> person2originalPlans = new LinkedHashMap<>();
		final Map<Person, Plan> person2originalSelectedPlan = new LinkedHashMap<>();
		double executedScore = 0.0;
		double optimizedScore = 0.0;
		try {
			// Replace plans by a copy of the selected plan.
			for (Person person : population.getPersons().values()) {
				person2originalPlans.put(person, new ArrayList<>(person.getPlans()));
				person2originalSelectedPlan.put(person, person.getSelectedPlan());
				final Plan copy = PopulationUtils.createPlan(person);
				PopulationUtils.copyFromTo(person.getSelectedPlan(), copy);
				person.getPlans().clear();
				person.setSelectedPlan(null);
				person.addPlan(copy);
				person.setSelectedPlan(copy);
			}

			final List<Map<String, ? extends TravelTime>> travelTimes = List.of(this.realizedTravelTimes);

			// Executed score: re-emulate the selected plans (also yields the emulated trips).
			engine.emulate(population.getPersons().values(), event.getIteration(), travelTimes, emulatedTrips, true);
			for (Person person : population.getPersons().values()) {
				final double score = person.getSelectedPlan().getScore();
				executedScore += score;
				emulatedScores.put(person.getId(), score);
			}

			// Optimized score: best response (re-emulates once more, deterministically).
			engine.replan(event.getIteration(), travelTimes, true);
			for (Person person : population.getPersons().values()) {
				optimizedScore += person.getSelectedPlan().getScore();
			}
		} finally {
			// Put back the original plan objects.
			for (Person person : population.getPersons().values()) {
				final List<Plan> originalPlans = person2originalPlans.get(person);
				if (originalPlans != null) {
					person.getPlans().clear();
					person.setSelectedPlan(null);
					originalPlans.forEach(person::addPlan);
					person.setSelectedPlan(person2originalSelectedPlan.get(person));
				}
			}
		}

		final double gap = optimizedScore - executedScore;
		logger.info(String.format(
				"Emulation gap in iteration %d: %.6f (optimized score sum %.6f - executed score sum %.6f)",
				event.getIteration(), gap, optimizedScore, executedScore));
		this.writeGap(event, executedScore, optimizedScore, gap, population.getPersons().size());
		this.iterations.add((double) event.getIteration());
		this.gaps.add(gap);

		this.evaluateEmulationQuality(event, emulatedTrips, mobsimScores, emulatedScores);
		this.writeCharts(event);
	}

	// -------------------- ENGINE --------------------

	private EmulationEngine getEngine(final MatsimServices services) {
		final Injector injector = services.getInjector();
		if (this.replanningSettings == null) {
			return injector.getInstance(EmulationEngine.class);
		}
		if (this.measurementEngine == null) {
			final Map<StrategySettings, PlanStrategy> settings2strategy = injector
					.getInstance(Key.get(new TypeLiteral<Map<StrategySettings, PlanStrategy>>() {
					}));
			final double weightSum = this.replanningSettings.strategyName2weight.values().stream()
					.mapToDouble(w -> w).sum();
			final StrategyManager manager = new StrategyManager();
			manager.setMaxPlansPerAgent(this.replanningSettings.maxPlansPerAgent);
			for (var entry : this.replanningSettings.strategyName2weight.entrySet()) {
				final PlanStrategy strategy = settings2strategy.entrySet().stream()
						.filter(e -> e.getKey().getSubpopulation() == null
								&& entry.getKey().equals(e.getKey().getStrategyName()))
						.map(Map.Entry::getValue).findFirst().orElseThrow(() -> new IllegalStateException(
								"Strategy " + entry.getKey() + " is not configured in the MATSim run."));
				manager.addStrategy(strategy, null, entry.getValue() / weightSum);
			}

			// The engine reads its cycle count and batch size from its own config.
			final EmulationConfigGroup runConfig = ConfigUtils.addOrGetModule(services.getConfig(),
					EmulationConfigGroup.class);
			final EmulationConfigGroup ownConfig = new EmulationConfigGroup();
			ownConfig.setIterationsPerCycle(this.replanningSettings.iterationsPerCycle);
			ownConfig.setBatchSize(runConfig.getBatchSize());
			final Config config = ConfigUtils.createConfig();
			config.addModule(ownConfig);

			this.measurementEngine = new EmulationEngine(manager, services.getScenario(),
					injector.getProvider(ReplanningContext.class), injector.getProvider(PlanEmulator.class), config,
					injector.getProvider(Key.get(new TypeLiteral<Set<EmulationHandler>>() {
					})), injector.getProvider(ScoringFunctionFactory.class));
		}
		return this.measurementEngine;
	}

	// -------------------- EMULATION QUALITY --------------------

	private void evaluateEmulationQuality(final IterationEndsEvent event, final CarTripCollector emulatedTrips,
			final Map<Id<Person>, Double> mobsimScores, final Map<Id<Person>, Double> emulatedScores) {

		final Map<Id<Person>, List<TripTimes>> mobsim = this.mobsimTrips.getPersonId2trips();
		final Map<Id<Person>, List<TripTimes>> emulated = emulatedTrips.getPersonId2trips();

		final List<Double> ttDiffs = new ArrayList<>();
		final List<Double> ttRelDiffs = new ArrayList<>();
		int skippedPersons = 0;
		final Set<Id<Person>> personIds = new java.util.LinkedHashSet<>(mobsim.keySet());
		personIds.addAll(emulated.keySet());
		for (Id<Person> personId : personIds) {
			final List<TripTimes> m = mobsim.getOrDefault(personId, List.of());
			final List<TripTimes> e = emulated.getOrDefault(personId, List.of());
			if (m.size() != e.size()) {
				skippedPersons++;
				continue;
			}
			for (int i = 0; i < m.size(); i++) {
				final double diff = e.get(i).travelTime_s() - m.get(i).travelTime_s();
				ttDiffs.add(diff);
				ttRelDiffs.add(m.get(i).travelTime_s() > 0.0 ? diff / m.get(i).travelTime_s() : 0.0);
			}
		}

		final List<Double> scoreDiffs = new ArrayList<>();
		for (var entry : mobsimScores.entrySet()) {
			final Double emulatedScore = emulatedScores.get(entry.getKey());
			if (entry.getValue() != null && emulatedScore != null) {
				scoreDiffs.add(emulatedScore - entry.getValue());
			}
		}

		final double[] tt = toArray(ttDiffs);
		final double[] rel = toArray(ttRelDiffs);
		final double[] sc = toArray(scoreDiffs);
		final double relMeanAbs = meanAbs(rel);
		this.meanAbsRelTripTtDiffs.add(relMeanAbs);

		try {
			if (this.qualityWriter == null) {
				this.qualityWriter = IOUtils
						.getBufferedWriter(event.getServices().getControlerIO().getOutputFilename(QUALITY_FILENAME));
				this.qualityWriter.write("iteration,comparedCarTrips,skippedPersons,mobsimStuck,emulationStuck,"
						+ "tripTtDiffMean_s,tripTtDiffMeanAbs_s,tripTtDiffRms_s,tripTtDiffP95Abs_s,"
						+ "tripTtRelDiffMean,tripTtRelDiffMeanAbs,tripTtRelDiffP95Abs,"
						+ "scoreDiffMean,scoreDiffMeanAbs,scoreDiffRms,scoreDiffP95Abs\n");
			}
			this.qualityWriter.write(String.format(Locale.ROOT,
					"%d,%d,%d,%d,%d,%f,%f,%f,%f,%f,%f,%f,%f,%f,%f,%f%n", event.getIteration(), tt.length,
					skippedPersons, this.mobsimTrips.getStuckCnt(), emulatedTrips.getStuckCnt(), mean(tt),
					meanAbs(tt), rms(tt), p95Abs(tt), mean(rel), relMeanAbs, p95Abs(rel), mean(sc), meanAbs(sc),
					rms(sc), p95Abs(sc)));
			this.qualityWriter.flush();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		logger.info(String.format(Locale.ROOT,
				"Emulation vs. mobsim in iteration %d: %d car trips, mean |rel. travel time diff| %.4f, mean |score diff| %.4f",
				event.getIteration(), tt.length, relMeanAbs, meanAbs(sc)));
	}

	private static double[] toArray(final List<Double> list) {
		return list.stream().mapToDouble(d -> d).toArray();
	}

	private static double mean(final double[] v) {
		return Arrays.stream(v).average().orElse(Double.NaN);
	}

	private static double meanAbs(final double[] v) {
		return Arrays.stream(v).map(Math::abs).average().orElse(Double.NaN);
	}

	private static double rms(final double[] v) {
		return Math.sqrt(Arrays.stream(v).map(x -> x * x).average().orElse(Double.NaN));
	}

	private static double p95Abs(final double[] v) {
		final double[] abs = Arrays.stream(v).map(Math::abs).sorted().toArray();
		return abs.length == 0 ? Double.NaN : abs[(int) Math.min(abs.length - 1, Math.ceil(0.95 * abs.length) - 1)];
	}

	// -------------------- OUTPUT --------------------

	private void writeGap(final IterationEndsEvent event, final double executedScore, final double optimizedScore,
			final double gap, final int personCnt) {
		try {
			if (this.gapWriter == null) {
				this.gapWriter = IOUtils
						.getBufferedWriter(event.getServices().getControlerIO().getOutputFilename(GAP_FILENAME));
				this.gapWriter.write("iteration,persons,executedScoreSum,optimizedScoreSum,gap\n");
			}
			this.gapWriter.write(String.format(Locale.ROOT, "%d,%d,%f,%f,%f%n", event.getIteration(), personCnt,
					executedScore, optimizedScore, gap));
			this.gapWriter.flush();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** Rewrites the charts over the iterations so far. */
	private void writeCharts(final IterationEndsEvent event) {
		final double[] x = toArray(this.iterations);
		final XYLineChart gapChart = new XYLineChart("Emulation gap", "iteration", "gap");
		gapChart.addSeries("gap", x, toArray(this.gaps));
		gapChart.saveAsPng(event.getServices().getControlerIO().getOutputFilename(GAP_CHART_FILENAME), 800, 600);

		final XYLineChart qualityChart = new XYLineChart("Emulation vs. mobsim", "iteration",
				"mean |relative car trip travel time difference|");
		qualityChart.addSeries("emulation - mobsim", x, toArray(this.meanAbsRelTripTtDiffs));
		qualityChart.saveAsPng(event.getServices().getControlerIO().getOutputFilename(QUALITY_CHART_FILENAME), 800,
				600);
	}

	@Override
	public void notifyShutdown(final ShutdownEvent event) {
		try {
			if (this.gapWriter != null) {
				this.gapWriter.close();
				this.gapWriter = null;
			}
			if (this.qualityWriter != null) {
				this.qualityWriter.close();
				this.qualityWriter = null;
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
