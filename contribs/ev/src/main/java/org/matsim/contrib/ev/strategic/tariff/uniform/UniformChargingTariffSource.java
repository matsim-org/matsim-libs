package org.matsim.contrib.ev.strategic.tariff.uniform;

import java.util.Collections;
import java.util.List;

import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffSource;

import com.google.common.base.Preconditions;

public class UniformChargingTariffSource implements ChargingTariffSource {
    static public final String TARIFF_TYPE = "default";

    private final StrategicChargingConfigGroup sevcConfig;

    public UniformChargingTariffSource(StrategicChargingConfigGroup sevcConfig) {
        this.sevcConfig = sevcConfig;
    }

    @Override
    public List<ChargingTariff> createTariffs() {
        var parameters = sevcConfig.getParameterSets(UniformChargingTariffParameters.SET_NAME);
        Preconditions.checkArgument(parameters.size() < 2);

        if (parameters.isEmpty()) {
            return Collections.emptyList();
        } else {
            return Collections
                    .singletonList(
                            new UniformChargingTariff((UniformChargingTariffParameters) parameters.iterator().next()));
        }
    }
}
