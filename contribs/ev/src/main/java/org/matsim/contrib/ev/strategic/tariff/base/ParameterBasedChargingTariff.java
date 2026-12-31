package org.matsim.contrib.ev.strategic.tariff.base;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.tariff.ChargingCostHelper;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;

/**
 * Abstract class that describes a tariff that is defined using configuration
 * parameters.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public abstract class ParameterBasedChargingTariff implements ChargingTariff {
	private final BaseChargingTariffParameters parameters;

	public ParameterBasedChargingTariff(BaseChargingTariffParameters parameters) {
		this.parameters = parameters;
	}

	@Override
	public double calculateChargingCost(Id<Person> personId, Id<Charger> charger, double startTime, double endTime,
			TimeSequence<Double> power_W) {
		double duration = endTime - startTime;
		double blockingDuration_min = Math.max(duration / 60.0 - parameters.getBlockingDuration_min(), 0.0);

		return duration / 60.0 * parameters.getCostPerDuration_min() // duration-based
				+ blockingDuration_min * parameters.getCostPerBlockingDuration_min() // blocking duration
				+ ChargingCostHelper.calculateChargingCost(startTime, endTime, power_W,
						parameters.getChargingPrice_kWh()) // energy-based cost
				+ parameters.getCostPerUse(); // cost per use
	}

	@Override
	public double calculateReservationCost(Id<Person> personId, Id<Charger> charger, double duration) {
		return parameters.getCostPerReservation();
	}

	@Override
	public boolean checkAvailability(Id<Person> personId, Id<Charger> chargerId) {
		return true;
	}

	@Override
	public TimeSequence<Double> getChargingPrice_kWh(Id<Person> personId, Id<Charger> chargerId) {
		return parameters.getChargingPrice_kWh();
	}
}
