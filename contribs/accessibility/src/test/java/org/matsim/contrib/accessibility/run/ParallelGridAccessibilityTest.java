package org.matsim.contrib.accessibility.run;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Scenario;
import org.matsim.contrib.accessibility.AccessibilityConfigGroup;
import org.matsim.contrib.accessibility.AccessibilityConfigGroup.AreaOfAccesssibilityComputation;
import org.matsim.contrib.accessibility.AccessibilityModule;
import org.matsim.contrib.accessibility.CSVWriter;
import org.matsim.contrib.accessibility.FacilityDataExchangeInterface;
import org.matsim.contrib.accessibility.Modes4Accessibility;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.facilities.ActivityFacility;
import org.matsim.testcases.MatsimTestUtils;

/**
 * Runs a small grid-based (non person-based) accessibility computation once with and once without
 * parallelization and checks that both give the same values per cell, time and mode, and the same CSV file.
 */
public class ParallelGridAccessibilityTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	void parallelAndSequentialGiveSameResults() throws IOException {
		Result sequential = run(false, "sequential");
		Result parallel = run(true, "parallel");

		// 10 m tiles on a 200 m x 200 m box -> 400 cells, two times of day, two modes
		Assertions.assertEquals(400 * 2, sequential.values.size(), "unexpected number of (cell, time) entries");
		sequential.values.values().forEach(byMode -> Assertions.assertEquals(2, byMode.size()));

		Assertions.assertEquals(sequential.values.keySet(), parallel.values.keySet());
		for (Map.Entry<String, Map<String, Double>> entry : sequential.values.entrySet()) {
			Map<String, Double> parallelValues = parallel.values.get(entry.getKey());
			for (Map.Entry<String, Double> modeEntry : entry.getValue().entrySet()) {
				Assertions.assertEquals(modeEntry.getValue(), parallelValues.get(modeEntry.getKey()),
					"different value for " + entry.getKey() + ", mode " + modeEntry.getKey());
			}
			Assertions.assertEquals(entry.getValue().keySet(), parallelValues.keySet());
		}

		Assertions.assertEquals(1 + 400 * 2, sequential.csvLines.size(), "unexpected number of CSV lines");
		Assertions.assertEquals(sequential.csvLines, parallel.csvLines, "CSV output differs between parallel and sequential run");
	}

	private Result run(boolean useParallelization, String subDirectory) throws IOException {
		Config config = ConfigUtils.createConfig();
		String outputDirectory = utils.getOutputDirectory() + subDirectory;
		config.controller().setOutputDirectory(outputDirectory);
		config.controller().setOverwriteFileSetting(OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setLastIteration(0);
		config.routing().setRoutingRandomness(0.);

		AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class);
		acg.setComputingAccessibilityForMode(Modes4Accessibility.freespeed, true);
		acg.setComputingAccessibilityForMode(Modes4Accessibility.car, true);
		acg.setAreaOfAccessibilityComputation(AreaOfAccesssibilityComputation.fromBoundingBox);
		acg.setBoundingBoxBottom(0.);
		acg.setBoundingBoxTop(200.);
		acg.setBoundingBoxLeft(0.);
		acg.setBoundingBoxRight(200.);
		acg.setTileSize_m(10);
		acg.setTimeOfDay(List.of(8. * 3600, 17. * 3600));
		acg.setUseParallelization(useParallelization);

		Scenario scenario = TinyAccessibilityTest.createTestScenario(config);
		Controler controler = new Controler(scenario);

		AccessibilityModule module = new AccessibilityModule();
		ConcurrentCollector collector = new ConcurrentCollector();
		module.addFacilityDataExchangeListener(collector);
		controler.addOverridingModule(module);
		controler.run();

		Path csv;
		try (Stream<Path> files = Files.walk(Path.of(outputDirectory))) {
			csv = files.filter(p -> p.getFileName().toString().equals(CSVWriter.FILE_NAME)).findFirst()
				.orElseThrow(() -> new AssertionError("no " + CSVWriter.FILE_NAME + " written in " + outputDirectory));
		}
		return new Result(new TreeMap<>(collector.values), Files.readAllLines(csv));
	}

	private record Result(Map<String, Map<String, Double>> values, List<String> csvLines) {
	}

	/** Thread-safe listener; keys are "facilityId x y time" so that results of both runs can be compared. */
	private static class ConcurrentCollector implements FacilityDataExchangeInterface {
		private final Map<String, Map<String, Double>> values = new ConcurrentHashMap<>();

		@Override
		public void setFacilityAccessibilities(ActivityFacility measurePoint, Double timeOfDay, String mode, double accessibility) {
			String key = measurePoint.getId() + " " + measurePoint.getCoord().getX() + " " + measurePoint.getCoord().getY() + " " + timeOfDay;
			Double previous = values.computeIfAbsent(key, k -> new ConcurrentHashMap<>()).put(mode, accessibility);
			Assertions.assertNull(previous, "value reported twice for " + key + ", mode " + mode);
		}

		@Override
		public void finish() {
		}
	}
}
