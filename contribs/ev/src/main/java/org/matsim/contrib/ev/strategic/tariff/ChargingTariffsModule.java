package org.matsim.contrib.ev.strategic.tariff;

import java.util.Set;

import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.tariff.attribute_based.AttributeBasedChargingTariffSource;
import org.matsim.contrib.ev.strategic.tariff.config_based.ConfigBasedChargingTariffSource;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffSource;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.config.groups.QSimConfigGroup;

import com.google.inject.Binder;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.binder.LinkedBindingBuilder;
import com.google.inject.multibindings.Multibinder;

public class ChargingTariffsModule extends AbstractModule {
    @Override
    public void install() {
        bindCharingTariffSource().to(UniformChargingTariffSource.class);
        bindCharingTariffSource().to(AttributeBasedChargingTariffSource.class);
        bindCharingTariffSource().to(ConfigBasedChargingTariffSource.class);
        bind(ChargingTariffChooser.class).to(CheapestChargingTariffChooser.class);
    }

    private LinkedBindingBuilder<ChargingTariffSource> bindCharingTariffSource() {
        return bindCharingTariffSource(binder());
    }

    static public LinkedBindingBuilder<ChargingTariffSource> bindCharingTariffSource(Binder binder) {
        return Multibinder.newSetBinder(binder, ChargingTariffSource.class).addBinding();
    }

    @Provides
    @Singleton
    CheapestChargingTariffChooser provideChargingTariffChooser(ChargingTariffRegistry registry) {
        return new CheapestChargingTariffChooser(registry);
    }

    @Provides
    @Singleton
    ChargingTariffRegistry provideChargingTariffRegistry(Set<ChargingTariffSource> sources) {
        return ChargingTariffRegistry.build(sources);
    }

    @Provides
    @Singleton
    UniformChargingTariffSource provideUniformChargingTariffSource(StrategicChargingConfigGroup sevcConfig) {
        return new UniformChargingTariffSource(sevcConfig);
    }

    @Provides
    @Singleton
    AttributeBasedChargingTariffSource provideAttributeBasedChargingTariffSource(
            ChargingInfrastructureSpecification infrastructure) {
        return new AttributeBasedChargingTariffSource(infrastructure);
    }

    @Provides
    @Singleton
    ConfigBasedChargingTariffSource provideConfigBasedChargingTariffSource(StrategicChargingConfigGroup sevcConfig,
            ChargingInfrastructureSpecification infrastructureSpecification, Population population) {
        return new ConfigBasedChargingTariffSource(sevcConfig, infrastructureSpecification, population);
    }
}
