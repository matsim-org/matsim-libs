package org.matsim.application.analysis.emissions;

import org.apache.avro.file.DataFileReader;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.application.ApplicationUtils;
import org.matsim.application.avro.XYTData;
import org.matsim.application.options.InputOptions;
import org.matsim.contrib.emissions.Pollutant;
import org.matsim.contrib.emissions.utils.EmissionsConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.pt.transitSchedule.api.TransitScheduleWriter;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.MatsimVehicleWriter;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.vehicles.Vehicles;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class AirPollutionAnalysisTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	/**
	 * Pollutants in the 2005 sample emission factor tables. The other values of {@link Pollutant} are absent.
	 */
	private static final Set<String> SAMPLE_POLLUTANTS = Set.of("CO", "CO2_TOTAL", "FC", "HC", "NMHC", "NOx", "NO2", "PM", "SO2");

	private static final String COLD_START = """
		<event time="4200.0" type="vehicle enters traffic" person="gv_4499" link="link58" vehicle="gv_4499" networkMode="car" relativePosition="1.0"/>
		<event time="4201.0" type="vehicle leaves traffic" person="gv_4499" link="link58" vehicle="gv_4499" networkMode="car" relativePosition="1.0"/>
		""";

	/**
	 * The sample tables lack several pollutants and nothing is emitted in the first hour. The analysis must write one
	 * grid per day and one per hour for exactly the pollutants of the tables, and the hours must sum up to the day.
	 * In the hour at 1:00 there is a cold start only, and the cold table has no CO2_TOTAL and no SO2: these are zero then.
	 */
	@Test
	void gridsForPresentPollutantsOnly() throws IOException {

		Path runDirectory = writeRunDirectory(line -> true);
		Path outputDirectory = runAnalysis(runDirectory);

		assertThat(avroPollutants(outputDirectory, "emissions_grid_per_day")).isEqualTo(SAMPLE_POLLUTANTS);
		assertThat(avroPollutants(outputDirectory, "emissions_grid_per_hour")).isEqualTo(SAMPLE_POLLUTANTS);

		for (String pollutant : SAMPLE_POLLUTANTS) {
			XYTData perDay = readAvro(outputDirectory.resolve(pollutant + "_emissions_grid_per_day.avro"));
			XYTData perHour = readAvro(outputDirectory.resolve(pollutant + "_emissions_grid_per_hour.avro"));

			assertThat(perHour.getTimestamps()).as("hours of " + pollutant).hasSizeGreaterThan(1).contains(3600).doesNotContain(0);

			List<Float> day = perDay.getData().values().iterator().next();
			List<Float> hours = perHour.getData().values().iterator().next();
			assertEquals(day.size() * perHour.getTimestamps().size(), hours.size());
			assertThat(day).as("grid of " + pollutant).anyMatch(value -> value > 0);

			int coldStart = perHour.getTimestamps().indexOf(3600) * day.size();
			boolean emitted = hours.subList(coldStart, coldStart + day.size()).stream().anyMatch(value -> value != 0);
			assertEquals(!Set.of("CO2_TOTAL", "SO2").contains(pollutant), emitted, pollutant + " in the hour of the cold start");

			float max = Collections.max(day);
			for (int cell = 0; cell < day.size(); cell++) {
				double sum = 0;
				for (int hour = 0; hour < perHour.getTimestamps().size(); hour++) {
					sum += hours.get(hour * day.size() + cell);
				}
				assertEquals(day.get(cell), sum, 1e-5 * max, pollutant + " in cell " + cell);
			}
		}

		double perDay = sum(read(outputDirectory.resolve("CO2_TOTAL_emissions_grid_per_day.csv")));
		assertThat(perDay).isPositive();
		assertEquals(perDay, sum(read(outputDirectory.resolve("CO2_TOTAL_emissions_grid_per_hour.csv"))), 1e-9 * perDay);
	}

	/**
	 * The csv grids hold CO2_TOTAL only. They are not written when the tables lack it, the other grids are.
	 */
	@Test
	void noCsvGridsWithoutCO2Total() throws IOException {

		Path runDirectory = writeRunDirectory(line -> !line.contains(";CO2_TOTAL;") && !line.contains(";CO2(total);"));
		Path outputDirectory = runAnalysis(runDirectory);

		Set<String> expected = new HashSet<>(SAMPLE_POLLUTANTS);
		expected.remove("CO2_TOTAL");
		assertThat(avroPollutants(outputDirectory, "emissions_grid_per_day")).isEqualTo(expected);
		assertThat(avroPollutants(outputDirectory, "emissions_grid_per_hour")).isEqualTo(expected);
		assertThat(outputDirectory.resolve("CO2_TOTAL_emissions_grid_per_day.csv")).doesNotExist();
		assertThat(outputDirectory.resolve("CO2_TOTAL_emissions_grid_per_hour.csv")).doesNotExist();
	}

	/**
	 * Without any emission event the analysis writes no grids, instead of ending with an exception.
	 */
	@Test
	void runWithoutEmissions() throws IOException {

		Path runDirectory = writeRunDirectory(line -> true);
		try (Writer writer = IOUtils.getBufferedWriter(runDirectory.resolve("output_events.xml.gz").toString())) {
			writer.write("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<events version=\"1.0\">\n</events>\n");
		}

		Path outputDirectory = runAnalysis(runDirectory);

		assertThat(read(outputDirectory.resolve("emissions_per_link.csv"))).isEmpty();
		try (Stream<Path> files = Files.list(outputDirectory)) {
			assertThat(files.filter(file -> file.getFileName().toString().contains("emissions_grid"))).isEmpty();
		}
	}

	private Path runAnalysis(Path runDirectory) {

		Path outputDirectory = Path.of(utils.getOutputDirectory(), "analysis");
		List<String> args = new ArrayList<>(List.of("--run-directory", runDirectory.toString(), "--sample-size", "0.5"));
		for (String produce : ApplicationUtils.getSpec(AirPollutionAnalysis.class).produces()) {
			args.add("--output-" + InputOptions.argName(produce));
			args.add(outputDirectory.resolve(produce).toString());
		}
		new AirPollutionAnalysis().execute(args.toArray(String[]::new));
		return outputDirectory;
	}

	/**
	 * Writes a run directory as {@link AirPollutionAnalysis} expects it: config, network, vehicles and events of the
	 * emissions sample scenario, plus an empty transit schedule and empty transit vehicles (the scenario has no transit).
	 *
	 * @param tableLines which lines of the emission factor tables to keep
	 */
	private Path writeRunDirectory(Predicate<String> tableLines) throws IOException {

		Path runDirectory = Files.createDirectories(Path.of(utils.getOutputDirectory(), "run"));
		URL scenarioUrl = ExamplesUtils.getTestScenarioURL("emissions-sampleScenario/testv2_Vehv2");
		Config config = ConfigUtils.loadConfig(IOUtils.extendUrl(scenarioUrl, "config_average.xml"), new EmissionsConfigGroup());

		EmissionsConfigGroup emissionsConfig = ConfigUtils.addOrGetModule(config, EmissionsConfigGroup.class);
		emissionsConfig.setHbefaVehicleDescriptionSource(EmissionsConfigGroup.HbefaVehicleDescriptionSource.asEngineInformationAttributes);
		// Absolute paths: the config of the run directory must not depend on the location of the original config.
		emissionsConfig.setAverageColdEmissionFactorsFile(
			copyTable(scenarioUrl, "sample_EFA_ColdStart_vehcat_2005average.csv", runDirectory, tableLines));
		emissionsConfig.setAverageWarmEmissionFactorsFile(
			copyTable(scenarioUrl, "sample_EFA_HOT_vehcat_2005average.csv", runDirectory, tableLines));

		Scenario scenario = ScenarioUtils.loadScenario(config);

		ConfigUtils.writeConfig(config, runDirectory.resolve("output_config.xml").toString());
		NetworkUtils.writeNetwork(scenario.getNetwork(), runDirectory.resolve("output_network.xml.gz").toString());
		new MatsimVehicleWriter(scenario.getVehicles()).writeFile(runDirectory.resolve("output_vehicles.xml.gz").toString());
		new TransitScheduleWriter(scenario.getTransitSchedule()).writeFile(runDirectory.resolve("output_transitSchedule.xml.gz").toString());
		// The vehicles schema requires at least one vehicle type.
		Vehicles transitVehicles = VehicleUtils.createVehiclesContainer();
		transitVehicles.addVehicleType(VehicleUtils.createVehicleType(Id.create("unused", VehicleType.class)));
		new MatsimVehicleWriter(transitVehicles).writeFile(runDirectory.resolve("output_transitVehicles.xml.gz").toString());

		// The sample events, after a vehicle that starts at 1:10 and never enters a link: a cold start without warm emissions.
		try (BufferedReader reader = IOUtils.getBufferedReader(IOUtils.extendUrl(scenarioUrl, "../output_events.xml.gz"));
			 Writer writer = IOUtils.getBufferedWriter(runDirectory.resolve("output_events.xml.gz").toString())) {
			for (String line = reader.readLine(); line != null; line = reader.readLine()) {
				writer.write(line + "\n");
				if (line.startsWith("<events")) {
					writer.write(COLD_START);
				}
			}
		}
		return runDirectory;
	}

	private static String copyTable(URL scenarioUrl, String name, Path directory, Predicate<String> lines) throws IOException {
		Path copy = directory.resolve(name);
		try (BufferedReader reader = IOUtils.getBufferedReader(IOUtils.extendUrl(scenarioUrl, "../" + name))) {
			Files.write(copy, reader.lines().filter(lines).toList());
		}
		return copy.toAbsolutePath().toString();
	}

	/**
	 * The pollutants for which there is an avro grid of the given name.
	 */
	private static Set<String> avroPollutants(Path directory, String name) throws IOException {
		String suffix = "_" + name + ".avro";
		try (Stream<Path> files = Files.list(directory)) {
			return files.map(file -> file.getFileName().toString())
				.filter(file -> file.endsWith(suffix))
				.map(file -> file.substring(0, file.length() - suffix.length()))
				.collect(Collectors.toSet());
		}
	}

	private static XYTData readAvro(Path file) throws IOException {
		try (DataFileReader<XYTData> reader = new DataFileReader<>(file.toFile(), new SpecificDatumReader<>(XYTData.class))) {
			return reader.next();
		}
	}

	private static double sum(List<CSVRecord> records) {
		return records.stream().mapToDouble(record -> Double.parseDouble(record.get("value"))).sum();
	}

	private static List<CSVRecord> read(Path file) throws IOException {
		try (Reader reader = IOUtils.getBufferedReader(file.toString());
			 CSVParser parser = CSVFormat.DEFAULT.builder().setCommentMarker('#').setHeader().setSkipHeaderRecord(true).build().parse(reader)) {
			return parser.getRecords();
		}
	}
}
