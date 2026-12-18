package org.matsim.contrib.ev.strategic.tariff.base;

import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.core.config.Config;
import org.matsim.core.config.ReflectiveConfigGroup;

import jakarta.validation.constraints.NotBlank;

/**
 * A config parameter set that holds the relevant information for a tariff.
 * 
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public abstract class BaseChargingTariffParameters extends ReflectiveConfigGroup {
	public BaseChargingTariffParameters(String setType) {
		super(setType);
	}

	@Parameter
	@NotBlank
	private String tariffName;

	@Parameter
	private double costPerUse = 0.0;

	@Parameter
	private double costPerDuration_min = 0.0;

	@Parameter
	private double costPerBlockingDuration_min = 0.0;

	@Parameter
	private double blockingDuration_min = 0.0;

	@Parameter
	private double costPerReservation = 0.0;

	private TimeSequence<Double> chargingPrice_kWh = TimeSequence.of(0.0);

	public String getTariffName() {
		return tariffName;
	}

	public void setTariffName(String tariffName) {
		this.tariffName = tariffName;
	}

	public double getCostPerUse() {
		return costPerUse;
	}

	public void setCostPerUse(double costPerUse) {
		this.costPerUse = costPerUse;
	}

	public double getCostPerDuration_min() {
		return costPerDuration_min;
	}

	public void setCostPerDuration_min(double costPerDuration_min) {
		this.costPerDuration_min = costPerDuration_min;
	}

	public double getCostPerBlockingDuration_min() {
		return costPerBlockingDuration_min;
	}

	public void setCostPerBlockingDuration_min(double costPerBlockingDuration_min) {
		this.costPerBlockingDuration_min = costPerBlockingDuration_min;
	}

	public double getBlockingDuration_min() {
		return blockingDuration_min;
	}

	public void setBlockingDuration_min(double blockingDuration_min) {
		this.blockingDuration_min = blockingDuration_min;
	}

	public double getCostPerReservation() {
		return costPerReservation;
	}

	public void setCostPerReservation(double costPerReservation) {
		this.costPerReservation = costPerReservation;
	}

	@StringGetter("chargingPrice_kWh")
	public String getChargingPriceRaw() {
		return TimeSequence.write(chargingPrice_kWh);
	}

	@StringSetter("chargingPrice_kWh")
	public void setChargingPriceRaw(String val) {
		this.chargingPrice_kWh = TimeSequence.readDouble(val);
	}

	public TimeSequence<Double> getChargingPrice_kWh() {
		return chargingPrice_kWh;
	}

	public void setChargingPrice_kWh(TimeSequence<Double> val) {
		this.chargingPrice_kWh = val;
	}

	public void setChargingPrice_kWh(double val) {
		setChargingPrice_kWh(TimeSequence.of(val));
	}

	@Override
	protected void checkConsistency(Config config) {
		super.checkConsistency(config);
	}
}
