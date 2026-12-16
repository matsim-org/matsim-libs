package org.matsim.contrib.ev.strategic.chargerwaitingtime;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;

public class DefaultChargerEstimator implements ChargerEstimator {
    private final ChargerEstimationCollector collector;

    public DefaultChargerEstimator(ChargerEstimationCollector collector) {
        this.collector = collector;
    }

    @Override
    public double estimateWaitingTime(Id<Charger> chargerId, double time) {
        ChargerEstimationContainer data = collector.getData();
        return data.getByTime(chargerId, time).waitTime();
    }

    @Override
    public double estimateFailureProbability(Id<Charger> chargerId, double time) {
        ChargerEstimationContainer data = collector.getData();
        return data.getByTime(chargerId, time).failureProbability();
    }
}
