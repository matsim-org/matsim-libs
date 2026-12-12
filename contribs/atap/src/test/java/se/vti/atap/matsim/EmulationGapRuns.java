package se.vti.atap.matsim;

import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.events.IterationStartsEvent;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.replanning.GenericPlanStrategy;
import org.matsim.core.replanning.StrategyManager;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule.DefaultSelector;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import java.util.ArrayList;
import java.util.List;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;

import se.vti.emulation.EmulationConfigGroup;
import se.vti.emulation.EmulationModule;
import se.vti.emulation.EmulationParameters;

/**
 * Long-running, on-demand runs of standard MATSim (100 iterations) with the
 * emulation-based gap measurement ({@link EmulationGapListener}).
 * <p>
 * Deliberately NOT named {@code *Test}, so a regular {@code mvn test} does not
 * pick them up. Run one explicitly, e.g.
 *
 * <pre>
 * mvn -o -pl contribs/atap -am test -Dtest='EmulationGapRuns#equil' -Dsurefire.failIfNoSpecifiedTests=false
 * mvn -o -pl contribs/atap -am test -Dtest='EmulationGapRuns#berlin' -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * or from the IDE. The share of innovative strategies (the innovation rate) follows
 * {@code 1 / (1 + iteration)}, see {@link InnovationRateSchedule}. Output (including {@code emulationGap.csv} and
 * {@code emulationGap.png}) goes to {@code target/emulation-gap-runs/<scenario>}
 * of the atap module.
 */
@Disabled // long running tests without automatic assertions
class EmulationGapRuns {

	static final int ITERATIONS = 100;

	static final Path OUTPUT_ROOT = Paths.get("target", "emulation-gap-runs");

	@Test
	void equil() {
		this.run("equil", "config.xml", 0.1);
	}

	@Test
	void berlin() {
		this.run("berlin", "config.xml", 1.0);
	}

	private void run(String scenarioName, String configFile, double scaleCapacities) {
		final Config config = newConfig(scenarioName, configFile, scaleCapacities,
				OUTPUT_ROOT.resolve(scenarioName), new EmulationConfigGroup());
		final Scenario scenario = ScenarioUtils.loadScenario(config);
		final Controler controler = new Controler(scenario);
		controler.addOverridingModule(new EmulationModule(new EmulationParameters()));
		controler.addOverridingModule(new EmulationGapModule());
		controler.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				this.addControlerListenerBinding().to(InnovationRateSchedule.class);
			}
		});
		controler.run();
	}

	/**
	 * Config of an example scenario with the settings shared by all runs: scaled
	 * capacities, {@link #ITERATIONS} iterations, no innovation switch-off.
	 */
	static Config newConfig(String scenarioName, String configFile, double scaleCapacities, Path outputDir,
			ConfigGroup... additionalConfigGroups) {
		final URL scenarioUrl = ExamplesUtils.getTestScenarioURL(scenarioName);
		final Config config = ConfigUtils.loadConfig(IOUtils.extendUrl(scenarioUrl, configFile),
				additionalConfigGroups);

		config.qsim().setFlowCapFactor(config.qsim().getFlowCapFactor() * scaleCapacities);
		config.qsim().setStorageCapFactor(config.qsim().getStorageCapFactor() * scaleCapacities);

		config.controller().setOutputDirectory(outputDir.toString());
		config.controller().setOverwriteFileSetting(OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setFirstIteration(0);
		config.controller().setLastIteration(ITERATIONS); // iterations 0 ... 100
		config.controller().setCompressionType(ControllerConfigGroup.CompressionType.gzip);

		// Innovation must never be switched off, otherwise the gap vanishes.
		config.replanning().setFractionOfIterationsToDisableInnovation(Double.POSITIVE_INFINITY);

		config.global().setNumberOfThreads(Runtime.getRuntime().availableProcessors());
		config.routing().setNetworkRouteConsistencyCheck(RoutingConfigGroup.NetworkRouteConsistencyCheck.disable);
		config.routing()
				.setAccessEgressConsistencyCheck(RoutingConfigGroup.AccessEgressConsistencyCheck.disable);
		return config;
	}

	/**
	 * Sets the innovation rate, i.e. the total weight of all innovative
	 * (non-selector) strategies, to {@code 1 / (1 + n)} in the n-th iteration after
	 * the first one. The selector strategies share the remaining weight
	 * {@code 1 - rate}. Relative weights within each group are kept as configured.
	 * Only the default subpopulation is handled.
	 */
	public static class InnovationRateSchedule implements IterationStartsListener {

		private final int firstIteration;
		private List<Double> initialWeights = null;

		@com.google.inject.Inject
		InnovationRateSchedule(org.matsim.core.config.Config config) {
			this.firstIteration = config.controller().getFirstIteration();
		}

		static boolean isInnovation(String strategyName) {
			final List<String> selectors = List.of(DefaultSelector.BestScore, DefaultSelector.ChangeExpBeta,
					DefaultSelector.KeepLastSelected, DefaultSelector.SelectExpBeta,
					DefaultSelector.SelectPathSizeLogit, DefaultSelector.SelectRandom, "selector", "expbeta");
			final String lower = strategyName.toLowerCase();
			return !(selectors.contains(strategyName)
					|| ((lower.contains("selector") || lower.contains("expbeta")) && !strategyName.contains("_")));
		}

		@Override
		public void notifyIterationStarts(final IterationStartsEvent event) {
			final StrategyManager manager = event.getServices().getStrategyManager();
			final List<GenericPlanStrategy<Plan, Person>> strategies = manager.getStrategies(null);
			if (this.initialWeights == null) {
				this.initialWeights = new ArrayList<>(manager.getWeights(null));
			}
			final double rate = 1.0 / (1.0 + event.getIteration() - this.firstIteration);

			double innovationSum = 0.0;
			double selectorSum = 0.0;
			for (int i = 0; i < strategies.size(); i++) {
				if (isInnovation(strategies.get(i).toString())) {
					innovationSum += this.initialWeights.get(i);
				} else {
					selectorSum += this.initialWeights.get(i);
				}
			}
			for (int i = 0; i < strategies.size(); i++) {
				final double w = this.initialWeights.get(i);
				final double newWeight = isInnovation(strategies.get(i).toString())
						? (innovationSum > 0 ? rate * w / innovationSum : 0.0)
						: (selectorSum > 0 ? (1.0 - rate) * w / selectorSum : 0.0);
				manager.changeWeightOfStrategy(strategies.get(i), null, newWeight);
			}
		}
	}
}
