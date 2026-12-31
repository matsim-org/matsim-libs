package org.matsim.contrib.ev.strategic.tariff;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;

public class ChargingTariffRegistry {
    private final Map<Id<ChargingTariff>, ChargingTariff> tariffs;

    ChargingTariffRegistry(Map<Id<ChargingTariff>, ChargingTariff> tariffs) {
        this.tariffs = tariffs;
    }

    public ChargingTariff getTariff(Id<ChargingTariff> tariffId) {
        return tariffs.get(tariffId);
    }

    public Collection<ChargingTariff> getTariffs() {
        return List.copyOf(tariffs.values());
    }

    public List<ChargingTariff> getAvailableTariffs(Id<Person> personId, Id<Charger> chargerId) {
        return tariffs.values().stream().filter(tariff -> tariff.checkAvailability(personId, chargerId))
                .collect(Collectors.toList());
    }

    public Optional<ChargingTariff> getCheapestTariff(Id<Person> personId, Id<Charger> chargerId, double startTime,
            double endTime, TimeSequence<Double> power_W) {
        ChargingTariff bestTariff = null;
        double bestCost = Double.POSITIVE_INFINITY;

        for (ChargingTariff tariff : getAvailableTariffs(personId, chargerId)) {
            double cost = tariff.calculateChargingCost(personId, chargerId, startTime, endTime, power_W);

            if (cost < bestCost) {
                bestCost = cost;
                bestTariff = tariff;
            }
        }

        return Optional.ofNullable(bestTariff);
    }

    static public ChargingTariffRegistry build(Collection<ChargingTariffSource> sources) {
        Map<Id<ChargingTariff>, ChargingTariff> tariffs = new HashMap<>();

        for (ChargingTariffSource source : sources) {
            for (ChargingTariff tariff : source.createTariffs()) {
                if (tariffs.put(tariff.getId(), tariff) != null) {
                    throw new IllegalStateException("A charging tariff with id '" + tariff.getId()
                            + "' already exists. (Attempt to create a new one by source "
                            + source.getClass().toGenericString() + ")");
                }
            }
        }

        return new ChargingTariffRegistry(tariffs);
    }
}
