/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2023 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

package org.matsim.contrib.drt.optimizer.insertion.repeatedselective;

import com.opencsv.CSVWriter;
import org.apache.commons.math3.stat.descriptive.SummaryStatistics;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.drt.optimizer.VehicleEntry;
import org.matsim.contrib.drt.optimizer.insertion.*;
import org.matsim.contrib.drt.optimizer.insertion.selective.SingleInsertionDetourPathCalculator;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.stops.StopTimeCalculator;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.path.OneToManyPathSearch;
import org.matsim.contrib.zone.skims.AdaptiveTravelTimeMatrix;
import org.matsim.contrib.zone.skims.TravelTimeMatrix;
import org.matsim.core.controler.MatsimServices;
import org.matsim.core.mobsim.framework.events.MobsimBeforeCleanupEvent;
import org.matsim.core.mobsim.framework.listeners.MobsimBeforeCleanupListener;
import org.matsim.core.router.util.LeastCostPathCalculator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.matsim.contrib.drt.optimizer.insertion.InsertionCostCalculator.INFEASIBLE_SOLUTION_COST;
import static org.matsim.contrib.drt.optimizer.insertion.InsertionDetourTimeCalculator.DetourTimeInfo;

/**
 * @author steffenaxer
 */
final class RepeatedSelectiveInsertionSearch implements DrtInsertionSearch, MobsimBeforeCleanupListener {
	private final RepeatedSelectiveInsertionProvider insertionProvider;
	private final SingleInsertionDetourPathCalculator detourPathCalculator;
	private final InsertionDetourTimeCalculator detourTimeCalculator;
	private final InsertionCostCalculator insertionCostCalculator;
	private final MatsimServices matsimServices;
	private final String mode;
	private final AdaptiveTravelTimeMatrix adaptiveTravelTimeMatrix;
	private final RepeatedSelectiveInsertionSearchParams insertionSearchParams;
	private static final AtomicInteger instanceCounter = new AtomicInteger(0);
	private final int instanceId;
	private final ConcurrentSkipListSet<UpdateRecord> updateRecords = new ConcurrentSkipListSet<>(
		java.util.Comparator.<UpdateRecord, String>comparing(r -> r.fromNode().getId().toString())
			.thenComparing(r -> r.toNode().getId().toString())
			.thenComparingDouble(UpdateRecord::departureTime)
			.thenComparing(UpdateRecord::travelTime));

	public RepeatedSelectiveInsertionSearch(RepeatedSelectiveInsertionProvider insertionProvider,
											SingleInsertionDetourPathCalculator detourPathCalculator, InsertionCostCalculator insertionCostCalculator,
											DrtConfigGroup drtCfg, MatsimServices matsimServices, StopTimeCalculator stopTimeCalculator, AdaptiveTravelTimeMatrix adaptiveTravelTimeMatrix) {
		this.insertionSearchParams = (RepeatedSelectiveInsertionSearchParams) drtCfg.getDrtInsertionSearchParams();
		this.insertionProvider = insertionProvider;
		this.detourPathCalculator = detourPathCalculator;
		this.insertionCostCalculator = insertionCostCalculator;
		this.detourTimeCalculator = new InsertionDetourTimeCalculator(stopTimeCalculator, null);
		this.matsimServices = matsimServices;
		this.mode = drtCfg.getMode();
		this.adaptiveTravelTimeMatrix = adaptiveTravelTimeMatrix;
		this.instanceId = instanceCounter.incrementAndGet();
	}

	@Override
	public Optional<InsertionWithDetourData> findBestInsertion(DrtRequest drtRequest,
															   Collection<VehicleEntry> vehicleEntries) {
		List<InsertionWithDetourData> sortedInsertions = insertionProvider.getInsertions(drtRequest, vehicleEntries);
		if (sortedInsertions.isEmpty()) {
			return Optional.empty();
		}
		int retryInsertion = insertionSearchParams.getRetryInsertion();
		// the slot options only apply to requests with stop candidates; everything else is checked top down as before
		boolean slotOptions = drtRequest.getStopCandidates().isPresent()
			&& (insertionSearchParams.getSlotRoundRobin() > 0 || insertionSearchParams.getRefineVariants() > 0);
		if (!slotOptions) {
			return validateInsertionWithPathCalculation(sortedInsertions, drtRequest, retryInsertion);
		}
		return findBestInsertionOverSlots(sortedInsertions, drtRequest, retryInsertion);
	}

	Optional<InsertionWithDetourData> validateInsertionWithPathCalculation(List<InsertionWithDetourData> selectedInsertionList,
																		   DrtRequest drtRequest, int tryKBest) {
		int n = Math.min(selectedInsertionList.size(), tryKBest);
		for (int i = 0; i < n; i++) {
			var checked = check(selectedInsertionList.get(i), drtRequest);
			if (checked.cost() < INFEASIBLE_SOLUTION_COST) {
				return Optional.of(checked.insertion());
			}
		}
		return Optional.empty();
	}

	/**
	 * For a request with stop candidates: checks the insertions in the order given by the slot round robin (top down if
	 * it is off) until one is feasible, then checks up to {@code refineVariants} further variants of that slot and
	 * returns the one with the lowest real cost.
	 */
	private Optional<InsertionWithDetourData> findBestInsertionOverSlots(List<InsertionWithDetourData> sortedInsertions,
																		 DrtRequest drtRequest, int tryKBest) {
		List<SlotKey> slotKeys = slotKeys(sortedInsertions);
		Map<Integer, CheckedInsertion> checked = new LinkedHashMap<>();
		int chosen = -1;
		for (int position : SlotCheckOrder.forRequest(true, slotKeys, insertionSearchParams.getSlotRoundRobin(), tryKBest)) {
			CheckedInsertion result = check(sortedInsertions.get(position), drtRequest);
			checked.put(position, result);
			if (result.cost() < INFEASIBLE_SOLUTION_COST) {
				chosen = position;
				break;
			}
		}
		if (chosen < 0) {
			return Optional.empty();
		}
		CheckedInsertion best = checked.get(chosen);
		for (int position : SlotCheckOrder.sameSlotUnchecked(slotKeys, chosen, checked.keySet(), insertionSearchParams.getRefineVariants())) {
			CheckedInsertion candidate = check(sortedInsertions.get(position), drtRequest);
			checked.put(position, candidate);
			if (candidate.cost() < best.cost()) {
				best = candidate;
			}
		}
		return Optional.of(best.insertion());
	}

	/** The slot of each list position: equal keys are variants of the same slot. */
	private static List<SlotKey> slotKeys(List<InsertionWithDetourData> insertions) {
		return insertions.stream()
			.map(i -> new SlotKey(i.insertion.vehicleEntry.vehicle.getId(), i.insertion.pickup.index, i.insertion.dropoff.index))
			.toList();
	}

	private record SlotKey(Id<DvrpVehicle> vehicle, int pickupIndex, int dropoffIndex) {
	}

	private record CheckedInsertion(InsertionWithDetourData insertion, double cost) {
	}

	/** Checks an insertion with real paths and returns it with its real cost. */
	private CheckedInsertion check(InsertionWithDetourData selectedInsertion, DrtRequest drtRequest) {
		var insertion = selectedInsertion.insertion;
		var insertionDetourData = detourPathCalculator.calculatePaths(insertion.getRequest(), insertion);
		var insertionWithDetourData = new InsertionWithDetourData(insertion, insertionDetourData,
			detourTimeCalculator.calculateDetourTimeInfo(insertion, insertionDetourData, insertion.getRequest()));

		collectDifferences(selectedInsertion.detourTimeInfo, insertionWithDetourData.detourTimeInfo);

		double insertionCost = insertionCostCalculator.calculate(insertion.getRequest(), insertion,
			insertionWithDetourData.detourTimeInfo);

		// For each realized routing, we update the adaptiveTravelTimeMatrix
		// The idea is to get a passively updated travel time estimation, without additional routing costs
		storeUpdateRecords(drtRequest, adaptiveTravelTimeMatrix, insertionWithDetourData);
		return new CheckedInsertion(insertionWithDetourData, insertionCost);
	}

	private final Map<Integer, SummaryStatistics> pickupTimeLossStats = new LinkedHashMap<>();
	private final Map<Integer, SummaryStatistics> dropoffTimeLossStats = new LinkedHashMap<>();

	private void collectDifferences(DetourTimeInfo matrixTimeInfo, DetourTimeInfo networkTimeInfo) {
		addRelativeDiff(matrixTimeInfo.pickupDetourInfo.pickupTimeLoss, networkTimeInfo.pickupDetourInfo.pickupTimeLoss,
			networkTimeInfo.pickupDetourInfo.requestPickupTime, pickupTimeLossStats);
		addRelativeDiff(matrixTimeInfo.dropoffDetourInfo.dropoffTimeLoss,
			networkTimeInfo.dropoffDetourInfo.dropoffTimeLoss, networkTimeInfo.dropoffDetourInfo.requestDropoffTime,
			dropoffTimeLossStats);
	}

	private void storeUpdateRecords(DrtRequest request, AdaptiveTravelTimeMatrix updatableTravelTimeMatrix, InsertionWithDetourData insertionWithDetourData) {
		storeUpdateRecords(request, updatableTravelTimeMatrix, insertionWithDetourData.detourData.detourToPickup);
		storeUpdateRecords(request, updatableTravelTimeMatrix, insertionWithDetourData.detourData.detourFromPickup);
		storeUpdateRecords(request, updatableTravelTimeMatrix, insertionWithDetourData.detourData.detourToDropoff);
		storeUpdateRecords(request, updatableTravelTimeMatrix, insertionWithDetourData.detourData.detourFromDropoff);
	}

	private void storeUpdateRecords(DrtRequest request, AdaptiveTravelTimeMatrix updatableTravelTimeMatrix, OneToManyPathSearch.PathData pathData) {
		if (pathData != null && pathData.getPath().links != null) {
			LeastCostPathCalculator.Path path = pathData.getPath();
			double ttRoutedEstimate = pathData.getTravelTime();
			this.updateRecords.add(new UpdateRecord(path.getFromNode(), path.getToNode(), ttRoutedEstimate, request.getEarliestStartTime()));
		}
	}

	record UpdateRecord(Node fromNode, Node toNode, double travelTime, double departureTime) {
	}


	private void addRelativeDiff(double matrixVal, double networkVal, double eventTime,
								 Map<Integer, SummaryStatistics> summaryStatsMap) {
		int timeBin = (int) (eventTime / 3600);
		var stats = summaryStatsMap.computeIfAbsent(timeBin, b -> new SummaryStatistics());
		if (matrixVal == 0 && networkVal == 0) {
			stats.addValue(0);
		} else if (networkVal != 0) {
			stats.addValue((matrixVal - networkVal) / networkVal);
		}
	}

	@Override
	public void notifyMobsimBeforeCleanup(@SuppressWarnings("rawtypes") MobsimBeforeCleanupEvent event) {
		String filename = matsimServices.getControllerIO()
			.getIterationFilename(matsimServices.getIterationNumber(),
				mode + "_repeated_insertion_detour_time_estimation_errors_" + instanceId + ".csv");
		try (CSVWriter writer = new CSVWriter(Files.newBufferedWriter(Paths.get(filename)), ';', '"', '"', "\n");) {
			writer.writeNext(new String[]{"type", "hour", "count", "mean", "std_dev", "min", "max"}, false);
			pickupTimeLossStats.forEach((hour, stats) -> printStats(writer, "pickup", hour, stats));
			dropoffTimeLossStats.forEach((hour, stats) -> printStats(writer, "dropoff", hour, stats));
		} catch (IOException e) {
			e.printStackTrace();
		}
		instanceCounter.set(0);
		updateMatrix();
	}

	private void updateMatrix() {
		while (!updateRecords.isEmpty()) {
			var record = updateRecords.pollFirst();
			adaptiveTravelTimeMatrix.setTravelTime(record.fromNode, record.toNode,
				record.travelTime, record.departureTime);
		}
	}

	private void printStats(CSVWriter writer, String type, int hour, SummaryStatistics stats) {
		writer.writeNext(new String[]{type, hour + "", stats.getN() + "", stats.getMean() + "",
			stats.getStandardDeviation() + "", stats.getMin() + "", stats.getMax() + ""}, false);
	}
}
