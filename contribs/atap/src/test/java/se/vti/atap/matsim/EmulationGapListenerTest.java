package se.vti.atap.matsim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;

import se.vti.emulation.EmulationConfigGroup;
import se.vti.emulation.EmulationModule;
import se.vti.emulation.EmulationParameters;

/**
 * The gap listener must log a gap in every iteration and must not change the
 * MATSim run in any way.
 */
class EmulationGapListenerTest {

	private static final int LAST_ITERATION = 3;

	@TempDir
	Path tempDir;

	private static class EventHasher implements BasicEventHandler {
		long hash = 17;
		long count = 0;

		@Override
		public void handleEvent(Event event) {
			this.hash = 31 * this.hash + (event.getTime() + event.getEventType() + event.getAttributes()).hashCode();
			this.count++;
		}
	}

	private record Result(Scenario scenario, EventHasher events, Path outputDir) {
	}

	private Result run(String name, boolean withGapListener) {
		return this.run(name, withGapListener, null);
	}

	private Result run(String name, boolean withGapListener, EmulationGapListener.ReplanningSettings settings) {
		final Path outputDir = this.tempDir.resolve(name);
		final URL equil = ExamplesUtils.getTestScenarioURL("equil");
		final Config config = ConfigUtils.loadConfig(IOUtils.extendUrl(equil, "config.xml"),
				new EmulationConfigGroup());
		config.plans().setInputFile("plans100.xml");
		config.controller().setOutputDirectory(outputDir.toString());
		config.controller().setOverwriteFileSetting(OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setFirstIteration(0);
		config.controller().setLastIteration(LAST_ITERATION);
		config.controller().setCompressionType(ControllerConfigGroup.CompressionType.none);
		config.controller().setCreateGraphsInterval(0);
		config.controller().setWritePlansInterval(0);
		config.controller().setWriteEventsInterval(0);
		config.global().setNumberOfThreads(1);
		// As in ATAP: innovation must never be switched off, otherwise the gap vanishes.
		config.replanning().setFractionOfIterationsToDisableInnovation(Double.POSITIVE_INFINITY);
		config.routing().setNetworkRouteConsistencyCheck(RoutingConfigGroup.NetworkRouteConsistencyCheck.disable);
		config.routing()
				.setAccessEgressConsistencyCheck(RoutingConfigGroup.AccessEgressConsistencyCheck.disable);

		final Scenario scenario = ScenarioUtils.loadScenario(config);
		final EventHasher hasher = new EventHasher();
		final Controler controler = new Controler(scenario);
		if (withGapListener) {
			controler.addOverridingModule(new EmulationModule(new EmulationParameters()));
			controler.addOverridingModule(new EmulationGapModule(settings));
		}
		controler.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				this.addEventHandlerBinding().toInstance(hasher);
			}
		});
		controler.run();
		return new Result(scenario, hasher, outputDir);
	}

	@Test
	void logsGapInEveryIteration() throws IOException {
		final Result result = this.run("withGap", true);
		final List<String> lines = Files.readAllLines(result.outputDir().resolve("emulationGap.csv"));
		assertEquals("iteration,persons,executedScoreSum,optimizedScoreSum,gap", lines.get(0));
		assertEquals(LAST_ITERATION + 2, lines.size(), "header + one row per iteration");
		for (int it = 0; it <= LAST_ITERATION; it++) {
			final String[] f = lines.get(it + 1).split(",");
			assertEquals(it, Integer.parseInt(f[0]));
			assertEquals(100, Integer.parseInt(f[1]));
			final double executed = Double.parseDouble(f[2]);
			final double optimized = Double.parseDouble(f[3]);
			final double gap = Double.parseDouble(f[4]);
			assertEquals(optimized - executed, gap, 1e-5);
			// the old plan is always a candidate for the best response
			assertTrue(gap >= -1e-9, "gap must not be negative: " + gap);
		}
		final Path chart = result.outputDir().resolve("emulationGap.png");
		assertTrue(Files.size(chart) > 0, "chart file is empty");
		// Replanning finds improvements in later iterations.
		assertTrue(Double.parseDouble(lines.get(LAST_ITERATION + 1).split(",")[4]) > 0.0);
	}

	@Test
	void doesNotInterfereWithMatsimRun() {
		this.assertNoInterference(null);
	}

	@Test
	void doesNotInterfereWithMatsimRunWithIndependentReplanning() {
		this.assertNoInterference(new EmulationGapListener.ReplanningSettings(Map.of("ReRoute", 1.0), 2, 5));
	}

	@Test
	void logsEmulationQuality() throws IOException {
		final Result result = this.run("withGap", true,
				new EmulationGapListener.ReplanningSettings(Map.of("ReRoute", 1.0), 2, 5));
		final List<String> lines = Files.readAllLines(result.outputDir().resolve("emulationQuality.csv"));
		assertEquals(LAST_ITERATION + 2, lines.size(), "header + one row per iteration");
		final List<String> header = List.of(lines.get(0).split(","));
		for (int it = 0; it <= LAST_ITERATION; it++) {
			final String[] f = lines.get(it + 1).split(",");
			assertEquals(it, Integer.parseInt(f[0]));
			assertTrue(Integer.parseInt(f[header.indexOf("comparedCarTrips")]) > 0);
			assertEquals(0, Integer.parseInt(f[header.indexOf("skippedPersons")]));
			// same bound as in EmulationVsQSimComparisonTest, with some slack
			assertTrue(Double.parseDouble(f[header.indexOf("tripTtRelDiffMeanAbs")]) < 0.1,
					"emulation too far from the mobsim in iteration " + it);
		}
		assertTrue(Files.size(result.outputDir().resolve("emulationQuality.png")) > 0);
	}

	private void assertNoInterference(EmulationGapListener.ReplanningSettings settings) {
		final Result plain = this.run("plain", false);
		final Result withGap = this.run("withGap", true, settings);

		assertEquals(plain.events().count, withGap.events().count, "number of events");
		assertEquals(plain.events().hash, withGap.events().hash, "event stream");
		assertTrue(PopulationUtils.comparePopulations(plain.scenario().getPopulation(),
				withGap.scenario().getPopulation()), "plans (all of them) differ");
		for (Person p : plain.scenario().getPopulation().getPersons().values()) {
			final Person q = withGap.scenario().getPopulation().getPersons().get(p.getId());
			assertEquals(p.getPlans().size(), q.getPlans().size(), "plan count of " + p.getId());
			for (int i = 0; i < p.getPlans().size(); i++) {
				final Plan a = p.getPlans().get(i);
				final Plan b = q.getPlans().get(i);
				assertEquals(a.getScore(), b.getScore(), "score of plan " + i + " of " + p.getId());
				assertEquals(p.getSelectedPlan() == a, q.getSelectedPlan() == b, "selection of " + p.getId());
			}
		}
	}
}
