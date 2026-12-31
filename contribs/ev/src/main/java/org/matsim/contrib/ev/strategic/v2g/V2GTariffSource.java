package org.matsim.contrib.ev.strategic.v2g;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffSource;

public class V2GTariffSource implements ChargingTariffSource {
    private final Collection<V2GChargingTariff> tariffs;

    public V2GTariffSource(Collection<V2GChargingTariff> tariffs) {
        this.tariffs = tariffs;
    }

    @Override
    public List<ChargingTariff> createTariffs() {
        return new ArrayList<>(tariffs);
    }
}
