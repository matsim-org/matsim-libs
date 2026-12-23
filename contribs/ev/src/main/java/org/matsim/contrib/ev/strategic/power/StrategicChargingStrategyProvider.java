package org.matsim.contrib.ev.strategic.power;

import java.util.Map;
import java.util.Optional;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.ChargingListener;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.strategic.StrategicChargingListener;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.propagation.ChargingStatePropagation;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.HasChargingTariff;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.WithinDayChargingStrategyProvider;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;

public class StrategicChargingStrategyProvider implements WithinDayChargingStrategyProvider {
    private final Map<String, PowerStrategy> strategies;
    private final PowerStrategy defaultStrategy;
    private final EventsManager eventsManager;
    private final Optional<ChargingStatePropagation> propagation;

    private boolean ignoreMissingPowerStrategy = false;

    public StrategicChargingStrategyProvider(Map<String, PowerStrategy> strategies, PowerStrategy defaultStrategy,
            EventsManager eventsManager, boolean ignoreMissingPowerStrategy, Optional<ChargingStatePropagation> propagation) {
        this.strategies = strategies;
        this.defaultStrategy = defaultStrategy;
        this.eventsManager = eventsManager;
        this.ignoreMissingPowerStrategy = ignoreMissingPowerStrategy;
        this.propagation = propagation;
    }

    @Override
    public ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle,
            ChargingSlot slot, ChargingAgentContext context) {
        PowerInformation information = getInformation(person);
        PowerStrategy powerStrategy = null;

        if (information == null || information.strategy == null) {
            powerStrategy = defaultStrategy;
        } else if (strategies.containsKey(information.getStrategy())) {
            powerStrategy = strategies.get(information.getStrategy());
        } else if (ignoreMissingPowerStrategy) {
            powerStrategy = defaultStrategy;
        } else {
            throw new IllegalStateException("Missing power strategy: " + information.getStrategy());
        }

        return powerStrategy.createChargingStrategy(now, person, vehicle, slot, context, information);
    }

    @Override
    public ChargingListener createChargingListener(double now, Person person, ElectricVehicle vehicle,
            ChargingSlot slot, ChargingAgentContext context) {
        propagation.ifPresent(state -> state.recordAttempt(person, vehicle, slot));
        Id<ChargingTariff> tariffId = ((HasChargingTariff) slot).getTariffId();
        return new StrategicChargingListener(eventsManager, person.getId(), tariffId);
    }

    private PowerInformation getInformation(Person person) {
        ChargingPlans chargingPlans = ChargingPlans.get(person.getSelectedPlan());

        if (chargingPlans == null) {
            return null;
        }

        ChargingPlan chargingPlan = chargingPlans.getSelectedPlan();

        if (chargingPlan == null) {
            return null;
        }

        return chargingPlan.getPowerInformation();
    }
}
