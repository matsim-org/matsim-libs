package org.matsim.contrib.ev.strategic.v2g;

import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysis;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.modal.AbstractModalModule;

import com.google.inject.Singleton;
import com.google.inject.multibindings.MapBinder;

public class V2GOperatorModule extends AbstractModalModule<V2GOp> {
    private final V2GOperatorParameters parameters;

    public V2GOperatorModule(V2GOperatorParameters parameters) {
        super(parameters.getOperatorId(), V2GOps::operator);
        this.parameters = parameters;
    }

    @Override
    public void install() {
        V2GOps.registerV2GOp(binder(), getMode());
        MapBinder.newMapBinder(binder(), V2GOp.class, V2GOperator.class)
                .addBinding(V2GOps.operator(getMode())).to(modalKey(V2GOperator.class));
        MapBinder.newMapBinder(binder(), V2GOp.class, V2GMembership.class)
                .addBinding(V2GOps.operator(getMode())).to(modalKey(V2GMembership.class));
        MapBinder.newMapBinder(binder(), V2GOp.class, V2GChargingTariff.class)
                .addBinding(V2GOps.operator(getMode())).to(modalKey(V2GChargingTariff.class));

        bindModal(V2GMembership.class).toProvider(modalProvider(getter -> {
            Population population = getter.get(Population.class);
            ChargingInfrastructureSpecification infrastructure = getter.get(ChargingInfrastructureSpecification.class);

            return new V2GMembership(parameters.getOperatorId(), population, infrastructure);
        })).in(Singleton.class);

        bindModal(V2GChargingTariff.class).toProvider(modalProvider(getter -> {
            V2GMembership membership = getter.getModal(V2GMembership.class);
            return new V2GChargingTariff(parameters, membership, () -> getter.getModal(V2GOperator.class));
        })).in(Singleton.class);

        bindModal(V2GOperator.class).toProvider(modalProvider(getter -> {
            EvConfigGroup evConfig = getter.get(EvConfigGroup.class);
            StrategicChargingConfigGroup sevcConfig = getter.get(StrategicChargingConfigGroup.class);

            V2GMembership membership = getter.getModal(V2GMembership.class);
            V2GChargingTariff tariff = getter.getModal(V2GChargingTariff.class);

            return new V2GOperator(parameters, membership, tariff, evConfig.getChargeTimeStep(),
                    sevcConfig.getPlanningEndTime(getter.get(QSimConfigGroup.class)), getter.get(ChargingTariffAnalysis.class));
        })).in(Singleton.class);

        addEventHandlerBinding().to(modalKey(V2GOperator.class));
        addControllerListenerBinding().to(modalKey(V2GOperator.class));
    }
}
