package org.matsim.contrib.ev.strategic.estimation;

import org.matsim.core.config.Config;
import org.matsim.core.config.ReflectiveConfigGroup;

import com.google.common.base.Preconditions;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/** Optional, iteration-to-iteration charger congestion learning. */
public final class ChargerEstimationParameters extends ReflectiveConfigGroup {

	public static final String SET_NAME = "estimation";

	public ChargerEstimationParameters() {
		super(SET_NAME);
	}

	@Parameter
	@Comment("First time covered by the forecast, in seconds. Earlier queries use the first bin.")
	private double startTime = 0;

	@Parameter
	@Comment("End of the forecast horizon, in seconds. Later queries use the last bin; no daily wrapping.")
	private double endTime = 86400;

	@Parameter
	@Comment("Bin interval width in seconds. The final bin may be shorter.")
	@Positive
	private double interval = 900;

	@Parameter
	@Comment("Smoothing wait for estimation from one iteration to the next.")
	@DecimalMin("0.0")
	@DecimalMax("1.0")
	private double smoothingFactor = 0.3;

	@Parameter
	@Comment("Minimum successful observations for a waiting mean, and completed attempts for a failure probability.")
	@Positive
	private int minimumObservations = 5;

	@Parameter
	@Comment("Path to a previous estimation output file for warm start, using the same time grid. Leave unset to start at zero.")
	private String inputFile = null;

	@Parameter
	@Comment("Write the updated waiting/failure snapshot every N iterations; 0 disables intermediate output. Always write the last iteration and copy it to the output root at normal shutdown.")
	@PositiveOrZero
	private int writeInterval = 1;

	@Override
	public void checkConsistency(Config config) {
		super.checkConsistency(config);

		Preconditions.checkArgument(endTime > startTime);
	}

	public double getStartTime() {
		return startTime;
	}

	public void setStartTime(double val) {
		this.startTime = val;
	}

	public double getEndTime() {
		return endTime;
	}

	public void setEndTime(double val) {
		this.endTime = val;
	}

	public double getInterval() {
		return interval;
	}

	public void setInterval(double interval) {
		this.interval = interval;
	}

	public double getSmoothingFactor() {
		return smoothingFactor;
	}

	public void setSmoothingFactor(double val) {
		this.smoothingFactor = val;
	}

	public int getMinimumObservations() {
		return minimumObservations;
	}

	public void setMinimumObservations(int val) {
		this.minimumObservations = val;
	}

	public String getInputFile() {
		return inputFile;
	}

	public void setInputFile(String val) {
		this.inputFile = val;
	}

	public int getWriteInterval() {
		return writeInterval;
	}

	public void setWriteInterval(int val) {
		this.writeInterval = val;
	}
}
