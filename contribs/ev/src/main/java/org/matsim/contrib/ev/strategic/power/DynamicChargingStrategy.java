package org.matsim.contrib.ev.strategic.power;

import org.matsim.contrib.ev.charging.ChargingStrategy;

public abstract class DynamicChargingStrategy implements ChargingStrategy {
    @Override
    public boolean isChargingCompleted(double now) {
        return false;
    }

    @Override
    public double calcRemainingEnergyToCharge(double now) {
        return Double.NaN;
    }

    @Override
    public double calcRemainingTimeToCharge(double startTime) {
        return Double.POSITIVE_INFINITY;
    }
}
