package org.matsim.contrib.ev.strategic.tariff.config_based;

import java.util.ArrayList;
import java.util.List;

import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffSource;
import org.matsim.core.config.ConfigGroup;

public class ConfigBasedChargingTariffSource implements ChargingTariffSource {
    static public final String TARIFF_TYPE = "default";

    private final StrategicChargingConfigGroup sevcConfig;
    private final ChargingInfrastructureSpecification infrastructure;
    private final Population population;

    public ConfigBasedChargingTariffSource(StrategicChargingConfigGroup sevcConfig,
            ChargingInfrastructureSpecification infrastructure, Population population) {
        this.sevcConfig = sevcConfig;
        this.infrastructure = infrastructure;
        this.population = population;
    }

    @Override
    public List<ChargingTariff> createTariffs() {
        var parameters = sevcConfig.getParameterSets(ConfigBasedChargingTariffParameters.SET_NAME);
        List<ChargingTariff> tariffs = new ArrayList<>(parameters.size());

        for (ConfigGroup set : parameters) {
            tariffs.add(new ConfigBasedChargingTariff((ConfigBasedChargingTariffParameters) set, infrastructure, population));
        }

        return tariffs;
    }
}
