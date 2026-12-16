package org.matsim.contrib.ev.strategic.chargerwaitingtime;

public class ChargerEstimationBinning {
    public final double startTime;
    public final double endTime;
    public final double binSize;
    public final int bins;

    public ChargerEstimationBinning(double startTime, double endTime, double binSize) {
        this.startTime = startTime;
        this.endTime = endTime;
        this.binSize = binSize;
        this.bins = (int) Math.ceil((endTime - startTime) / binSize);
    }

    public int bin(double time) {
        return (int) Math.max(0, Math.min(bins - 1, Math.floor((time - startTime) / binSize)));
    }
}
