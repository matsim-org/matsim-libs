package org.matsim.contrib.ev.strategic.tariff;

import java.util.List;

public interface ChargingTariffSource {
    List<ChargingTariff> createTariffs();
}
