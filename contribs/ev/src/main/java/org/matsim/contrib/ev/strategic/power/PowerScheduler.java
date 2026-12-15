package org.matsim.contrib.ev.strategic.power;

import org.matsim.contrib.ev.charging.TimeSequence;

public interface PowerScheduler {
    TimeSequence<Double> schedule(double now);
}
