package se.vti.emulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.PersonDepartureEvent;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup.NetworkRouteConsistencyCheck;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.controler.events.AfterMobsimEvent;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.listener.AfterMobsimListener;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.vehicles.Vehicle;

import com.google.inject.Key;
import com.google.inject.TypeLiteral;

import se.vti.atap.matsim.LinkTravelTimeCopy;
import se.vti.emulation.emulators.NetworkLegEmulator;

/**
 * Runs the equil scenario (100 agents, 900 s travel time bins) in QSim and then
 * emulates the very same plans with the travel times that QSim realized. Per
 * car trip and per agent, travel times and scores of both are compared. The
 * test fails if the mean absolute relative difference of the trip travel times
 * exceeds {@link #MAX_MEAN_ABS_REL_TRIP_TT_DIFF}. Differences are also printed
 * and written to {@code target/emulation-vs-qsim/}.
 */
class EmulationVsQSimComparisonTest {

	private static final Path OUTPUT_DIR = Paths.get("target", "emulation-vs-qsim");

	// -------------------- TESTS --------------------

	/**
	 * Mean absolute relative difference of the car trip travel times (emulation vs.
	 * QSim) must stay below this limit.
	 */
	private static final double MAX_MEAN_ABS_REL_TRIP_TT_DIFF = 0.05;

	@Test
	void equil100_bin900() throws IOException {
		final double meanAbsRelDiff = this.compare("equil100_bin900", "plans100.xml", 900);
		assertTrue(meanAbsRelDiff <= MAX_MEAN_ABS_REL_TRIP_TT_DIFF,
				"mean |relative trip travel time difference| between emulation and QSim is " + meanAbsRelDiff
						+ ", allowed is " + MAX_MEAN_ABS_REL_TRIP_TT_DIFF);
	}

	// -------------------- RECORDING --------------------

	/** One car trip as seen in an event stream. */
	private record TripTimes(double departure_s, double arrival_s) {
		double travelTime_s() {
			return this.arrival_s - this.departure_s;
		}
	}

	/** Collects the car trips of every person from departure and arrival events. */
	private static class TripCollector implements BasicEventHandler {
		final Map<Id<Person>, List<TripTimes>> personId2trips = new LinkedHashMap<>();
		private final Map<Id<Person>, Double> openDepartures = new LinkedHashMap<>();
		int stuckCnt = 0;

		@Override
		public synchronized void handleEvent(Event event) {
			if (event instanceof PersonDepartureEvent e && TransportMode.car.equals(e.getLegMode())) {
				this.openDepartures.put(e.getPersonId(), e.getTime());
			} else if (event instanceof PersonArrivalEvent e && TransportMode.car.equals(e.getLegMode())) {
				final Double departure_s = this.openDepartures.remove(e.getPersonId());
				if (departure_s != null) {
					this.personId2trips.computeIfAbsent(e.getPersonId(), id -> new ArrayList<>())
							.add(new TripTimes(departure_s, e.getTime()));
				}
			} else if (event instanceof PersonStuckEvent) {
				this.stuckCnt++;
			}
		}
	}

	/**
	 * Remembers what QSim realized (trips come from the event handler, travel times
	 * after the mobsim, scores after scoring) and then emulates the same plans.
	 */
	private static class Recorder implements AfterMobsimListener, IterationEndsListener {
		final TripCollector emulatedTrips = new TripCollector();
		final Map<Id<Person>, Double> qsimScores = new LinkedHashMap<>();
		final Map<Id<Person>, Double> emulatedScores = new LinkedHashMap<>();
		private Map<String, TravelTime> realizedTravelTimes = null;

		@Override
		public void notifyAfterMobsim(AfterMobsimEvent event) {
			final Map<String, TravelTime> realized = event.getServices().getInjector()
					.getInstance(Key.get(new TypeLiteral<Map<String, TravelTime>>() {
					}));
			this.realizedTravelTimes = new LinkedHashMap<>();
			realized.forEach((mode, tt) -> this.realizedTravelTimes.put(mode, new LinkTravelTimeCopy(tt,
					event.getServices().getConfig(), event.getServices().getScenario().getNetwork())));
		}

		@Override
		public void notifyIterationEnds(IterationEndsEvent event) {
			final Scenario scenario = event.getServices().getScenario();
			scenario.getPopulation().getPersons().values()
					.forEach(p -> this.qsimScores.put(p.getId(), p.getSelectedPlan().getScore()));

			// Emulation overwrites plan times and scores, which is fine at this point.
			final EmulationEngine engine = event.getServices().getInjector().getInstance(EmulationEngine.class);
			engine.emulate(scenario.getPopulation().getPersons().values(), event.getIteration(),
					List.of(this.realizedTravelTimes), this.emulatedTrips, true);

			scenario.getPopulation().getPersons().values()
					.forEach(p -> this.emulatedScores.put(p.getId(), p.getSelectedPlan().getScore()));
		}
	}

	// -------------------- SCENARIO --------------------

	private static Config equilConfig(String plansFile, int travelTimeBinSize_s, Path outputDir) {
		final URL equil = ExamplesUtils.getTestScenarioURL("equil");
		final Config config = ConfigUtils.loadConfig(IOUtils.extendUrl(equil, "config.xml"),
				new EmulationConfigGroup());
		config.plans().setInputFile(plansFile);
		config.controller().setOutputDirectory(outputDir.toString());
		config.controller().setOverwriteFileSetting(OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setFirstIteration(0);
		config.controller().setLastIteration(0);
		config.controller().setCompressionType(ControllerConfigGroup.CompressionType.none);
		config.controller().setCreateGraphsInterval(0);
		config.controller().setWritePlansInterval(0);
		config.controller().setWriteEventsInterval(0);
		config.global().setNumberOfThreads(1); // keeps the event collection single-threaded
		config.travelTimeCalculator().setTraveltimeBinSize(travelTimeBinSize_s);
		config.routing().setNetworkRouteConsistencyCheck(NetworkRouteConsistencyCheck.disable);
		config.routing().setAccessEgressConsistencyCheck(RoutingConfigGroup.AccessEgressConsistencyCheck.disable);
		return config;
	}

	@TempDir
	Path tempDir;

	// -------------------- COMPARISON --------------------

	private double compare(String name, String plansFile, int travelTimeBinSize_s)
			throws IOException {
		final Config config = equilConfig(plansFile, travelTimeBinSize_s, this.tempDir.resolve("output-" + name));
		final Scenario scenario = ScenarioUtils.loadScenario(config);

		final TripCollector qsimTrips = new TripCollector();
		final Recorder recorder = new Recorder();
		final Controler controler = new Controler(scenario);
		final EmulationParameters emulationParameters = new EmulationParameters();
		controler.addOverridingModule(new EmulationModule(emulationParameters));
		controler.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				this.addEventHandlerBinding().toInstance(qsimTrips);
				this.addControlerListenerBinding().toInstance(recorder);
			}
		});
		controler.run();

		// Sanity only: both must describe the same set of trips.
		assertFalse(qsimTrips.personId2trips.isEmpty(), "QSim produced no car trips");
		assertEquals(qsimTrips.personId2trips.size(), recorder.emulatedTrips.personId2trips.size(),
				"number of persons with car trips (QSim vs emulation)");
		assertTrue(recorder.emulatedTrips.personId2trips.keySet().equals(qsimTrips.personId2trips.keySet()),
				"QSim and emulation do not describe the same persons");

		final List<Double> ttDiffs = new ArrayList<>();
		final List<Double> ttRelDiffs = new ArrayList<>();
		final List<Double> depDiffs = new ArrayList<>();
		final List<Double> qsimTts = new ArrayList<>();
		final List<String> tripRows = new ArrayList<>();
		for (var entry : qsimTrips.personId2trips.entrySet()) {
			final List<TripTimes> q = entry.getValue();
			final List<TripTimes> e = recorder.emulatedTrips.personId2trips.get(entry.getKey());
			assertEquals(q.size(), e.size(), "trip count of " + entry.getKey());
			for (int i = 0; i < q.size(); i++) {
				final double ttDiff = e.get(i).travelTime_s() - q.get(i).travelTime_s();
				final double depDiff = e.get(i).departure_s() - q.get(i).departure_s();
				ttDiffs.add(ttDiff);
				depDiffs.add(depDiff);
				qsimTts.add(q.get(i).travelTime_s());
				ttRelDiffs.add(q.get(i).travelTime_s() > 0 ? ttDiff / q.get(i).travelTime_s() : 0.0);
				tripRows.add(entry.getKey() + "," + i + "," + q.get(i).departure_s() + "," + e.get(i).departure_s()
						+ "," + q.get(i).travelTime_s() + "," + e.get(i).travelTime_s() + "," + ttDiff);
			}
		}

		final List<Double> scoreDiffs = new ArrayList<>();
		final List<String> scoreRows = new ArrayList<>();
		for (var entry : recorder.qsimScores.entrySet()) {
			final double diff = recorder.emulatedScores.get(entry.getKey()) - entry.getValue();
			scoreDiffs.add(diff);
			scoreRows.add(entry.getKey() + "," + entry.getValue() + "," + recorder.emulatedScores.get(entry.getKey())
					+ "," + diff);
		}

		Files.createDirectories(OUTPUT_DIR);
		write(OUTPUT_DIR.resolve(name + "_trips.csv"),
				"personId,tripIndex,qsimDeparture_s,emulDeparture_s,qsimTravelTime_s,emulTravelTime_s,diff_s", tripRows);
		write(OUTPUT_DIR.resolve(name + "_scores.csv"), "personId,qsimScore,emulScore,diff", scoreRows);

		final StringBuilder report = new StringBuilder();
		report.append("\n===== ").append(name).append(" (").append(plansFile).append(", travel time bin ")
				.append(travelTimeBinSize_s).append(" s) =====\n");
		report.append("persons: ").append(qsimScores(recorder).size()).append(", car trips: ").append(ttDiffs.size())
				.append(", stuck (QSim/emulation): ").append(qsimTrips.stuckCnt).append("/")
				.append(recorder.emulatedTrips.stuckCnt).append("\n");
		report.append(row("QSim trip travel time [s]", qsimTts));
		report.append(row("diff trip departure [s]", depDiffs));
		report.append(row("diff trip travel time [s]", ttDiffs));
		report.append(row("rel. diff trip travel time", ttRelDiffs));
		report.append(row("QSim agent score", new ArrayList<>(recorder.qsimScores.values())));
		report.append(row("diff agent score", scoreDiffs));
		System.out.println(report);
		Files.writeString(OUTPUT_DIR.resolve(name + "_summary.txt"), report.toString());

		return ttRelDiffs.stream().mapToDouble(Math::abs).average().orElse(Double.NaN);
	}

	private static Map<Id<Person>, Double> qsimScores(Recorder r) {
		return r.qsimScores;
	}

	// -------------------- STATISTICS --------------------

	private static String row(String label, List<Double> values) {
		final double[] v = values.stream().mapToDouble(x -> x).toArray();
		final double[] abs = Arrays.stream(v).map(Math::abs).sorted().toArray();
		final double mean = Arrays.stream(v).average().orElse(Double.NaN);
		final double meanAbs = Arrays.stream(abs).average().orElse(Double.NaN);
		final double rms = Math.sqrt(Arrays.stream(v).map(x -> x * x).average().orElse(Double.NaN));
		final double min = Arrays.stream(v).min().orElse(Double.NaN);
		final double max = Arrays.stream(v).max().orElse(Double.NaN);
		final double p95Abs = abs.length == 0 ? Double.NaN : abs[(int) Math.min(abs.length - 1, Math.ceil(0.95 * abs.length) - 1)];
		return String.format("  %-28s mean=%10.4f  mean|.|=%9.4f  rms=%9.4f  p95|.|=%9.4f  min=%10.4f  max=%10.4f%n", label,
				mean, meanAbs, rms, p95Abs, min, max);
	}

	private static void write(Path file, String header, List<String> rows) throws IOException {
		try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(file))) {
			w.println(header);
			rows.forEach(w::println);
		}
	}
}
