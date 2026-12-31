package org.matsim.contrib.ev.strategic.v2g;

import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.core.config.ReflectiveConfigGroup;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Aggregate gross power limits are piecewise-constant kW; prices are currency/kWh.
 * Charging and feeding limits apply independently on every EV charging tick,
 * without banking unused capacity. Limit changes must align with those ticks.
 * For example, {@code "100.0;3600=50.0;7200=0.0"} means 100 kW until 01:00,
 * then 50 kW until 02:00, then no power. Positive infinity means unlimited.
 */
public class V2GOperatorParameters extends ReflectiveConfigGroup {
    static public final String SET_NAME = "v2g:operator";

    public V2GOperatorParameters() {
        super(SET_NAME);
    }

    public enum ResolutionAlgorithm {
        Joint, Sequential
    }

    @Parameter
    @NotBlank
    @NotNull
    private String operatorId;

    @Parameter
    @Positive
    private double timestep;

    @NotNull
    private TimeSequence<Double> maximumChargingPower_kW = TimeSequence.of(Double.POSITIVE_INFINITY);

    @NotNull
    private TimeSequence<Double> maximumFeedingPower_kW = TimeSequence.of(Double.POSITIVE_INFINITY);

    @Parameter
    @PositiveOrZero
    private double minimumProfitMargin;

    @Parameter
    @PositiveOrZero
    private double minimumPrice_kWh = 0.0;

    @Parameter
    @PositiveOrZero
    private double initialPrice_kWh = 0.0;

    @NotNull
    private TimeSequence<Double> chargingPrice_kWh = TimeSequence.of(0.0);

    @NotNull
    private TimeSequence<Double> feedingPrice_kWh = TimeSequence.of(0.0);

    @Parameter
    private ResolutionAlgorithm resolutionAlgorithm = ResolutionAlgorithm.Joint;

    public String getOperatorId() {
        return operatorId;
    }

    public void setOperatorId(String val) {
        this.operatorId = val;
    }

    public double getTimestep() {
        return timestep;
    }

    public void setTimestep(double val) {
        this.timestep = val;
    }

    public TimeSequence<Double> getMaximumChargingPower_kW() {
        return maximumChargingPower_kW;
    }

    public void setMaximumChargingPower_kW(TimeSequence<Double> val) {
        this.maximumChargingPower_kW = val;
    }

    public TimeSequence<Double> getMaximumFeedingPower_kW() {
        return maximumFeedingPower_kW;
    }

    public void setMaximumFeedingPower_kW(TimeSequence<Double> val) {
        this.maximumFeedingPower_kW = val;
    }

    @StringSetter("maximumChargingPower_kW")
    public void setRawMaximumChargingPower_kW(String val) {
        setMaximumChargingPower_kW(TimeSequence.readDouble(val));
    }

    @StringGetter("maximumChargingPower_kW")
    public String getRawMaximumChargingPower_kW() {
        return TimeSequence.write(maximumChargingPower_kW);
    }

    @StringSetter("maximumFeedingPower_kW")
    public void setRawMaximumFeedingPower_kW(String val) {
        setMaximumFeedingPower_kW(TimeSequence.readDouble(val));
    }

    @StringGetter("maximumFeedingPower_kW")
    public String getRawMaximumFeedingPower_kW() {
        return TimeSequence.write(maximumFeedingPower_kW);
    }

    /** Minimum multiplier on positive net grid costs; 1.2 means a 20% markup. */
    public double getMinimumProfitMargin() {
        return minimumProfitMargin;
    }

    public void setMinimumProfitMargin(double val) {
        this.minimumProfitMargin = val;
    }

    public double getMinimumPrice_kWh() {
        return minimumPrice_kWh;
    }

    public void setMinimumPrice_kWh(double val) {
        this.minimumPrice_kWh = val;
    }

    public double getInitialPrice_kWh() {
        return initialPrice_kWh;
    }

    public void setInitialPrice_kWh(double val) {
        this.initialPrice_kWh = val;
    }

    public ResolutionAlgorithm getResolutionAlgorithm() {
        return resolutionAlgorithm;
    }

    public void setResolutionAlgorithm(ResolutionAlgorithm val) {
        this.resolutionAlgorithm = val;
    }

    @StringSetter("chargingPrice_kWh")
    public void setRawChargingPrice_kWh(String val) {
        chargingPrice_kWh = TimeSequence.readDouble(val);
    }

    @StringGetter("chargingPrice_kWh")
    public String getRawChargingPrice_kWh() {
        return TimeSequence.write(chargingPrice_kWh);
    }

    public void setChargingPrice_kWh(TimeSequence<Double> val) {
        chargingPrice_kWh = val;
    }

    public TimeSequence<Double> getChargingPrice_kWh() {
        return chargingPrice_kWh;
    }

    @StringSetter("feedingPrice_kWh")
    public void setRawFeedingPrice_kWh(String val) {
        feedingPrice_kWh = TimeSequence.readDouble(val);
    }

    @StringGetter("feedingPrice_kWh")
    public String getRawFeedingPrice_kWh() {
        return TimeSequence.write(feedingPrice_kWh);
    }

    public void setFeedingPrice_kWh(TimeSequence<Double> val) {
        feedingPrice_kWh = val;
    }

    public TimeSequence<Double> getFeedingPrice_kWh() {
        return feedingPrice_kWh;
    }
}
