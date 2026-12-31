package org.matsim.contrib.ev.strategic;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.HasChargingTariff;
import org.matsim.contrib.ev.withinday.DefaultChargingAlternative;

import com.google.common.base.Preconditions;

/** A proposed charger and tariff for the next charging attempt. */
public class StrategicChargingAlternative extends DefaultChargingAlternative implements HasChargingTariff {
    private final Id<ChargingTariff> tariffId;

    public StrategicChargingAlternative(Id<Charger> chargerId, double duration, Id<ChargingTariff> tariffId) {
        super(chargerId, duration);
        this.tariffId = Preconditions.checkNotNull(tariffId);
    }

    @Override
    public Id<ChargingTariff> getTariffId() {
        return tariffId;
    }
}
