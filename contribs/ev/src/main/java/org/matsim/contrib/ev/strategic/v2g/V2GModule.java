package org.matsim.contrib.ev.strategic.v2g;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffsModule;
import org.matsim.core.controler.AbstractModule;

import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.multibindings.MapBinder;

public final class V2GModule extends AbstractModule {
    @Override
    public void install() {
        MapBinder.newMapBinder(binder(), V2GOp.class, V2GOperator.class);
        MapBinder.newMapBinder(binder(), V2GOp.class, V2GMembership.class);
        MapBinder.newMapBinder(binder(), V2GOp.class, V2GChargingTariff.class);

        V2GConfigGroup config = V2GConfigGroup.get(getConfig());
        StrategicChargingConfigGroup sevcConfig = StrategicChargingConfigGroup.get(getConfig(), false);

        if (config != null && sevcConfig == null) {
            throw new IllegalStateException("Found V2G config group, but not SEVC");
        }

        if (config != null) {
            Iterator<V2GOperatorParameters> iterator = config.getOperators().iterator();
            while (iterator.hasNext()) {
                V2GOperatorParameters parameters = iterator.next();
                install(new V2GOperatorModule(parameters));
            }

            if (config.getOperators().count() > 0) {
                ChargingTariffsModule.bindChargingTariffSource(binder()).to(V2GTariffSource.class);
            }
        }
    }

    @Provides
    @Singleton
    Map<String, V2GOperator> provideOperators(Map<V2GOp, V2GOperator> operators) {
        Map<String, V2GOperator> map = new HashMap<>();

        for (var entry : operators.entrySet()) {
            map.put(entry.getKey().value(), entry.getValue());
        }

        return map;
    }

    @Provides
    @Singleton
    Map<String, V2GMembership> provideMemberships(Map<V2GOp, V2GMembership> memberships) {
        Map<String, V2GMembership> map = new HashMap<>();

        for (var entry : memberships.entrySet()) {
            map.put(entry.getKey().value(), entry.getValue());
        }

        return map;
    }

    @Provides
    @Singleton
    V2GTariffSource provideTariffSource(Map<V2GOp, V2GChargingTariff> tariffs) {
        return new V2GTariffSource(tariffs.values());
    }
}
