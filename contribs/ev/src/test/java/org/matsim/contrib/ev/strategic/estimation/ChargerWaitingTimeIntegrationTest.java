package org.matsim.contrib.ev.strategic.estimation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.inject.Key;
import com.google.inject.TypeLiteral;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationBinning;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationCollector;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationContainer;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationParameters;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationUpdater;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimator;
import org.matsim.contrib.ev.strategic.estimation.ChargerWaitingTimeModule;
import org.matsim.contrib.ev.strategic.estimation.DefaultChargerEstimator;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationContainer.Item;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.consistency.BeanValidationConfigConsistencyChecker;
import org.matsim.core.config.groups.ControllerConfigGroup.CompressionType;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Injector;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.ShutdownEvent;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.controler.listener.ControllerListener;
import org.matsim.core.events.handler.EventHandler;
import org.matsim.testcases.MatsimTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class ChargerWaitingTimeIntegrationTest {

	@RegisterExtension public MatsimTestUtils utils = new MatsimTestUtils();
	@TempDir Path temp;

	private Config config(boolean enabled) {
		var config = ConfigUtils.createConfig();
		var strategic = StrategicChargingConfigGroup.get(config);
		if (enabled) {
			var parameters = new ChargerEstimationParameters();
			parameters.setEndTime(1800);
			parameters.setMinimumObservations(1);
			strategic.addParameterSet(parameters);
		}
		return config;
	}

	private OutputDirectoryHierarchy output(String name) {
		return new OutputDirectoryHierarchy(temp.resolve(name).toString(), "wait-test",
				OverwriteFileSetting.failIfDirectoryExists, CompressionType.gzip);
	}

	private com.google.inject.Injector injector(Config config, OutputDirectoryHierarchy output) {
		return Injector.createInjector(config, new AbstractModule() {
			@Override public void install() {
				bind(OutputDirectoryHierarchy.class).toInstance(output);
				install(new ChargerWaitingTimeModule());
			}
		});
	}

	@Test
	void absentEstimationParameterSetRegistersNoEstimatorOrCallbacks() {
		var injector = injector(config(false), output("disabled"));
		assertNull(injector.getExistingBinding(Key.get(ChargerEstimator.class)));
		// Provider declarations may exist, but no handlers/listeners should request their instances.
		assertTrue(injector.getInstance(Key.get(new TypeLiteral<Set<EventHandler>>() { })).isEmpty());
		assertTrue(injector.getInstance(Key.get(new TypeLiteral<Set<ControllerListener>>() { })).isEmpty());
	}

	@Test
	void enabledModuleProvidesEstimatorAndReadsRelativeWarmStart() throws IOException {
		var config = config(true);
		config.setContext(temp.toUri().toURL());
		var parameters = StrategicChargingConfigGroup.get(config).getEstimationParameters();
		parameters.setInputFile("seed.csv.gz");
		var grid = new ChargerEstimationBinning(0, 1800, 900);
		var id = Id.create("charger", Charger.class);
		var original = new ChargerEstimationContainer(grid,
				Map.of(id, List.of(new Item(60, 0.2), new Item(120, 0.4))));
		original.write(temp.resolve("seed.csv.gz").toUri().toURL(), config.global().getDefaultDelimiter());
		var injector = injector(config, output("warm-start"));
		var estimator = injector.getInstance(ChargerEstimator.class);
		assertInstanceOf(DefaultChargerEstimator.class, estimator);
		assertEquals(60, estimator.estimateWaitingTime(id, 0));
		assertEquals(0.4, estimator.estimateFailureProbability(id, 900));
		assertSame(injector.getInstance(ChargerEstimationCollector.class),
				injector.getInstance(ChargerEstimationCollector.class));
	}

	@Test
	void emptyWarmStartPathIsRejectedRatherThanTreatedAsColdStart() throws IOException {
		var config = config(true);
		config.setContext(new java.net.URL(temp.toUri().toURL(), "missing/"));
		StrategicChargingConfigGroup.get(config).getEstimationParameters().setInputFile("");
		var injector = injector(config, output("empty-input"));
		assertThrows(com.google.inject.ProvisionException.class, () -> injector.getInstance(ChargerEstimator.class));
	}

	@Test
	void invalidEstimationParametersAreRejectedByConfigConsistencyChecks() {
		var config = config(true);
		StrategicChargingConfigGroup.get(config).getEstimationParameters().setInterval(0);
		assertThrows(jakarta.validation.ConstraintViolationException.class,
				() -> new BeanValidationConfigConsistencyChecker().checkConsistency(config));
	}

	private ChargerEstimationCollector seededCollector() {
		var grid = new ChargerEstimationBinning(0, 1800, 900);
		var collector = new ChargerEstimationCollector(grid, 0.5, 1);
		var id = Id.create("charger", Charger.class);
		collector.setData(new ChargerEstimationContainer(grid, Map.of(id, List.of(new Item(60, 0.2), new Item(120, 0.4)))));
		return collector;
	}

	@Test
	void updaterWritesSelectedIterationsWithConfiguredCompressionAndRunId() throws IOException {
		var collector = seededCollector();
		var output = output("selected");
		output.createIterationDirectory(0);
		output.createIterationDirectory(1);
		var updater = new ChargerEstimationUpdater(collector, output, 2, ";", CompressionType.gzip);
		updater.notifyIterationEnds(new IterationEndsEvent(null, 0, false));
		var iterationFile = Path.of(output.getIterationFilename(0, ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip));
		assertTrue(Files.exists(iterationFile));
		var restored = new ChargerEstimationContainer(new ChargerEstimationBinning(0, 1800, 900));
		restored.read(iterationFile.toUri().toURL(), ";");
		assertEquals(collector.getData().getObservedIds(), restored.getObservedIds());
		for (var id : restored.getObservedIds()) {
			assertEquals(collector.getData().getByIndex(id, 0), restored.getByIndex(id, 0));
		}
		updater.notifyIterationEnds(new IterationEndsEvent(null, 1, false));
		assertFalse(Files.exists(Path.of(output.getIterationFilename(1, ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip))));
	}

	@Test
	void normalShutdownCopiesLastWrittenIteration() throws IOException {
		var collector = seededCollector();
		var output = output("shutdown-written");
		output.createIterationDirectory(0);
		var updater = new ChargerEstimationUpdater(collector, output, 1, ";", CompressionType.gzip);
		updater.notifyIterationEnds(new IterationEndsEvent(null, 0, true));
		updater.notifyShutdown(new ShutdownEvent(null, false, 0, null));
		var iteration = Path.of(output.getIterationFilename(0, ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip));
		var root = Path.of(output.getOutputFilename(ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip));
		assertArrayEquals(Files.readAllBytes(iteration), Files.readAllBytes(root));
	}

	@Test
	void lastIterationIsWrittenEvenWhenItDoesNotMatchWriteInterval() throws IOException {
		var collector = seededCollector();
		var output = output("shutdown-unwritten");
		output.createIterationDirectory(0);
		output.createIterationDirectory(1);
		var updater = new ChargerEstimationUpdater(collector, output, 2, ";", CompressionType.gzip);
		updater.notifyIterationEnds(new IterationEndsEvent(null, 0, false));
		collector.reset(1);
		var id = collector.getData().getObservedIds().iterator().next();
		collector.setData(new ChargerEstimationContainer(new ChargerEstimationBinning(0, 1800, 900),
				Map.of(id, List.of(new Item(180, 0.6), new Item(240, 0.8)))));
		updater.notifyIterationEnds(new IterationEndsEvent(null, 1, true));
		updater.notifyShutdown(new ShutdownEvent(null, false, 1, null));
		var root = Path.of(output.getOutputFilename(ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip));
		assertTrue(Files.exists(root), "Final snapshot must not disappear when the final iteration is not a write iteration");
		var restored = new ChargerEstimationContainer(new ChargerEstimationBinning(0, 1800, 900));
		restored.read(root.toUri().toURL(), ";");
		assertEquals(new Item(180, 0.6), restored.getByIndex(id, 0));
	}

	@Test
	void zeroWriteIntervalSuppressesIntermediateOutputButStillWritesFinalIteration() {
		var output = output("no-output");
		output.createIterationDirectory(0);
		output.createIterationDirectory(1);
		var updater = new ChargerEstimationUpdater(seededCollector(), output, 0, ";", CompressionType.gzip);
		updater.notifyIterationEnds(new IterationEndsEvent(null, 0, false));
		assertFalse(Files.exists(Path.of(output.getIterationFilename(0, ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip))));
		assertFalse(Files.exists(Path.of(output.getOutputFilename(ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip))));
		updater.notifyIterationEnds(new IterationEndsEvent(null, 1, true));
		updater.notifyShutdown(new ShutdownEvent(null, false, 1, null));
		assertTrue(Files.exists(Path.of(output.getIterationFilename(1, ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip))));
		assertTrue(Files.exists(Path.of(output.getOutputFilename(ChargerEstimationUpdater.OUTPUT_FILE, CompressionType.gzip))));
	}

	@Test
	void learnsFromRealEventsAndPublishesBeforeNextIteration() throws IOException {
		var scenario = new TestScenarioBuilder(utils).enableStrategicCharging(1)
				.addWorkCharger(8, 8, 1, 1.0, "default").setElectricVehicleRange(10000)
				.addPerson("person", 0.5).addActivity("home", 0, 0, 10 * 3600)
				.addActivity("work", 8, 8, 18 * 3600).addActivity("home", 0, 0)
				.addPerson("other", 0.5).addActivity("home", 0, 0, 10 * 3600)
				.addActivity("work", 8, 8, 18 * 3600).addActivity("home", 0, 0).build();
		var strategic = StrategicChargingConfigGroup.get(scenario.config());
		strategic.addParameterSet(new UniformChargingTariffParameters());
		strategic.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);
		((RandomChargingPlanInnovator.Parameters) strategic.getInnovationParameters()).setActivityInclusionProbability(1);
		var infrastructure = (ChargingInfrastructureSpecification) scenario.scenario().getScenarioElement("infrastructure");
		var chargerId = infrastructure.getChargerSpecifications().keySet().iterator().next();
		for (var person : scenario.scenario().getPopulation().getPersons().values()) {
			var plan = new ChargingPlan();
			plan.addChargingActivity(new ChargingPlanActivity(1, 1, chargerId, UniformChargingTariff.ID, false));
			var plans = ChargingPlans.get(person.getSelectedPlan());
			plans.addChargingPlan(plan);
			plans.setSelectedPlan(plan);
		}
		var parameters = new ChargerEstimationParameters();
		parameters.setMinimumObservations(1);
		strategic.addParameterSet(parameters);
		List<ChargerEstimationContainer> snapshots = new ArrayList<>();
		scenario.controller().addOverridingModule(new ChargerWaitingTimeModule());
		scenario.controller().addOverridingModule(new AbstractModule() {
			@Override public void install() {
				addControllerListenerBinding().toInstance((IterationStartsListener) event -> snapshots.add(
						event.getServices().getInjector().getInstance(ChargerEstimationCollector.class).getData()));
			}
		});
		scenario.controller().run();
		assertFalse(scenario.tracker().chargingStartEvents.isEmpty());
		var injector = scenario.controller().getInjector();
		assertInstanceOf(DefaultChargerEstimator.class, injector.getInstance(ChargerEstimator.class));
		assertEquals(2, snapshots.size());
		assertTrue(snapshots.getFirst().getObservedIds().isEmpty());
		assertFalse(snapshots.getLast().getObservedIds().isEmpty());
		var grid = injector.getInstance(ChargerEstimationBinning.class);
		var previous = snapshots.getLast();
		assertTrue(java.util.stream.IntStream.range(0, grid.bins)
				.anyMatch(bin -> previous.getByIndex(chargerId, bin).failureProbability() > 0));
		var output = injector.getInstance(OutputDirectoryHierarchy.class);
		var file = Path.of(output.getOutputFilename(ChargerEstimationUpdater.OUTPUT_FILE,
				scenario.config().controller().getCompressionType()));
		var restored = new ChargerEstimationContainer(grid);
		restored.read(file.toUri().toURL(), scenario.config().global().getDefaultDelimiter());
		assertEquals(injector.getInstance(ChargerEstimationCollector.class).getData().getObservedIds(), restored.getObservedIds());
	}
}
