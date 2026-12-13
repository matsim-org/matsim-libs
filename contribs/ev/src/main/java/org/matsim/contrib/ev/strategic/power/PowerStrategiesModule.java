package org.matsim.contrib.ev.strategic.power;

import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.core.controler.AbstractModule;

import com.google.inject.Binder;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.binder.LinkedBindingBuilder;
import com.google.inject.multibindings.MapBinder;

public class PowerStrategiesModule extends AbstractModule {
    @Override
    public void install() {
        bindPowerStrategy(MinMaxPowerStrategy.NAME).to(MinMaxPowerStrategy.class).in(Singleton.class);
        bindPowerStrategy(ReplayPowerStrategy.NAME).to(ReplayPowerStrategy.class).in(Singleton.class);
        bindPowerStrategy(MyopicSmartPowerStrategy.NAME).to(MyopicSmartPowerStrategy.class).in(Singleton.class);

        bind(DefaultPowerStrategy.class).toInstance(new DefaultPowerStrategy());
    }

    private LinkedBindingBuilder<PowerStrategy> bindPowerStrategy(String name) {
        return bindPowerStrategy(binder(), name);
    }

    static public LinkedBindingBuilder<PowerStrategy> bindPowerStrategy(Binder binder, String name) {
        return MapBinder.newMapBinder(binder, String.class, PowerStrategy.class).addBinding(name);
    }

    @Provides
    @Singleton
    ReplayPowerStrategy provideReplayPowerStrategy(EvConfigGroup evConfig) {
        return new ReplayPowerStrategy(evConfig.getChargeTimeStep());
    }

    @Provides
    @Singleton
    MyopicSmartPowerStrategy provideMyopicSmartPowerStrategy(EvConfigGroup evConfig, ChargingTariffRegistry tariffRegistry) {
        return new MyopicSmartPowerStrategy(evConfig.getChargeTimeStep(), tariffRegistry);
    }
}
