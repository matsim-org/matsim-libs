package org.matsim.contrib.ev.strategic.estimation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.charging.ChargingStartEvent;
import org.matsim.contrib.ev.charging.QueuedAtChargerEvent;
import org.matsim.contrib.ev.charging.QuitQueueAtChargerEvent;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationBinning;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationCollector;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationContainer;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationParameters;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimator;
import org.matsim.contrib.ev.strategic.estimation.DefaultChargerEstimator;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationContainer.Item;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.ConfigWriter;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;

import static org.junit.jupiter.api.Assertions.*;

class ChargerWaitingTimeTest {

	private static final Id<Charger> A = Id.create("a", Charger.class);
	private static final Id<Charger> B = Id.create("b", Charger.class);
	private static final ChargerEstimationBinning GRID = new ChargerEstimationBinning(0, 1800, 900);
	@TempDir Path temp;

	private ChargerEstimationContainer data(Item first, Item second) {
		return new ChargerEstimationContainer(GRID, new HashMap<>(Map.of(A,
				new ArrayList<>(List.of(first, second)))));
	}

	private void queue(ChargerEstimationCollector collector, String vehicle, double time) {
		collector.handleEvent(new QueuedAtChargerEvent(time, A, Id.createVehicleId(vehicle)));
	}

	private void start(ChargerEstimationCollector collector, String vehicle, double time) {
		collector.handleEvent(new ChargingStartEvent(time, A, Id.createVehicleId(vehicle), 0));
	}

	@Test
	void timeBinsClampAtBothEndsAndSupportPartialFinalBin() {
		var grid = new ChargerEstimationBinning(100, 1100, 900);
		assertEquals(2, grid.bins);
		assertEquals(0, grid.bin(-1));
		assertEquals(0, grid.bin(100));
		assertEquals(0, grid.bin(999));
		assertEquals(1, grid.bin(1000));
		assertEquals(1, grid.bin(1100));
		assertEquals(1, grid.bin(100000)); // clamped, not wrapped
	}

	@Test
	void containerLooksUpByIndexAndTimeAndDefaultsUnknownChargersToZero() {
		var first = new Item(60, 0.2);
		var second = new Item(120, 0.4);
		var container = data(first, second);
		assertEquals(first, container.getByIndex(A, 0));
		assertEquals(first, container.getByTime(A, -1));
		assertEquals(second, container.getByTime(A, 900));
		assertEquals(second, container.getByTime(A, 86400));
		assertEquals(ChargerEstimationContainer.ZERO, container.getByTime(B, 0));
		assertEquals(java.util.Set.of(A), container.getObservedIds());
	}

	@Test
	void containerRejectsRowsWithWrongBinCount() {
		assertThrows(IllegalArgumentException.class,
				() -> new ChargerEstimationContainer(GRID, Map.of(A, List.of(new Item(60, 0.2)))));
	}

	@Test
	void itemRejectsInvalidWaitsAndProbabilities() {
		for (double wait : new double[] { -1, Double.NaN, Double.POSITIVE_INFINITY }) {
			assertThrows(IllegalArgumentException.class, () -> new Item(wait, 0));
		}
		for (double probability : new double[] { -0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY }) {
			assertThrows(IllegalArgumentException.class, () -> new Item(0, probability));
		}
		assertEquals(new Item(0, 1), new Item(0, 1));
	}

	@Test
	void estimatorReadsTheCollectorsCurrentContainer() {
		var collector = new ChargerEstimationCollector(GRID, 0.5, 2);
		ChargerEstimator estimator = new DefaultChargerEstimator(collector);
		assertEquals(0, estimator.estimateWaitingTime(A, 0));
		assertEquals(0, estimator.estimateFailureProbability(A, 0));
		collector.setData(data(new Item(60, 0.2), new Item(120, 0.4)));
		assertEquals(60, estimator.estimateWaitingTime(A, 0));
		assertEquals(0.4, estimator.estimateFailureProbability(A, 900));
		collector.setData(data(new Item(180, 0.6), ChargerEstimationContainer.ZERO));
		assertEquals(180, estimator.estimateWaitingTime(A, 0));
		assertEquals(0.6, estimator.estimateFailureProbability(A, 0));
		assertEquals(0, estimator.estimateWaitingTime(B, 0));
	}

	@Test
	void queuedStartsPublishWaitsInCompletionBinsWithoutChangingPreviousContainer() {
		var collector = new ChargerEstimationCollector(GRID, 1, 1);
		var previous = collector.getData();
		queue(collector, "queued", 840);
		start(collector, "queued", 960); // two minutes, recorded in bin 1, not bin 0
		assertTrue(collector.getData().getObservedIds().isEmpty()); // publication only at iteration end
		collector.update();
		assertEquals(new Item(120, 0), collector.getData().getByTime(A, 960));
		assertEquals(ChargerEstimationContainer.ZERO, collector.getData().getByTime(A, 840));
		assertTrue(previous.getObservedIds().isEmpty());
	}

	@Test
	void immediateStartsCountAsSuccessfulAttemptsAndZeroWaitSamples() {
		var collector = new ChargerEstimationCollector(GRID, 1, 1);
		collector.setData(data(new Item(120, 1), ChargerEstimationContainer.ZERO));
		start(collector, "immediate", 120);
		collector.update();
		// Immediate starts contribute zero waits and successful attempts.
		assertEquals(0, collector.getData().getByTime(A, 120).failureProbability());
		assertEquals(0, collector.getData().getByTime(A, 120).waitTime());
	}

	@Test
	void waitingMeanIncludesImmediateStartsButNotAbandonedQueues() {
		var collector = new ChargerEstimationCollector(GRID, 1, 1);
		queue(collector, "queued", 0);
		start(collector, "queued", 120);
		start(collector, "immediate", 120);
		queue(collector, "failed", 0);
		collector.handleEvent(new QuitQueueAtChargerEvent(300, A, Id.createVehicleId("failed")));
		collector.update();
		assertEquals(60, collector.getData().getByTime(A, 120).waitTime()); // (120 + 0) / 2
		assertEquals(1.0 / 3, collector.getData().getByTime(A, 120).failureProbability(), 1e-12);
	}

	@Test
	void quitQueuePublishesFailureProbability() {
		var collector = new ChargerEstimationCollector(GRID, 1, 1);
		queue(collector, "failed", 0);
		collector.handleEvent(new QuitQueueAtChargerEvent(120, A, Id.createVehicleId("failed")));
		collector.update();
		assertEquals(1, collector.getData().getByTime(A, 120).failureProbability());
	}

	@Test
	void smoothingUsesSuccessfulWaitsAndCompletedAttempts() {
		var collector = new ChargerEstimationCollector(GRID, 0.5, 2);
		collector.setData(data(new Item(120, 0.4), ChargerEstimationContainer.ZERO));
		queue(collector, "first", 0);
		queue(collector, "second", 0);
		start(collector, "first", 240);
		start(collector, "second", 360);
		collector.update();
		assertEquals(210, collector.getData().getByTime(A, 0).waitTime()); // 0.5 * 300 + 0.5 * 120
		assertEquals(0.2, collector.getData().getByTime(A, 0).failureProbability(), 1e-12);
	}

	@Test
	void insufficientSamplesRetainPreviousEstimates() {
		var collector = new ChargerEstimationCollector(GRID, 0.5, 2);
		var initial = data(new Item(120, 0.4), ChargerEstimationContainer.ZERO);
		collector.setData(initial);
		queue(collector, "only-one", 0);
		start(collector, "only-one", 600);
		collector.update();
		assertEquals(initial.getByTime(A, 0), collector.getData().getByTime(A, 0));
	}

	@Test
	void resetDiscardsUnfinishedQueuesAndRetainsPublishedData() {
		var collector = new ChargerEstimationCollector(GRID, 0.5, 2);
		var initial = data(new Item(120, 0.4), ChargerEstimationContainer.ZERO);
		collector.setData(initial);
		queue(collector, "unfinished", 0);
		collector.reset(1);
		collector.update();
		assertEquals(initial.getByTime(A, 0), collector.getData().getByTime(A, 0));
		assertEquals(initial.getByTime(A, 900), collector.getData().getByTime(A, 900));
	}

	@Test
	void updateOmitsAllZeroRows() {
		var collector = new ChargerEstimationCollector(GRID, 1, 1);
		collector.setData(data(ChargerEstimationContainer.ZERO, ChargerEstimationContainer.ZERO));
		collector.update();
		assertTrue(collector.getData().getObservedIds().isEmpty());
	}

	@Test
	void csvRoundTripRestoresWaitsAndFailuresById() throws IOException {
		var original = data(new Item(120, 0.4), new Item(30, 0.8));
		var url = temp.resolve("snapshot.csv.gz").toUri().toURL();
		original.write(url, ";");
		var restored = new ChargerEstimationContainer(GRID);
		restored.read(url, ";");
		assertEquals(original.getObservedIds(), restored.getObservedIds());
		for (int bin = 0; bin < GRID.bins; bin++) {
			assertEquals(original.getByIndex(A, bin), restored.getByIndex(A, bin));
		}
	}

	@Test
	void csvReadReplacesExistingDataAndFillsMissingBinsWithZero() throws IOException {
		var file = temp.resolve("sparse.csv");
		Files.writeString(file, "failureProbability;chargerId;waitTime;binIndex\n0.4;b;120;1\n");
		var restored = data(new Item(60, 0.2), new Item(120, 0.4));
		restored.read(file.toUri().toURL(), ";");
		assertEquals(java.util.Set.of(B), restored.getObservedIds());
		assertEquals(ChargerEstimationContainer.ZERO, restored.getByIndex(B, 0));
		assertEquals(new Item(120, 0.4), restored.getByIndex(B, 1));
	}

	@Test
	void emptyCsvRoundTrip() throws IOException {
		var url = temp.resolve("empty.csv").toUri().toURL();
		new ChargerEstimationContainer(GRID).write(url, ";");
		var restored = data(new Item(60, 0.2), new Item(120, 0.4));
		restored.read(url, ";");
		assertTrue(restored.getObservedIds().isEmpty());
	}

	@Test
	void csvReadRejectsInvalidProbabilities() throws IOException {
		var file = temp.resolve("invalid.csv");
		Files.writeString(file, "chargerId;binIndex;waitTime;failureProbability\na;0;120;1.1\n");
		assertThrows(IllegalArgumentException.class,
				() -> new ChargerEstimationContainer(GRID).read(file.toUri().toURL(), ";"));
	}

	@Test
	void csvDelimiterIsTreatedLiterally() throws IOException {
		var original = data(new Item(60, 0.2), new Item(120, 0.4));
		var url = temp.resolve("pipe.csv").toUri().toURL();
		original.write(url, "|");
		var restored = new ChargerEstimationContainer(GRID);
		restored.read(url, "|");
		assertEquals(original.getByIndex(A, 0), restored.getByIndex(A, 0));
	}

	@Test
	void csvReadFailsForUnsupportedChargerIdsContainingDelimiter() throws IOException {
		var id = Id.create("a;quoted", Charger.class);
		var original = new ChargerEstimationContainer(GRID,
				Map.of(id, List.of(new Item(60, 0.2), new Item(120, 0.4))));
		var url = temp.resolve("quoted.csv").toUri().toURL();
		original.write(url, ";");
		var restored = new ChargerEstimationContainer(GRID);
		assertThrows(NumberFormatException.class, () -> restored.read(url, ";"));
	}

	@Test
	void configRoundTripUsesOptionalStrategicEstimationParameterSet() {
		var config = ConfigUtils.createConfig();
		var strategic = StrategicChargingConfigGroup.get(config);
		assertNull(strategic.getEstimationParameters()); // no enabled flag: the parameter set enables estimation
		var params = new ChargerEstimationParameters();
		params.setStartTime(100);
		params.setEndTime(1100);
		params.setInterval(300);
		params.setSmoothingFactor(0.5);
		params.setMinimumObservations(2);
		params.setInputFile("input.csv.gz");
		params.setWriteInterval(3);
		strategic.addParameterSet(params);
		var file = temp.resolve("config.xml");
		new ConfigWriter(config).write(file.toString());
		var loaded = ConfigUtils.loadConfig(file.toString(), new StrategicChargingConfigGroup());
		var restored = StrategicChargingConfigGroup.get(loaded).getEstimationParameters();
		assertNotNull(restored);
		assertEquals(100, restored.getStartTime());
		assertEquals(1100, restored.getEndTime());
		assertEquals(300, restored.getInterval());
		assertEquals(0.5, restored.getSmoothingFactor());
		assertEquals(2, restored.getMinimumObservations());
		assertEquals("input.csv.gz", restored.getInputFile());
		assertEquals(3, restored.getWriteInterval());
	}

	@Test
	void consistencyChecksRejectInvalidGridAndLearningParameters() {
		assertDoesNotThrow(() -> checkParameters(new ChargerEstimationParameters()));
		var invalid = new ArrayList<ChargerEstimationParameters>();
		var params = new ChargerEstimationParameters(); params.setStartTime(Double.NaN); invalid.add(params);
		params = new ChargerEstimationParameters(); params.setEndTime(0); invalid.add(params);
		params = new ChargerEstimationParameters(); params.setInterval(0); invalid.add(params);
		params = new ChargerEstimationParameters(); params.setEndTime(-1); invalid.add(params);
		params = new ChargerEstimationParameters(); params.setSmoothingFactor(Double.NaN); invalid.add(params);
		params = new ChargerEstimationParameters(); params.setSmoothingFactor(1.1); invalid.add(params);
		params = new ChargerEstimationParameters(); params.setMinimumObservations(0); invalid.add(params);
		params = new ChargerEstimationParameters(); params.setWriteInterval(-1); invalid.add(params);
		for (var value : invalid) assertThrows(RuntimeException.class, () -> checkParameters(value));
	}

	private void checkParameters(ChargerEstimationParameters parameters) {
		var config = ConfigUtils.createConfig();
		StrategicChargingConfigGroup.get(config).addParameterSet(parameters);
		parameters.checkConsistency(config);
		// Test constraints without depending on Jakarta EL for formatting violation messages.
		try (var factory = Validation.byDefaultProvider().configure()
				.messageInterpolator(new ParameterMessageInterpolator()).buildValidatorFactory()) {
			var violations = factory.getValidator().validate(parameters);
			if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
		}
	}
}
