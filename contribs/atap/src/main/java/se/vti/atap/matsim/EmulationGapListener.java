package se.vti.atap.matsim;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.controler.events.AfterMobsimEvent;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.ShutdownEvent;
import org.matsim.core.controler.listener.AfterMobsimListener;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.ShutdownListener;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.charts.XYLineChart;
import org.matsim.core.utils.io.IOUtils;

import com.google.inject.Inject;
import com.google.inject.Key;
import com.google.inject.TypeLiteral;

import se.vti.emulation.EmulationEngine;

/**
 * Logs the gap of the current plans in every MATSim iteration, without
 * influencing the MATSim loop.
 * <p>
 * Per iteration, with the most recent (realized) travel times:
 * <ol>
 * <li>Every agent's selected plan is re-emulated and scored. The sum over all
 * agents is the <em>executed score</em>.</li>
 * <li>Replanning is run on the emulated population and the best plan of every
 * agent is selected. The sum of the emulated scores of these plans over all
 * agents is the <em>optimized score</em>.</li>
 * <li>{@code gap = optimized score - executed score}.</li>
 * </ol>
 * All scores are computed from emulated events.
 * <p>
 * Results are written to {@code emulationGap.csv} and plotted over the iterations in
 * {@code emulationGap.png}, both in the output directory.
 * <p>
 * Non-interference: The calculation runs after the mobsim and scoring of an
 * iteration (iteration-ends listener). It replaces each person's plans by a
 * copy of the selected plan, lets {@link EmulationEngine} do replanning and
 * scoring on these copies, and finally puts the original plan objects (same
 * instances, same order, same selection, untouched scores and times) back.
 * MATSim's random number generator is reset at the start of every iteration
 * and before every mobsim, so random numbers drawn here do not affect the
 * regular run. The replanning strategies are the ones configured for the
 * MATSim run.
 * <p>
 * Requires {@link se.vti.emulation.EmulationModule} to be installed.
 */
public class EmulationGapListener implements AfterMobsimListener, IterationEndsListener, ShutdownListener {

	private static final Logger logger = LogManager.getLogger(EmulationGapListener.class);

	private static final String FILENAME = "emulationGap.csv";

	private static final String CHART_FILENAME = "emulationGap.png";

	private final List<Double> iterations = new ArrayList<>();

	private final List<Double> gaps = new ArrayList<>();

	private Map<String, TravelTime> realizedTravelTimes = null;

	private BufferedWriter writer = null;

	@Inject
	public EmulationGapListener() {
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
		final EmulationEngine engine = event.getServices().getInjector().getInstance(EmulationEngine.class);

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

			// Executed score: re-emulate the selected plans. Replanning does this first;
			// we need the scores before it modifies the selection.
			engine.emulate(event.getIteration(), travelTimes, true);
			for (Person person : population.getPersons().values()) {
				executedScore += person.getSelectedPlan().getScore();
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
		logger.info(String.format("Emulation gap in iteration %d: %.6f (optimized score sum %.6f - executed score sum %.6f)",
				event.getIteration(), gap, optimizedScore, executedScore));
		this.write(event, executedScore, optimizedScore, gap, population.getPersons().size());
		this.iterations.add((double) event.getIteration());
		this.gaps.add(gap);
		this.writeChart(event);
	}

	private void write(final IterationEndsEvent event, final double executedScore, final double optimizedScore,
			final double gap, final int personCnt) {
		try {
			if (this.writer == null) {
				this.writer = IOUtils.getBufferedWriter(event.getServices().getControlerIO().getOutputFilename(FILENAME));
				this.writer.write("iteration,persons,executedScoreSum,optimizedScoreSum,gap\n");
			}
			this.writer.write(String.format(java.util.Locale.ROOT, "%d,%d,%f,%f,%f%n", event.getIteration(), personCnt,
					executedScore, optimizedScore, gap));
			this.writer.flush();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** Rewrites the chart of the gap over the iterations (all iterations so far). */
	private void writeChart(final IterationEndsEvent event) {
		final XYLineChart chart = new XYLineChart("Emulation gap", "iteration", "gap");
		chart.addSeries("gap", this.iterations.stream().mapToDouble(d -> d).toArray(),
				this.gaps.stream().mapToDouble(d -> d).toArray());
		chart.saveAsPng(event.getServices().getControlerIO().getOutputFilename(CHART_FILENAME), 800, 600);
	}

	@Override
	public void notifyShutdown(final ShutdownEvent event) {
		if (this.writer != null) {
			try {
				this.writer.close();
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
			this.writer = null;
		}
	}
}
