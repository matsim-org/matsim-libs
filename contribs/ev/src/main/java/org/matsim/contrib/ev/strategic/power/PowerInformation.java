package org.matsim.contrib.ev.strategic.power;

public abstract class PowerInformation {
    public String strategy = null;

    public String getStrategy() {
        return strategy;
    }

    public abstract PowerInformation copy();

    public PowerInformation(String strategy) {
        this.strategy = strategy;
    }
}
