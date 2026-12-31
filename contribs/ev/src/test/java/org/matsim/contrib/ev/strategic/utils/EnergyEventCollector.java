package org.matsim.contrib.ev.strategic.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.matsim.api.core.v01.events.handler.DistributedEventHandler;
import org.matsim.api.core.v01.events.handler.ProcessingMode;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.EnergyChargedEventHandler;
import org.matsim.contrib.ev.discharging.DrivingEnergyConsumptionEvent;
import org.matsim.contrib.ev.discharging.DrivingEnergyConsumptionEventHandler;

/** Concrete handlers also work with DSim's handler discovery (unlike lambdas). */
@DistributedEventHandler(processing = ProcessingMode.DIRECT)
public final class EnergyEventCollector implements EnergyChargedEventHandler, DrivingEnergyConsumptionEventHandler {
    public final List<EnergyChargedEvent> charging = Collections.synchronizedList(new ArrayList<>());
    public final List<DrivingEnergyConsumptionEvent> driving = Collections.synchronizedList(new ArrayList<>());

    @Override public void handleEvent(EnergyChargedEvent event) { charging.add(event); }
    @Override public void handleEvent(DrivingEnergyConsumptionEvent event) { driving.add(event); }
}
