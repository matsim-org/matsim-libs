package org.matsim.contrib.ev.strategic.tariff;

import org.matsim.core.events.handler.EventHandler;

public interface ChargingTariffEventListener extends EventHandler {
    void handleEvent(ChargingTariffEvent event);
}
