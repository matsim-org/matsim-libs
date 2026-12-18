package org.matsim.contrib.ev.strategic.tariff.attribute_based;

import java.util.Collections;
import java.util.List;

import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffSource;

public class AttributeBasedChargingTariffSource implements ChargingTariffSource {
    private final ChargingInfrastructureSpecification infrastructure;

    public AttributeBasedChargingTariffSource(ChargingInfrastructureSpecification infrastructure) {
        this.infrastructure = infrastructure;
    }

    @Override
    public List<ChargingTariff> createTariffs() {
        return Collections.singletonList(new AttributeBasedChargingTariff(infrastructure));
    }
}
