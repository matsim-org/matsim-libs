package org.matsim.contrib.ev.strategic.power;

import org.matsim.core.controler.AbstractModule;

import com.google.inject.Binder;
import com.google.inject.binder.LinkedBindingBuilder;
import com.google.inject.multibindings.MapBinder;

public class PowerStrategiesModule extends AbstractModule {
    @Override
    public void install() {
        MapBinder.newMapBinder(binder(), String.class, PowerStrategy.class);
        bind(DefaultPowerStrategy.class).toInstance(new DefaultPowerStrategy());
    }

    static public LinkedBindingBuilder<PowerStrategy> bindPowerStrategy(Binder binder, String name) {
        return MapBinder.newMapBinder(binder, String.class, PowerStrategy.class).addBinding(name);
    }
}
