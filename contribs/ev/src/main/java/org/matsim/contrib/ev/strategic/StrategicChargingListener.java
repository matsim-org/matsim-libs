package org.matsim.contrib.ev.strategic;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.ChargingListener;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffEvent;
import org.matsim.core.api.experimental.events.EventsManager;

public class StrategicChargingListener implements ChargingListener {
    private final EventsManager eventsManager;

    private final Id<Person> personId;
    private final Id<ChargingTariff> tariffId;

    public StrategicChargingListener(EventsManager eventsManager, Id<Person> personId, Id<ChargingTariff> tariffId) {
        this.eventsManager = eventsManager;
        this.personId = personId;
        this.tariffId = tariffId;
    }

    @Override
    public void notifyChargingStarted(ElectricVehicle ev, double now) {
        eventsManager.processEvent(new ChargingTariffEvent(now, personId, ev.getId(), tariffId));
    }
}
