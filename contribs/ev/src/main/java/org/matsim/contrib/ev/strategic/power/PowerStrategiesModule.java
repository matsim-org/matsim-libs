package org.matsim.contrib.ev.strategic.power;

import org.jspecify.annotations.Nullable;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.charging.ChargingPower;
import org.matsim.contrib.ev.discharging.DriveEnergyConsumption;
import org.matsim.contrib.ev.fleet.ElectricFleetSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.StrategicChargingModule;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.timing.TimeInterpretation;

import com.google.inject.Binder;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.TypeLiteral;
import com.google.inject.binder.LinkedBindingBuilder;
import com.google.inject.multibindings.MapBinder;
import com.google.inject.name.Named;

public class PowerStrategiesModule extends AbstractModule {
    private static final TypeLiteral<Class<? extends PowerInformation>> INFORMATION_TYPE_LITERAL = new TypeLiteral<>() {
    };

    @Override
    public void install() {
        MapBinder.newMapBinder(binder(), TypeLiteral.get(String.class), INFORMATION_TYPE_LITERAL);

        bindPowerStrategy(MinMaxPowerStrategy.NAME, MinMaxPowerStrategy.Information.class)
                .to(MinMaxPowerStrategy.class).in(Singleton.class);
        bindPowerStrategy(ReplayPowerStrategy.NAME, ReplayPowerStrategy.Information.class)
                .to(ReplayPowerStrategy.class).in(Singleton.class);
        bindPowerStrategy(MyopicSmartPowerStrategy.NAME, MyopicSmartPowerStrategy.Information.class)
                .to(MyopicSmartPowerStrategy.class).in(Singleton.class);
        bindPowerStrategy(DailySmartPowerStrategy.NAME, DailySmartPowerStrategy.DailyInformation.class)
                .to(DailySmartPowerStrategy.class).in(Singleton.class);

        bind(DefaultPowerStrategy.class).toInstance(new DefaultPowerStrategy());
    }

    private LinkedBindingBuilder<PowerStrategy> bindPowerStrategy(String name,
            @Nullable Class<? extends PowerInformation> informationType) {
        return bindPowerStrategy(binder(), name, informationType);
    }

    static public LinkedBindingBuilder<PowerStrategy> bindPowerStrategy(Binder binder, String name,
            @Nullable Class<? extends PowerInformation> informationType) {
        if (informationType != null) {
            MapBinder.newMapBinder(binder, TypeLiteral.get(String.class), INFORMATION_TYPE_LITERAL)
                    .addBinding(name).toInstance(informationType);
        }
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

    @Provides
    @Singleton
    DailySmartPowerStrategy provideDailySmartPowerStrategy(
            ElectricFleetSpecification fleetSpecification,
            DriveEnergyConsumption.Factory driveEnergyConsumptionFactory,
            ChargingPower.Factory chargingPowerFactory,
            Network network,
            @Named(StrategicChargingModule.MODE_BINDING) TravelTime travelTime,
            TimeInterpretation timeInterpretation,
            ChargingInfrastructureSpecification infrastructure,
            ChargingTariffRegistry tariffRegistry,
            EvConfigGroup evConfig, WithinDayEvConfigGroup wevcConfig, StrategicChargingConfigGroup sevcConfig,
            QSimConfigGroup qsimConfig) {

        return new DailySmartPowerStrategy(
                fleetSpecification,
                driveEnergyConsumptionFactory,
                chargingPowerFactory,
                wevcConfig.getCarMode(),
                network,
                travelTime,
                timeInterpretation,
                infrastructure,
                evConfig.getChargeTimeStep(),
                sevcConfig.getPlanningEndTime(qsimConfig),
                tariffRegistry);
    }
}
