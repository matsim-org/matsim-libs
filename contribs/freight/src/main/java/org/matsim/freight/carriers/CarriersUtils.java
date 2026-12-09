/*
 *   *********************************************************************** *
 *   project: org.matsim.*
 *   *********************************************************************** *
 *                                                                           *
 *   copyright       : (C)  by the members listed in the COPYING,        *
 *                     LICENSE and WARRANTY file.                            *
 *   email           : info at matsim dot org                                *
 *                                                                           *
 *   *********************************************************************** *
 *                                                                           *
 *     This program is free software; you can redistribute it and/or modify  *
 *     it under the terms of the GNU General Public License as published by  *
 *     the Free Software Foundation; either version 2 of the License, or     *
 *     (at your option) any later version.                                   *
 *     See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                           *
 *   ***********************************************************************
 *
 */

package org.matsim.freight.carriers;

import com.graphhopper.jsprit.analysis.toolbox.StopWatch;
import com.graphhopper.jsprit.core.algorithm.VehicleRoutingAlgorithm;
import com.graphhopper.jsprit.core.algorithm.listener.VehicleRoutingAlgorithmListeners;
import com.graphhopper.jsprit.core.problem.VehicleRoutingProblem;
import com.graphhopper.jsprit.core.problem.job.Shipment;
import com.graphhopper.jsprit.core.problem.solution.VehicleRoutingProblemSolution;
import com.graphhopper.jsprit.core.util.Solutions;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import javax.management.InvalidAttributeValueException;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.roadpricing.*;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.TimeDependentNetwork;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.core.utils.misc.Time;
import org.matsim.freight.carriers.analysis.CarriersAnalysis;
import org.matsim.freight.carriers.consistency_checkers.CarrierConsistencyCheckers;
import org.matsim.freight.carriers.jsprit.*;
import org.matsim.freight.carriers.splitter.CarrierSplitter;
import org.matsim.utils.objectattributes.attributable.Attributes;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;

public class CarriersUtils {

	static final String CARRIER_VEHICLE = "carrierVehicle";
	@SuppressWarnings("unused")
	private static final Logger log = LogManager.getLogger(CarriersUtils.class);
	/**
	 * From the outside, rather use {@link CarriersUtils#getCarriers(Scenario)} .
	 * This string constant will eventually become private.
	 */
	private static final String CARRIERS = "carriers";
	private static final String CARRIER_VEHICLE_TYPES = "carrierVehicleTypes";

	private static final String ATTR_SKILLS = "skills";
	private static final String ATTR_JSPRIT_SCORE = "jspritScore";
	private static final String ATTR_JSPRIT_Time = "jspritComputationTimeInSeconds";
	private static final String delimiter = "\t";

	private static final Object CSV_LOCK_FOR_WRITING_OUTPUT_PER_CARRIER = new Object();

	/**
	 * Enum to decide for which carriers a new solution should be created.
	 * This makes only a difference if the carriers already have a plan.
	 */
	public enum CarrierSelectionForSolution {
		solveForAllCarriersAndOverrideExistingPlans, //Overwrite all existing plans of the carriers and create new solutions.
		solveOnlyForCarrierWithoutPlans, //Create new solutions only for carriers with no plans. Existing plans of other carriers are not changed.
		solveForAllCarriersAndAddPlans // Add new plans to existing plans of carriers. The new plans are set as selected plans.
	}

	public static Carrier createCarrier(Id<Carrier> id) {
		return new CarrierImpl(id);
	}

	/**
	 * Splits each carrier in the scenario into smaller carriers by clustering its shipments or services.
	 * <p>
	 * This is a convenience entry point; the actual split implementation lives in {@link CarrierSplitter}.
	 *
	 * @param scenario MATSim scenario containing the network and carriers to split.
	 * @param clusterStrategy clustering strategy used to build the smaller carrier groups.
	 * @param shipmentClusterLocation location representation for shipment clustering; required for carriers with shipments.
	 * @param maxJobsPerCarrier target upper bound for jobs assigned to each new carrier.
	 */
	public static void splitCarriers(Scenario scenario, CarrierSplitter.ClusteringStrategy clusterStrategy,
			CarrierSplitter.ShipmentClusteringLocation shipmentClusterLocation, int maxJobsPerCarrier) {
		CarrierSplitter.splitCarriers(scenario, clusterStrategy, shipmentClusterLocation, maxJobsPerCarrier);
	}

	/**
	 * Adds a carrierVehicle to the CarrierCapabilities of the Carrier.
	 *
	 * @param carrier        the carrier
	 * @param carrierVehicle the vehicle to add
	 */
	public static void addCarrierVehicle(Carrier carrier, CarrierVehicle carrierVehicle) {
		carrier.getCarrierCapabilities().getCarrierVehicles().put(carrierVehicle.getId(), carrierVehicle);
	}

	public static CarrierVehicle getCarrierVehicle(Carrier carrier, Id<Vehicle> vehicleId) {
		CarrierVehicle veh = carrier.getCarrierCapabilities().getCarrierVehicles().get(vehicleId);
		if (veh != null) {
			return veh;
		}
		log.error("Vehicle with Id does not exists",
			new IllegalStateException("vehicle with id " + vehicleId + " is missing in Carrier: " + carrier.getId()));
		return null;
	}

	/**
	 * Adds an {@link CarrierService} to the {@link Carrier}.
	 *
	 * @param carrier        the carrier
	 * @param carrierService the service
	 */
	public static void addService(Carrier carrier, CarrierService carrierService) {
		carrier.getServices().put(carrierService.getId(), carrierService);
	}

	public static CarrierService getService(Carrier carrier, Id<CarrierService> serviceId) {
		CarrierService service = carrier.getServices().get(serviceId);
		if (service != null) {
			return service;
		}
		log.error("Service with Id does not exists",
			new IllegalStateException("Service with id " + serviceId + " is missing in Carrier: " + carrier.getId()));
		return null;
	}

	/**
	 * Adds an {@link CarrierShipment} to the {@link Carrier}.
	 *
	 * @param carrier         the carrier
	 * @param carrierShipment the shipment
	 */
	public static void addShipment(Carrier carrier, CarrierShipment carrierShipment) {
		carrier.getShipments().put(carrierShipment.getId(), carrierShipment);
	}

	public static CarrierShipment getShipment(Carrier carrier, Id<CarrierShipment> serviceId) {
		CarrierShipment shipment = carrier.getShipments().get(serviceId);
		if (shipment != null) {
			return shipment;
		}
		log.error("Shipment with Id does not exists",
			new IllegalStateException("Shipment with id " + serviceId + " is missing in Carrier: " + carrier.getId()));
		return null;
	}

	/** Clears all plans of a carrier and sets the selected plan to null.
	 * @param carrier	this carrier
	 */
	public static void clearCarrierPlans(Carrier carrier) {
		carrier.getPlans().clear();
		carrier.setSelectedPlan(null);
	}

	public static CarrierPlan copyPlan(CarrierPlan plan2copy) {
		List<ScheduledTour> tours = new ArrayList<>();
		for (ScheduledTour sTour : plan2copy.getScheduledTours()) {
			double depTime = sTour.getDeparture();
			CarrierVehicle vehicle = sTour.getVehicle();
			Tour tour = sTour.getTour().duplicate();
			tours.add(ScheduledTour.newInstance(tour, vehicle, depTime));
		}
		CarrierPlan copiedPlan = new CarrierPlan(tours);
		double initialScoreOfCopiedPlan = plan2copy.getScore();
		copiedPlan.setScore(initialScoreOfCopiedPlan);
		return copiedPlan;

	}

	private static final String CARRIER_MODE = "carrierMode";

	public static String getCarrierMode(Carrier carrier) {
		String result = (String) carrier.getAttributes().getAttribute(CARRIER_MODE);
		if (result == null) {
			return TransportMode.car;
		} else {
			return result;
		}
	}

	public static void setCarrierMode(Carrier carrier, String carrierMode) {
		carrier.getAttributes().putAttribute(CARRIER_MODE, carrierMode);
	}

	private static final String JSPRIT_ITERATIONS = "jspritIterations";

	public static int getJspritIterations(Carrier carrier) {
		Integer result = (Integer) carrier.getAttributes().getAttribute(JSPRIT_ITERATIONS);
		if (result == null) {
			log.error("Requested attribute jspritIterations does not exists for carrier {}. Will return {}.", carrier.getId(), Integer.MIN_VALUE);
			return Integer.MIN_VALUE;
		} else {
			return result;
		}
	}

	public static void setJspritIterations(Carrier carrier, int jspritIterations) {
		carrier.getAttributes().putAttribute(JSPRIT_ITERATIONS, jspritIterations);
	}

	/**
	 * Runs jsprit and so solves the VehicleRoutingProblem (VRP) for all {@link Carriers}, doing the following steps:
	 * - creating NetBasedCosts based on the network
	 * - building and solving the VRP for all carriers using jsprit
	 * - take the (best) solution, route and add it as {@link CarrierPlan} to the {@link Carrier}.
	 * <p>
	 *
	 * @param scenario the scenario
	 * @throws ExecutionException, InterruptedException
	 */
	public static void runJsprit(Scenario scenario) throws ExecutionException, InterruptedException {
		CarrierSelectionForSolution usedCarriersSolutionType = CarrierSelectionForSolution.solveForAllCarriersAndOverrideExistingPlans;
		log.warn("Running jsprit for all carriers with default solution type: {}", usedCarriersSolutionType);
		log.warn("This will overwrite all existing plans of the carriers and create new solutions.");
		runJsprit(scenario, usedCarriersSolutionType);
	}

	/**
	 * Runs jsprit and so solves the VehicleRoutingProblem (VRP) for all {@link Carriers}, doing the following steps:
	 * - creating NetBasedCosts based on the network
	 * - building and solving the VRP using jsprit for the carriers based on the selected CarrierSelectionForSolution
	 * - take the (best) solution, route and add it as {@link CarrierPlan} to the {@link Carrier}.
	 * <p>
	 *
	 * @param scenario             the scenario
	 * @param carriersSolutionType the type of which carriers should be solved
	 */
	public static void runJsprit(Scenario scenario, CarrierSelectionForSolution carriersSolutionType) throws ExecutionException, InterruptedException {

		Carriers carriers = getCarriers(scenario);

		HashMap<Id<Carrier>, Integer> carrierActivityCounterMap = new HashMap<>();

		// Fill carrierActivityCounterMap -> basis for sorting the carriers by number of activities before solving in parallel
		// This also selects the carriers for which a new solution should be created
		for (Carrier carrier : carriers.getCarriers().values()) {
			switch (carriersSolutionType) {
				case solveForAllCarriersAndOverrideExistingPlans -> clearCarrierPlans(carrier);
				case solveOnlyForCarrierWithoutPlans -> {
					if (!carrier.getPlans().isEmpty()) {
						continue;
					}
				}
				case solveForAllCarriersAndAddPlans -> carrier.setSelectedPlan(null); // Keep existing plan(s), but make them not selected.
				default -> throw new IllegalStateException("Unexpected value: " + carriersSolutionType);
			}
			carrierActivityCounterMap.put(carrier.getId(), carrierActivityCounterMap.getOrDefault(carrier.getId(), 0) + carrier.getServices().size());
			carrierActivityCounterMap.put(carrier.getId(), carrierActivityCounterMap.getOrDefault(carrier.getId(), 0) + 2 * carrier.getShipments().size());
		}

		if (carrierActivityCounterMap.isEmpty()) {
			log.warn("No carriers with VRP solution needed. Will not run jsprit.");
			return;
		}
		String analysisOutputFolder = scenario.getConfig().controller().getOutputDirectory() + "/analysis/freight";
		new CarriersAnalysis(getCarriers(scenario), analysisOutputFolder).runCarrierAnalysis(
			CarriersAnalysis.CarrierAnalysisType.carriersStats_unsolvedVRP);
		final Path path = Path.of(analysisOutputFolder);
		Path jspritAnalysisPerCarrierCSVPath = path.resolve("VRP_Solution_Stats_perCarrier.csv");
		Path aggregatedJspritAnalysisCSVPath = path.resolve("VRP_Solution_Stats.csv");

		if (!Files.exists(jspritAnalysisPerCarrierCSVPath))
			initJspritAnalysisPerCarrierCsv(jspritAnalysisPerCarrierCSVPath);
		else
			log.warn("Jsprit analysis per carrier CSV file already exists at {}. Will append results to this file. If you want to start with a new file, please delete or move the existing file.", jspritAnalysisPerCarrierCSVPath);
		// necessary to create FreightCarriersConfigGroup before submitting to ThreadPoolExecutor
		FreightCarriersConfigGroup freightConfigGroup = ConfigUtils.addOrGetModule(scenario.getConfig(), FreightCarriersConfigGroup.class);

		// Create the NetBasedCosts based on the network and the vehicle types
		//Consider tolls if a RoadPricingScheme is available in the scenario.
		RoadPricingScheme roadPricingScheme = null;
		try {
			roadPricingScheme = RoadPricingUtils.getRoadPricingScheme(scenario);
		} catch (Exception e) {
			log.debug("Was not able to get a RoadPricingScheme from scenario. Tolls cannot be considered.", e);
		}

		NetworkBasedTransportCosts.Builder netBasedCostsBuilder = NetworkBasedTransportCosts.Builder.newInstance(scenario.getNetwork(), getOrAddCarrierVehicleTypes(scenario).getVehicleTypes().values())
			.setRoadPricingScheme(roadPricingScheme);

		if (scenario.getNetwork() instanceof TimeDependentNetwork timeDependentNetwork && !timeDependentNetwork.getNetworkChangeEvents().isEmpty()) {
			netBasedCostsBuilder.setTimeSliceWidth(freightConfigGroup.getTravelTimeSliceWidth());
		}

		final NetworkBasedTransportCosts netBasedCosts = netBasedCostsBuilder.build();

		//Check if the inputs of the carrier(s) are consistent before starting the planning
		CarrierConsistencyCheckers.checkBeforePlanning(carriers, Level.ERROR);

		AtomicInteger startedVRPCounter = new AtomicInteger(0);
		AtomicInteger finishedVRPCounter = new AtomicInteger(0);

		int nThreads = Runtime.getRuntime().availableProcessors();
		log.info("#### Starting VRP solving with Jsprit for {} carriers in parallel with {} threads. ####", carrierActivityCounterMap.size(), nThreads);

		BestJspritSolutionCollector bestJspritSolutionCollector = new BestJspritSolutionCollector();
		List<Future<?>> futures;
		try (ThreadPoolExecutor executor = new JspritThreadPoolExecutor(new PriorityBlockingQueue<>(), nThreads)) {
			futures = new ArrayList<>();
			List<Map.Entry<Id<Carrier>, Integer>> sorted = carrierActivityCounterMap.entrySet().stream()
				.sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
				.toList();

			for (Map.Entry<Id<Carrier>, Integer> entry : sorted) {
				JspritCarrierTask task = new JspritCarrierTask(entry.getValue(), carriers.getCarriers().get(entry.getKey()), scenario, netBasedCosts,
					startedVRPCounter, finishedVRPCounter, carriers.getCarriers().size(), jspritAnalysisPerCarrierCSVPath, bestJspritSolutionCollector);
				log.info("Adding task for carrier {} with priority {}", entry.getKey(), entry.getValue());
				futures.add(executor.submit(task));
			}
		}

		for (Future<?> future : futures) {
			future.get();
		}
		writeCarriers(carriers, scenario.getConfig().controller().getOutputDirectory() + "/jsprit_output_carriers.xml.gz");
		writeAggregatedResultsForAllRunVRPs(carriers, aggregatedJspritAnalysisCSVPath, bestJspritSolutionCollector.snapshot());
		// checks the consistency of the carriers after planning. This is especially important, because we want to check if there are unplanned jobs after the VRP solution and if the selected plans are consistent with the carrier's jobs.
		CarrierConsistencyCheckers.checkAfterResults(carriers, Level.INFO);
		log.info("#### Finished VRP solving with Jsprit for all {} carriers. ####", carrierActivityCounterMap.size());
	}

	/**
	 * Writes the aggregated results for all run VRPs to a csv file and creates a related graphic.
	 *
	 * @param carriers 					 the carriers
	 * @param aggregatedJspritAnalysisCSVPath path of the output csv file
	 * @param bestJspritSolutionCollector    the selected series of all solved VRPs
	 */
	public static void writeAggregatedResultsForAllRunVRPs(Carriers carriers, Path aggregatedJspritAnalysisCSVPath,
														   Map<Id<Carrier>, NavigableMap<Integer, VehicleRoutingProblemSolution>> bestJspritSolutionCollector) {
		JspritIterationHistogram histogram = new JspritIterationHistogram(carriers, bestJspritSolutionCollector, "VRP aggregated statistics");

		// If the file already exists, we assume that this is a VRP solving loop and that the file should be extended. In this case, we read the existing file to get the number of iterations before and adjust the iteration numbers accordingly.
		// An example is the generation of the small-scale commercial traffic demand. Here we have a loop of solving the VRPs again if not all jobs have been assigned. In this case, we want to have one aggregated jsprit analysis CSV file that contains the results of all iterations of the loop and not one file per iteration of the loop.
		NavigableMap<Integer, Double> sumSelectedCostBefore = new TreeMap<>();
		NavigableMap<Integer, Integer> runCarrierCountBefore = new TreeMap<>();
		if (Files.exists(aggregatedJspritAnalysisCSVPath)) {
			log.warn(
				"Aggregated jsprit analysis CSV already exists at {}. The file will be extended and the number of iterations will adjusted, because we assume that this is a VRP solving loop.",
				aggregatedJspritAnalysisCSVPath);
			try (BufferedReader reader = IOUtils.getBufferedReader(aggregatedJspritAnalysisCSVPath.toString())) {
				CSVParser parse = CSVFormat.Builder.create(CSVFormat.DEFAULT).setDelimiter('\t').setHeader()
					.setSkipHeaderRecord(true).get().parse(reader);
				for (CSVRecord record : parse) {
					int iter = Integer.parseInt(record.get("jsprit_iteration"));
					int runCarrier = Integer.parseInt(record.get("runCarrier"));
					double sumJspritScores = Double.parseDouble(record.get("sumJspritScores"));

					sumSelectedCostBefore.put(iter, sumJspritScores);
					runCarrierCountBefore.put(iter, runCarrier);
				}
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}

		histogram.writeAggregatedCsv(aggregatedJspritAnalysisCSVPath, sumSelectedCostBefore, delimiter);
		histogram.writeGraphic(aggregatedJspritAnalysisCSVPath, sumSelectedCostBefore, runCarrierCountBefore);
	}


	/**
	 * Initializes the jsprit analysis CSV per carrier by creating the file and writing the header.
	 * The results per carrier will be appended after a VRP run has finished (see {@link CarriersUtils.JspritCarrierTask#writeAnalyzerResultsToCsv(Carrier, JspritStrategyAnalyzer)}).
	 *
	 * @param jspritAnalysisPerCarrierCSVPath the path to the CSV file
	 */

	private static void initJspritAnalysisPerCarrierCsv(Path jspritAnalysisPerCarrierCSVPath) {
		try {
			Files.createDirectories(jspritAnalysisPerCarrierCSVPath.getParent());

			try (BufferedWriter writer = IOUtils.getBufferedWriter(jspritAnalysisPerCarrierCSVPath.toString())) {

				// write header
				writer.write(String.join(delimiter,"carrierId",
					"jsprit_iteration",
					"currentBestSolutionCost",
					"currentBestSolutionNumberOfVehicles",
					"costsOfThisSolution",
					"strategyOfThisIteration",
					"iterationComputationTimeInSeconds",
					"numberOfRoutesOfThisIterationSolution",
					"removedJobsWhileRuin",
					"routesAfterRuin"));

				writer.newLine();
			}
		} catch (IOException e) {
			log.error("Could not initialize jsprit analysis CSV at {}", jspritAnalysisPerCarrierCSVPath, e);
			throw new RuntimeException("Cannot initialize jsprit analysis CSV", e);
		}
	}

	/**
	 * Checks if the selected plan handles all jobs of a carrier.
	 * The check is done only by counting the number of activities in the selected plan and comparing them with the number of services or shipments of the carrier.
	 * <p
	 * IMO (kmt, jun'25) this method does something very similar to {@link CarrierConsistencyCheckers#checkAfterResults(Carriers, Level)}.
	 * As @rewertvsp stated it has a slightly different focus, because it checks only one specific carrier.
	 * Nevertheless, IMO it should be decided, where to locate the method (to avoid some duplications ->
	 * i) Here and call from the {@link CarrierConsistencyCheckers#checkAfterResults(Carriers, Level)} or
	 * ii) move it as public method into {@link CarrierConsistencyCheckers}.
	 *
	 * @param carrier the carrier
	 */
	public static boolean allJobsHandledBySelectedPlan(Carrier carrier) {
		if (carrier.getSelectedPlan() == null) {
			log.warn("Carrier {}: No selected plan available!", carrier.getId());
			return false;
		}
		int plannedJobs;
		int handledJobs;
		if (!carrier.getServices().isEmpty()) {
			plannedJobs = carrier.getServices().size();
			handledJobs = carrier.getSelectedPlan().getScheduledTours().stream().mapToInt(
				tour -> (int) tour.getTour().getTourElements().stream().filter(element -> element instanceof Tour.ServiceActivity).count()).sum();
		} else {
			plannedJobs = carrier.getShipments().size();
			handledJobs = carrier.getSelectedPlan().getScheduledTours().stream().mapToInt(
				tour -> (int) tour.getTour().getTourElements().stream().filter(
					element -> element instanceof Tour.ShipmentBasedActivity).count()).sum();
			handledJobs = handledJobs / 2; // Shipment has two activities
		}
		if (plannedJobs != handledJobs) {
			log.warn("Carrier {}: {} of {} jobs were not handled!", carrier.getId(), plannedJobs - handledJobs, plannedJobs);
			return false;
		} else {
			return true;
		}
	}

	/**
	 * Adds a roadPricing scheme (RoadPricingSchemeUsingTollFactor) to the scenario that adds a toll for all vehicles on a link that are not networkMode on this link.
	 * This is needed to ensure that VRP solutions consider the network modes defined on links.
	 *
	 * @param scenario scenario to which the roadPricing scheme is added
	 */
	public static void addRoadPricingForVRPToEnsureSolutionsBasedOnNetworkModes(Scenario scenario) {

		Map<Id<Carrier>, Carrier> carriers = CarriersUtils.getCarriers(scenario).getCarriers();
		Map<Id<Vehicle>, CarrierVehicle> carrierVehicles = carriers.values().stream()
			.flatMap(carrier -> carrier.getCarrierCapabilities().getCarrierVehicles().values().stream())
			.collect(Collectors.toMap(CarrierVehicle::getId, cv -> cv, (a, b) -> a, HashMap::new));

		RoadPricingSchemeImpl scheme = RoadPricingUtils.createRoadPricingSchemeImpl();
		List <String> usedModesByCarriers = carrierVehicles.values().stream()
			.map(cv -> cv.getType().getNetworkMode())
			.distinct()
			.toList();

		RoadPricingUtils.setName(scheme, "PricingForVRP");
		RoadPricingUtils.setType(scheme, RoadPricingScheme.TOLL_TYPE_LINK);
		RoadPricingUtils.setDescription(scheme, "Adds a toll for all vehicles on a link that are not networkMode on this link.");
		for (Link link : scenario.getNetwork().getLinks().values()) {
			for (String mode : usedModesByCarriers) {
				if (!link.getAllowedModes().contains(mode)) {
					RoadPricingUtils.addLink(scheme, link.getId());
				}
			}
		}

		RoadPricingUtils.createAndAddGeneralCost(scheme,
			Time.parseTime("00:00:00"),
			Time.parseTime("72:00:00"),
			1000); // high value to ensure that by solving a VRP a vehicle which is tolled avoids tolled links (e.g. forbidden zones or restrictions for specific trucks

		TollFactor tollFactor =
			(personId, vehicleId, linkId, time) -> {
				if (!scheme.getTolledLinkIds().contains(linkId))
					return 0;
				var veh = carrierVehicles.get(vehicleId);
				if (veh == null) {
					return 0;
				}
				var vehType = veh.getType();
				Link link = scenario.getNetwork().getLinks().get(linkId);
				if (!link.getAllowedModes().contains(vehType.getNetworkMode())) {
					return 1;
				} else {
					return 0;
				} // no toll for allowed vehicles
			};
		RoadPricingUtils.addRoadPricingScheme(scenario, new RoadPricingSchemeUsingTollFactor(scheme, tollFactor));
	}

	/**
	 * Creates a list of carriers with unhandled jobs.
	 * <p></p>
	 * IMO (kmt, jun'25) this method does something very similar to {@link CarrierConsistencyCheckers#checkAfterResults(Carriers, Level)}.
	 * As @rewertvsp stated it has a slightly different focus, because it returns a list of carriers with unhandled jobs instead of a boolean.
	 * Nevertheless, IMO it should be decided, where to locate the method (to avoid some duplications) ->
	 * i) Here and call from the {@link CarrierConsistencyCheckers#checkAfterResults(Carriers, Level)} or
	 * ii) move it as public method into {@link CarrierConsistencyCheckers}.
	 *
	 * @param carriers the carriers
	 * @return list of carriers with unhandled jobs
	 */
	public static List<Carrier> createListOfCarrierWithUnhandledJobs(Carriers carriers) {
		List<Carrier> carriersWithUnhandledJobs = new LinkedList<>();
		for (Carrier carrier : carriers.getCarriers().values()) {
			if (!allJobsHandledBySelectedPlan(carrier))
				carriersWithUnhandledJobs.add(carrier);
		}
		return carriersWithUnhandledJobs;
	}

	/**
	 * Checks if a carrier has jobs (services or shipments).
	 *
	 * @param carrier the carrier
	 * @return true if a carrier has jobs (services or shipments)
	 */
	public static boolean hasJobs(Carrier carrier) {
		return !carrier.getServices().isEmpty() || !carrier.getShipments().isEmpty();
	}

	/**
	 * Creates a new {@link Carriers} container only with {@link CarrierShipment}s
	 * for creating a new VRP. As consequence of the transformation of
	 * {@link CarrierService}s to {@link CarrierShipment}s the solution of the VRP
	 * can have tours with vehicles returning to the depot and load for another tour
	 * instead of creating another vehicle with additional (fix) costs. <br/>
	 * The method is meant for multi-depot problems. Here, the original "services"
	 * input does not have an assignment of services to depots. The solution to the
	 * problem, however, does. So the assignment is taken from that solution, and
	 * each returned {@link Carrier} has that depot as pickup location in each
	 * shipment.
	 *
	 * @param carriers carriers with a Solution (result of solving the VRP).
	 * @return Carriers carriersWithShipments
	 */
	public static Carriers createShipmentVRPCarrierFromServiceVRPSolution(Carriers carriers) {
		Carriers carriersWithShipments = new Carriers();
		for (Carrier carrier : carriers.getCarriers().values()) {
			Carrier carrierWS = createCarrier(carrier.getId());
			if (!carrier.getShipments().isEmpty()) {
				copyShipments(carrierWS, carrier);
			}
			if (!carrier.getServices().isEmpty()) {
				createShipmentsFromServices(carrierWS, carrier);
			}
			carrierWS.setCarrierCapabilities(carrier.getCarrierCapabilities()); // vehicles and other carrierCapabilities
			carriersWithShipments.addCarrier(carrierWS);
		}
		return carriersWithShipments;
	}

	/**
	 * @deprecated -- please inline.  Reason: move syntax closer to how it is done in {@link ConfigUtils}.
	 */
	@Deprecated
	public static Carriers getOrCreateCarriers(Scenario scenario) {
		return addOrGetCarriers(scenario);
	}

	/**
	 * Will return the {@link Carriers} container of the scenario.
	 * If it does not exist, it will be created.
	 *
	 * @param scenario The scenario where the Carrier should be added.
	 * @return the Carriers container
	 */
	public static Carriers addOrGetCarriers(Scenario scenario) {
		Carriers carriers = (Carriers) scenario.getScenarioElement(CARRIERS);
		if (carriers == null) {
			carriers = new Carriers();
			scenario.addScenarioElement(CARRIERS, carriers);
		}
		return carriers;
	}

	public static Carriers getCarriers(Scenario scenario) {
		// I have separated getOrCreateCarriers and getCarriers, since when the controler is started, it is better to fail if the carriers are
		// not found. kai, oct'19
		if (scenario.getScenarioElement(CARRIERS) == null) {
			throw new RuntimeException("cannot retrieve carriers from scenario; typical ways to resolve that problem are to call " +
				"CarrierControlerUtils.getOrCreateCarriers(...) or CarrierControlerUtils.loadCarriersAccordingToFreightConfig(...) early enough\n");
		}
		return (Carriers) scenario.getScenarioElement(CARRIERS);
	}

	/**
	 * Will return the {@link CarrierVehicleTypes} container of the scenario.
	 * If it does not exist, it will be created.
	 *
	 * @param scenario The scenario where the CarrierVehicleTypes should be taken from or added.
	 * @return the CarrierVehicleTypes container
	 */
	public static CarrierVehicleTypes getOrAddCarrierVehicleTypes(Scenario scenario) {
		CarrierVehicleTypes types = (CarrierVehicleTypes) scenario.getScenarioElement(CARRIER_VEHICLE_TYPES);
		if (types == null) {
			types = new CarrierVehicleTypes();
			scenario.addScenarioElement(CARRIER_VEHICLE_TYPES, types);
		}
		return types;
	}

	/**
	 * Will return the {@link CarrierVehicleTypes} container of the scenario.
	 * Please note, that this has changed in feb'25:
	 * If the container does not exist, it will throw an exception instead of creating it.
	 * For creating it, please use {@link #getOrAddCarrierVehicleTypes(Scenario)}.
	 *
	 * @param scenario The scenario where the CarrierVehicleTypes should be taken from .
	 * @return the (existing) CarrierVehicleTypes container
	 */
	public static CarrierVehicleTypes getCarrierVehicleTypes(Scenario scenario) {
		// I have separated getOrCreateCarriers and getCarriers, since when the controler is started, it is better to fail if the carriers are
		// not found. (Similar to getOrCreateCarriers and getCarriers.) kmt, feb'25
		if (scenario.getScenarioElement(CARRIER_VEHICLE_TYPES) == null) {
			throw new RuntimeException("cannot retrieve carrierVehicleTypes from scenario; typical ways to resolve that problem are to call " +
				"CarrierControlerUtils.getOrCreateCarriers(...) or CarrierControlerUtils.loadCarriersAccordingToFreightConfig(...) early enough\n");
		}
		return (CarrierVehicleTypes) scenario.getScenarioElement(CARRIER_VEHICLE_TYPES);
	}

	/**
	 * Use if carriers and carrierVehicleTypes are set by input file
	 *
	 * @param scenario the scenario
	 */
	public static void loadCarriersAccordingToFreightConfig(Scenario scenario) {
		FreightCarriersConfigGroup freightCarriersConfigGroup = ConfigUtils.addOrGetModule(scenario.getConfig(), FreightCarriersConfigGroup.class);

		//Load VehicleTypes

		String carriersVehicleTypesFile = freightCarriersConfigGroup.getCarriersVehicleTypesFile();
		if (carriersVehicleTypesFile == null ||carriersVehicleTypesFile.isEmpty()) {
			throw new IllegalArgumentException("CarriersVehicleTypes file path should not be null or empty");
		}
		new CarrierVehicleTypeReader(getOrAddCarrierVehicleTypes(scenario)).readURL(
			IOUtils.extendUrl(scenario.getConfig().getContext(), carriersVehicleTypesFile));

		//Load Carriers
		String carriersFile = freightCarriersConfigGroup.getCarriersFile();
		if (carriersFile == null ||carriersFile.isEmpty()) {
			throw new IllegalArgumentException("Carriers file path should not be null or empty");
		}
		// also registers with scenario
		new CarrierPlanXmlReader(addOrGetCarriers(scenario), getOrAddCarrierVehicleTypes(scenario)).readURL(
			IOUtils.extendUrl(scenario.getConfig().getContext(), carriersFile));
	}

	/**
	 * Copy all shipments from the existing carrier to the new carrier with
	 * shipments.
	 *
	 * @param carrierWS the "new" carrier with Shipments
	 * @param carrier   the already existing carrier
	 */
	private static void copyShipments(Carrier carrierWS, Carrier carrier) {
		for (CarrierShipment carrierShipment : carrier.getShipments().values()) {
			log.debug("Copy CarrierShipment: {}", carrierShipment.toString());
			addShipment(carrierWS, carrierShipment);
		}
	}

	/**
	 * Transform all services from the existing carrier to the new carrier with
	 * shipments. The location of the depot from which the "old" carrier starts the
	 * tour to the service is used as fromLocation for the new Shipment.
	 *
	 * @param carrierWS the "new" carrier with Shipments
	 * @param carrier   the already existing carrier
	 */
	private static void createShipmentsFromServices(Carrier carrierWS, Carrier carrier) {
		TreeMap<Id<CarrierService>, Id<Link>> depotServiceIsDeliveredFrom = new TreeMap<>();
		try {
			carrier.getSelectedPlan();
		} catch (Exception e) {
			throw new RuntimeException("Carrier " + carrier.getId() + " has NO selectedPlan. --> CanNOT create a new carrier from solution");
		}
		Collection<ScheduledTour> tours;
		try {
			tours = carrier.getSelectedPlan().getScheduledTours();
		} catch (Exception e) {
			throw new RuntimeException("Carrier " + carrier.getId() + " has NO ScheduledTours. --> CanNOT create a new carrier from solution");
		}
		for (ScheduledTour tour : tours) {
			Id<Link> depotForTour = tour.getVehicle().getLinkId();
			for (Tour.TourElement te : tour.getTour().getTourElements()) {
				if (te instanceof Tour.ServiceActivity act) {
					depotServiceIsDeliveredFrom.put(act.getService().getId(), depotForTour);
				}
			}
		}
		for (CarrierService carrierService : carrier.getServices().values()) {
			log.debug("Converting CarrierService to CarrierShipment: {}", carrierService.getId());
			CarrierShipment carrierShipment = CarrierShipment.Builder
				.newInstance(Id.create(carrierService.getId().toString(), CarrierShipment.class),
					depotServiceIsDeliveredFrom.get(carrierService.getId()), carrierService.getServiceLinkId(),
					carrierService.getCapacityDemand())
				.setDeliveryDuration(carrierService.getServiceDuration())
				// .setPickupServiceTime(pickupServiceTime) //Not set yet, because in service we
				// have now time for that. Maybe change it later, kmt sep18
				.setDeliveryStartingTimeWindow(carrierService.getServiceStartingTimeWindow())
				// Limited to end of delivery timeWindow (pickup later than the latest delivery is not useful).
				.setPickupStartingTimeWindow(TimeWindow.newInstance(0.0, carrierService.getServiceStartingTimeWindow().getEnd()))
				.build();
			addShipment(carrierWS, carrierShipment);
		}
	}

	/**
	 * Adds a skill to the vehicle's {@link VehicleType}.
	 *
	 * @param vehicleType the vehicle type to change;
	 * @param skill       the skill.
	 */
	public static void addSkill(VehicleType vehicleType, String skill) {
		addSkill(vehicleType.getAttributes(), skill);
	}

	/**
	 * Checks if a given skill is available in the given attributes.
	 *
	 * @param type  the {@link VehicleType};
	 * @param skill the free-form type skill.
	 * @return <code>true</code> if the skill is in the skill set; or
	 * <code>false</code> if the skill is not in the skill set, or there is
	 * no skill set available/set.
	 */
	public static boolean hasSkill(VehicleType type, String skill) {
		return hasSkill(type.getAttributes(), skill);
	}

	/**
	 * Sets the given skills as an attribute. If prior skills were set, they will be
	 * overwritten.
	 *
	 * @param type   for which skills are set;
	 * @param skills that are converted to an attribute.
	 */
	public static void setSkills(VehicleType type, Set<String> skills) {
		setSkills(type.getAttributes(), skills);
	}

	/**
	 * Get all the skills in the argument's {@link Attributes}. You should not try
	 * and modify the returned list. If you want to add a skill, use the method
	 * {@link #addSkill(VehicleType, String)}.
	 *
	 * @param type for which skills are sought;
	 * @return an unmodifiable {@link List} of the skills.
	 */
	public static List<String> getSkills(VehicleType type) {
		return Collections.unmodifiableList(convertSkillsAttributeToList(type.getAttributes()));
	}

	/**
	 * Adds a skill to the {@link Shipment}.
	 *
	 * @param shipment the vehicle type to change;
	 * @param skill    the skill.
	 */
	public static void addSkill(CarrierShipment shipment, String skill) {
		addSkill(shipment.getAttributes(), skill);
	}

	/**
	 * Checks if a given skill is available in the given attributes.
	 *
	 * @param shipment the {@link CarrierShipment};
	 * @param skill    the free-form type skill.
	 * @return <code>true</code> if the skill is in the skill set; or
	 * <code>false</code> if the skill is not in the skill set, or there is
	 * no skill set available/set.
	 */
	public static boolean hasSkill(CarrierShipment shipment, String skill) {
		return hasSkill(shipment.getAttributes(), skill);
	}

	/**
	 * Sets the given skills as an attribute. If prior skills were set, they will be
	 * overwritten.
	 *
	 * @param shipment for which skills are set;
	 * @param skills   that are converted to an attribute.
	 */
	public static void setSkills(CarrierShipment shipment, Set<String> skills) {
		setSkills(shipment.getAttributes(), skills);
	}

	/**
	 * Get all the skills in the argument's {@link Attributes}. You should not try
	 * and modify the returned list. If you want to add a skill, use the method
	 * {@link #addSkill(CarrierShipment, String)}.
	 *
	 * @param shipment for which skills are sought;
	 * @return an unmodifiable {@link List} of the skills.
	 */
	public static List<String> getSkills(CarrierShipment shipment) {
		return Collections.unmodifiableList(convertSkillsAttributeToList(shipment.getAttributes()));
	}

	/**
	 * Adds a skill to the {@link CarrierService}.
	 *
	 * @param service the vehicle type to change;
	 * @param skill   the skill.
	 */
	public static void addSkill(CarrierService service, String skill) {
		addSkill(service.getAttributes(), skill);
	}

	/**
	 * Checks if a given skill is available in the given attributes.
	 *
	 * @param service the {@link CarrierService};
	 * @param skill   the free-form type skill.
	 * @return <code>true</code> if the skill is in the skill set; or
	 * <code>false</code> if the skill is not in the skill set, or there is
	 * no skill set available/set.
	 */
	public static boolean hasSkill(CarrierService service, String skill) {
		return hasSkill(service.getAttributes(), skill);
	}

	/**
	 * Sets the given skills as an attribute. If prior skills were set, they will be
	 * overwritten.
	 *
	 * @param service for which skills are set;
	 * @param skills  that are converted to an attribute.
	 */
	public static void setSkills(CarrierService service, Set<String> skills) {
		setSkills(service.getAttributes(), skills);
	}

	/**
	 * Get all the skills in the argument's {@link Attributes}. You should not try
	 * and modify the returned list. If you want to add a skill, use the method
	 * {@link #addSkill(CarrierService, String)}.
	 *
	 * @param service for which skills are sought;
	 * @return an unmodifiable {@link List} of the skills.
	 */
	public static List<String> getSkills(CarrierService service) {
		return Collections.unmodifiableList(convertSkillsAttributeToList(service.getAttributes()));
	}

	/**
	 * A general method to add a skill to any {@link Attributes} object.
	 *
	 * @param attributes where skill is added, if it doesn't already exist;
	 * @param skill      to be added.
	 */
	private static void addSkill(Attributes attributes, String skill) {
		List<String> skills = convertSkillsAttributeToList(attributes);
		if (!skills.contains(skill)) {
			String skillString;
			if (skills.isEmpty()) {
				skillString = skill;
			} else {
				skillString = attributes.getAttribute(ATTR_SKILLS) + "," + skill;
			}
			attributes.putAttribute(ATTR_SKILLS, skillString);
		}
	}

	/**
	 * Checks if a given skill is available in the given attributes.
	 *
	 * @param attributes the {@link Attributes} container to check for the skill;
	 * @param skill      the free-form type skill.
	 * @return <code>true</code> if the skill is in the skill set; or
	 * <code>false</code> if the skill is not in the skill set, or there is
	 * no skill set available/set.
	 */
	private static boolean hasSkill(Attributes attributes, String skill) {
		if (attributes.getAttribute(ATTR_SKILLS) == null) {
			return false;
		}
		List<String> skills = convertSkillsAttributeToList(attributes);
		return skills.contains(skill);
	}

	/**
	 * Converts the 'skills' attribute to a list of strings.
	 *
	 * @param attributes the {@link Attributes} container that is checked for the
	 *                   skill(s) to be converted.
	 * @return the {@link List} of skills, possibly empty, as parsed from the
	 * attribute.
	 */
	private static List<String> convertSkillsAttributeToList(Attributes attributes) {
		if (attributes.getAttribute(ATTR_SKILLS) == null) {
			return new ArrayList<>();
		} else {
			return Arrays.asList(Objects.requireNonNull(attributes.getAttribute(ATTR_SKILLS)).toString().split(","));
		}
	}

	private static void setSkills(Attributes attributes, Set<String> skills) {
		if (!skills.isEmpty()) {
			Iterator<String> skillIterator = skills.iterator();
			StringBuilder skillString = new StringBuilder(skillIterator.next());
			while (skillIterator.hasNext()) {
				skillString.append(",");
				skillString.append(skillIterator.next());
			}
			attributes.putAttribute(ATTR_SKILLS, skillString.toString());
		}
	}

	public static Vehicle getVehicle(Plan plan) {
		return (Vehicle) plan.getAttributes().getAttribute(CARRIER_VEHICLE);
	}

	public static void putVehicle(Plan plan, Vehicle vehicle) {
		plan.getAttributes().putAttribute(CARRIER_VEHICLE, vehicle);
	}

	public static void setJspritScore(CarrierPlan plan, Double jspritScore) {
		plan.getAttributes().putAttribute(ATTR_JSPRIT_SCORE, jspritScore);
	}

	public static Double getJspritScore(CarrierPlan plan) {
		return (Double) plan.getAttributes().getAttribute(ATTR_JSPRIT_SCORE);
	}

	/**
	 * Gets the jsprit computation time from the carrier's attributes in seconds.
	 *
	 * @return computation time for solving and routing of the VRP in seconds
	 */
	public static double getJspritComputationTime(Carrier carrier) {
		try {
			return (double) carrier.getAttributes().getAttribute(ATTR_JSPRIT_Time);
		} catch (Exception e) {
			log.error("Requested attribute jspritComputationTime does not exists for carrier {}. Will return {}.", carrier.getId(),
				Integer.MIN_VALUE);
			return Integer.MIN_VALUE;
		}
	}

	/**
	 * Sets the jsprit computation time as an attribute of the carrier in seconds.
	 *
	 * @param carrier       this carrier
	 * @param timeInSeconds timeInSeconds in seconds
	 */
	public static void setJspritComputationTime(Carrier carrier, double timeInSeconds) {
		carrier.getAttributes().putAttribute(ATTR_JSPRIT_Time, timeInSeconds);
	}

	/**
	 * Writes the carriers to a file.
	 *
	 * @param carriers the carriers
	 * @param file     the file should contain the location of the file and the name of the file (e.g. /path/to/carriers.xml)
	 */
	public static void writeCarriers(Carriers carriers, String file) {
		new CarrierPlanWriter(carriers).write(file);
		log.info("Carriers file written to: {}", file);
	}

	public static void writeCarrierVehicleTypes(CarrierVehicleTypes vehicleTypes, String file) {
		new CarrierVehicleTypeWriter(vehicleTypes).write(file);
		log.info("CarrierVehicleTypes file written to: {}", file);
	}

	/**
	 * Writes the carriers to a file.
	 *
	 * @param carriers   the carriers
	 * @param pathFolder the path to the folder where the file should be written
	 * @param filename   the name of the file including the file extension
	 * @param prefix     the prefix of the filename being added before the filename delimited by a dot
	 */
	public static void writeCarriers(Carriers carriers, String pathFolder, String filename, String prefix) {
		String pathFile;
		if (prefix == null) {
			pathFile = pathFolder + "/" + filename;
		} else {
			pathFile = pathFolder + "/" + prefix + "." + filename;
		}
		writeCarriers(carriers, pathFile);
	}

	/**
	 * Writes the carriers to a file.
	 *
	 * @param scenario 	the scenario
	 * @param filename   the name of the file including the file extension
	 */
	public static void writeCarriers(Scenario scenario, String filename) {
		String pathFile;
		String outputPath = scenario.getConfig().controller().getOutputDirectory();
		if (scenario.getConfig().controller().getRunId() == null) {
			pathFile = outputPath + "/" + filename;
		} else {
			pathFile = outputPath + "/" + scenario.getConfig().controller().getRunId() + "." + filename;
		}
		writeCarriers(getCarriers(scenario), pathFile);
	}

	/**
	 * Writes the carrierVehicleTypes to a file.
	 *
	 * @param scenario 	the scenario
	 * @param filename   the name of the file including the file extension
	 */
	public static void writeCarrierVehicleTypes(Scenario scenario, String filename) {
		String pathFile;
		String outputPath = scenario.getConfig().controller().getOutputDirectory();
		if (scenario.getConfig().controller().getRunId() == null) {
			pathFile = outputPath + "/" + filename;
		} else {
			pathFile = outputPath + "/" + scenario.getConfig().controller().getRunId() + "." + filename;
		}
		writeCarrierVehicleTypes(getCarrierVehicleTypes(scenario), pathFile);
	}

	/**
	 * Snapshot collector for the best jsprit solutions found during the VRP solving per carrier.
	 */
	static final class BestJspritSolutionCollector {
		private final ConcurrentMap<Id<Carrier>, NavigableMap<Integer, VehicleRoutingProblemSolution>> map = new ConcurrentHashMap<>();

		void put(Id<Carrier> carrierId, NavigableMap<Integer, VehicleRoutingProblemSolution> series) {
			map.put(carrierId, new TreeMap<>(series));
		}

		ConcurrentMap<Id<Carrier>, NavigableMap<Integer, VehicleRoutingProblemSolution>> snapshot() {
			return map;
		}
	}

	static class JspritCarrierTask implements Runnable {
		private final int priority;
		private final Carrier carrier;
		private final Scenario scenario;
		private final NetworkBasedTransportCosts netBasedCosts;
		private final AtomicInteger startedVRPCounter;
		private final AtomicInteger finishedVRPCounter;
		private final int taskCount;
		private final Path iterationAnalysisPerCarrierPath;
		private final BestJspritSolutionCollector bestJspritSolutionCollector;

		public JspritCarrierTask(int priority, Carrier carrier, Scenario scenario, NetworkBasedTransportCosts netBasedCosts,
								 AtomicInteger startedVRPCounter, AtomicInteger finishedVRPCounter, int taskCount, Path iterationAnalysisPerCarrierPath,
								 BestJspritSolutionCollector bestJspritSolutionCollector) {
			this.priority = priority;
			this.carrier = carrier;
			this.scenario = scenario;
			this.netBasedCosts = netBasedCosts;
			this.startedVRPCounter = startedVRPCounter;
			this.finishedVRPCounter = finishedVRPCounter;
			this.taskCount = taskCount;
			this.iterationAnalysisPerCarrierPath = iterationAnalysisPerCarrierPath;
			this.bestJspritSolutionCollector = bestJspritSolutionCollector;
		}

		public int getPriority() {
			return priority;
		}

		@Override
		public void run() {
			FreightCarriersConfigGroup freightCarriersConfigGroup = ConfigUtils.addOrGetModule(scenario.getConfig(),
				FreightCarriersConfigGroup.class);

			double start = System.currentTimeMillis();
			if (!carrier.getServices().isEmpty())
				log.info("Start tour planning for {} which has {} services", carrier.getId(), carrier.getServices().size());
			else if (!carrier.getShipments().isEmpty())
				log.info("Start tour planning for {} which has {} shipments", carrier.getId(), carrier.getShipments().size());

			startedVRPCounter.incrementAndGet();
			log.info("started VRP solving for carrier number {} out of {} carriers. Thread id: {}. Priority: {}", startedVRPCounter.get(), taskCount,
				Thread.currentThread().threadId(), this.priority);

			VehicleRoutingProblem problem = MatsimJspritFactory.createRoutingProblemBuilder(carrier, scenario.getNetwork())
				.setRoutingCost(netBasedCosts).build();
			VehicleRoutingAlgorithm algorithm = MatsimJspritFactory.loadOrCreateVehicleRoutingAlgorithm(scenario, freightCarriersConfigGroup,
				netBasedCosts, problem);

			algorithm.getAlgorithmListeners().addListener(new StopWatch(), VehicleRoutingAlgorithmListeners.Priority.HIGH);
			JspritStrategyAnalyzer iterationsAnalyzer = new JspritStrategyAnalyzer();
			algorithm.getAlgorithmListeners().addListener(iterationsAnalyzer, VehicleRoutingAlgorithmListeners.Priority.HIGH);
			algorithm.getSearchStrategyManager().addSearchStrategyModuleListener(iterationsAnalyzer);
			int jspritIterations = getJspritIterations(carrier);
			try {
				if (jspritIterations > 0) {
					algorithm.setMaxIterations(jspritIterations);
				} else {
					throw new InvalidAttributeValueException(
						"Carrier has invalid number of jsprit iterations. They must be positive! Carrier id: "
							+ carrier.getId().toString());
				}
			} catch (Exception e) {
				throw new RuntimeException(e);
			}

			VehicleRoutingProblemSolution solution = Solutions.bestOf(algorithm.searchSolutions());

			log.info("tour planning for carrier {} took {} seconds.", carrier.getId(), (System.currentTimeMillis() - start) / 1000);

			CarrierPlan newPlan = MatsimJspritFactory.createPlan(solution);
			// yy In principle, the carrier should know the vehicle types that it can deploy.
			writeAnalyzerResultsToCsv(carrier, iterationsAnalyzer);

			log.info("routing plan for carrier {}", carrier.getId());
			NetworkRouter.routePlan(newPlan, netBasedCosts);
			double timeForPlanningAndRouting = (System.currentTimeMillis() - start) / 1000;
			int finishedCarrierCount = finishedVRPCounter.incrementAndGet();
			log.info("routing for carrier {} finished. Tour planning plus routing took {} seconds. Finished carriers: {} out of {}. Thread id: {}", carrier.getId(),
				timeForPlanningAndRouting, finishedCarrierCount, taskCount, Thread.currentThread().threadId());

			carrier.addPlan(newPlan);
			setJspritComputationTime(carrier, timeForPlanningAndRouting);
			if (!allJobsHandledBySelectedPlan(carrier))
				log.warn("Not all jobs of carrier {} are handled by the selected plan.", carrier.getId());
		}

		/**
		 * Writes the jsprit strategy analyzer results to a CSV file.
		 *
		 * @param carrier  the carrier
		 * @param analyzer the jsprit strategy analyzer
		 */
		private void writeAnalyzerResultsToCsv(Carrier carrier, JspritStrategyAnalyzer analyzer) {
			synchronized (CSV_LOCK_FOR_WRITING_OUTPUT_PER_CARRIER) {

				// if we have an existing file, we check if the carrier already has entries in the file. If yes, we remove the old entries and add the new ones (with the same iteration numbers but updated costs and strategies) at the end of the file. If no, we just add the new entries at the end of the file.
				Path tempPath = iterationAnalysisPerCarrierPath.resolveSibling(
					iterationAnalysisPerCarrierPath.getFileName().toString() + ".tmp");
				try (BufferedReader reader = IOUtils.getBufferedReader(iterationAnalysisPerCarrierPath.toString())) {
					CSVParser parser = CSVFormat.Builder.create(CSVFormat.DEFAULT).setDelimiter(delimiter).setHeader()
						.setSkipHeaderRecord(true).get().parse(reader);
					String[] header = parser.getHeaderMap().entrySet().stream()
						.sorted(Map.Entry.comparingByValue())
						.map(Map.Entry::getKey)
						.toArray(String[]::new);
					try (BufferedWriter writer = IOUtils.getBufferedWriter(tempPath.toString())) {
						CSVPrinter printer = new CSVPrinter(writer,
							CSVFormat.Builder.create(CSVFormat.DEFAULT)
								.setDelimiter(delimiter)
								.setHeader(header).get());
						for (CSVRecord record : parser) {
							if (!record.get("carrierId").equals(carrier.getId().toString()))
								printer.printRecord(record);
						}

						LinkedHashMap<Integer, JspritStrategyAnalyzer.IterationResult> jspritResultsPerIteration = analyzer.getIterationSolutionCosts();
						NavigableMap<Integer, VehicleRoutingProblemSolution> foundNewBestSolutions = analyzer.getFoundNewBestSolutions();
						bestJspritSolutionCollector.put(carrier.getId(), foundNewBestSolutions);

						for (var entry : jspritResultsPerIteration.entrySet()) {
							Integer jspritIteration = entry.getKey();
							double selectedStrategyCost = entry.getValue().costsOfThisIteration();
							String strategyOfThisIteration = entry.getValue().strategyId();
							double iterationComputationTimeInSeconds = entry.getValue().iterationComputationTimeInSeconds();
							var floor = foundNewBestSolutions.floorEntry(jspritIteration);
							double bestSoFar = (floor != null) ? floor.getValue().getCost() : Double.NaN;
							int bestSoFar_vehiclesUsed = (floor != null) ? floor.getValue().getRoutes().size() : 0;
							int numberOfRoutesOfThisIterationSolution = entry.getValue().numberOfRoutesOfThisIterationSolution();
							int removedJobsWhileRuin = entry.getValue().removedJobsWhileRuin();
							int routesAfterRuin = entry.getValue().routesAfterRuin();

							String timeStr = (iterationComputationTimeInSeconds >= 1) ? Time.writeTime(iterationComputationTimeInSeconds,
								Time.TIMEFORMAT_HHMMSS) : Time.writeTime(iterationComputationTimeInSeconds, Time.TIMEFORMAT_HHMMSSDOTSS);

							printer.printRecord(carrier.getId().toString(), jspritIteration, bestSoFar, bestSoFar_vehiclesUsed,
								selectedStrategyCost, strategyOfThisIteration, timeStr, numberOfRoutesOfThisIterationSolution,
								removedJobsWhileRuin, routesAfterRuin);
						}
						printer.flush();
					}

				} catch (IOException e) {
					throw new RuntimeException(e);
				}
				try {
					Files.move(tempPath, iterationAnalysisPerCarrierPath, StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ex) {
					log.error("Error replacing old CSV with new CSV for carrier {}", carrier.getId(), ex);
				}
			}
		}
	}
	// we need this class because otherwise there is a runtime error in the PriorityBlockingQueue
	// https://jvmaware.com/priority-queue-and-threadpool/
	private static class JspritThreadPoolExecutor extends ThreadPoolExecutor {
		public JspritThreadPoolExecutor(BlockingQueue<Runnable> workQueue, int nThreads) {
			super(nThreads, nThreads, 0, TimeUnit.SECONDS, workQueue);
		}

		@Override
		protected <T> RunnableFuture<T> newTaskFor(Runnable runnable, T value) {
			return new CustomFutureTask<>(runnable);
		}
	}

	private static class CustomFutureTask<T> extends FutureTask<T> implements Comparable<CustomFutureTask<T>> {
		private final JspritCarrierTask task;

		public CustomFutureTask(Runnable task) {
			super(task, null);
			this.task = (JspritCarrierTask) task;
		}

		@Override
		public int compareTo(CustomFutureTask that) {
			return that.task.getPriority() - this.task.getPriority();
		}
	}
}
