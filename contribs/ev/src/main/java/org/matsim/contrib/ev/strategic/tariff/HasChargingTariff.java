package org.matsim.contrib.ev.strategic.tariff;

import org.matsim.api.core.v01.Id;

/** The tariff agreed for a live charging attempt, independently of its planned origin. */
public interface HasChargingTariff {
    Id<ChargingTariff> getTariffId();
}
