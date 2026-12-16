package org.matsim.contrib.ev.strategic.chargerwaitingtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.charging.ChargingStartEvent;
import org.matsim.contrib.ev.charging.ChargingStartEventHandler;
import org.matsim.contrib.ev.charging.QueuedAtChargerEvent;
import org.matsim.contrib.ev.charging.QueuedAtChargerEventHandler;
import org.matsim.contrib.ev.charging.QuitQueueAtChargerEvent;
import org.matsim.contrib.ev.charging.QuitQueueAtChargerEventHandler;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.chargerwaitingtime.ChargerEstimationContainer.Item;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.vehicles.Vehicle;

import com.google.common.base.Preconditions;

public class ChargerEstimationCollector
		implements QueuedAtChargerEventHandler, ChargingStartEventHandler, QuitQueueAtChargerEventHandler,
		IterationEndsListener {

	private class Observation {
		double cumulativeWaitTime;
		int started;

		int attempts;
		int failures;

		private double averageWaitTime() {
			return cumulativeWaitTime / started;
		}

		private double failureProbability() {
			return (double) failures / attempts;
		}
	}

	private ChargerEstimationContainer current;

	private final Map<Id<Vehicle>, QueuedAtChargerEvent> queued = new HashMap<>();
	private final Map<Id<Charger>, List<Observation>> observations = new HashMap<>();

	private final double smoothingFactor;
	private final int minimumObservations;
	private final ChargerEstimationBinning binning;

	public ChargerEstimationCollector(ChargerEstimationBinning binning, double smoothingFactor,
			int minimumObservations) {
		this.binning = binning;
		this.smoothingFactor = smoothingFactor;
		this.minimumObservations = minimumObservations;
		this.current = new ChargerEstimationContainer(binning, new HashMap<>());
	}

	@Override
	public void handleEvent(QueuedAtChargerEvent event) {
		queued.put(event.getVehicleId(), event);
	}

	@Override
	public void handleEvent(ChargingStartEvent event) {
		QueuedAtChargerEvent previous = queued.remove(event.getVehicleId());

		Observation observation = getObservation(event.getChargerId(), event.getTime());
		observation.attempts++;
		observation.started++;

		if (previous != null) {
			Preconditions.checkState(event.getChargerId() == previous.getChargerId());
			observation.cumulativeWaitTime += event.getTime() - previous.getTime();
		}
	}

	@Override
	public void handleEvent(QuitQueueAtChargerEvent event) {
		QueuedAtChargerEvent previous = queued.remove(event.getVehicleId());
		Preconditions.checkNotNull(previous);
		Preconditions.checkState(event.getChargerId() == previous.getChargerId());

		Observation observation = getObservation(event.getChargerId(), event.getTime());
		observation.attempts++;
		observation.failures++;
	}

	private Observation getObservation(Id<Charger> chargerId, double arrivalTime) {
		List<Observation> local = observations.computeIfAbsent(chargerId, id -> new ArrayList<>(Collections.nCopies(binning.bins, null)));
		
		int binIndex = binning.bin(arrivalTime);
		Observation observation = local.get(binIndex);

		if (observation == null) {
			observation = new Observation();
			local.set(binIndex, observation);
		}

		return observation;
	}

	@Override
	public void reset(int iteration) {
		queued.clear();
		observations.clear();
	}

	@Override
	public void notifyIterationEnds(IterationEndsEvent event) {
		update();
	}

	void update() {
		Set<Id<Charger>> coverage = new HashSet<>();
		coverage.addAll(current.getObservedIds());
		coverage.addAll(observations.keySet());

		// construct new data
		Map<Id<Charger>, List<Item>> update = new HashMap<>();

		for (Id<Charger> chargerId : coverage) {
			List<Observation> chargerObservations = observations.get(chargerId);
			List<Item> updates = new ArrayList<>();

			for (int k = 0; k < binning.bins; k++) {
				Item currentItem = current.getByIndex(chargerId, k);

				double updatedWaitTime = currentItem.waitTime();
				double updatedFailureProbability = currentItem.failureProbability();

				if (chargerObservations != null) {
					Observation observation = chargerObservations.get(k);

					if (observation != null) {
						if (observation.started >= minimumObservations) {
							updatedWaitTime = smoothingFactor * observation.averageWaitTime()
									+ (1.0 - smoothingFactor) * updatedWaitTime;
						}

						if (observation.attempts >= minimumObservations) {
							updatedFailureProbability = smoothingFactor * observation.failureProbability()
									+ (1.0 - smoothingFactor) * updatedFailureProbability;
						}
					}
				}

				updates.add(new Item(updatedWaitTime, updatedFailureProbability));
			}

			boolean allZero = true;

			for (Item item : updates) {
				allZero &= item.waitTime() == 0.0;
				allZero &= item.failureProbability() == 0.0;

				if (!allZero) {
					break;
				}
			}

			if (!allZero) {
				update.put(chargerId, updates);
			}
		}

		current = new ChargerEstimationContainer(binning, update);
	}

	public void setData(ChargerEstimationContainer container) {
		this.current = container;
	}

	public ChargerEstimationContainer getData() {
		return current;
	}
}
