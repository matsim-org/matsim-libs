package org.matsim.contrib.ev.strategic.power;

import java.util.function.DoubleUnaryOperator;

import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.smart.MyopicChargingCostMinimizer;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.HasChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ManagedChargingTariff;
import org.matsim.contrib.ev.withinday.ChargingSlot;

/** Executes customer session targets through either a managed service or local optimization. */
class ChargingStrategyResolver {
    private final ChargingTariffRegistry tariffRegistry;
    private final double chargeTimeStep;

    ChargingStrategyResolver(ChargingTariffRegistry tariffRegistry, double chargeTimeStep) {
        this.tariffRegistry = tariffRegistry;
        this.chargeTimeStep = chargeTimeStep;
    }

    /** Targets are resolved lazily; departure estimates may be queried repeatedly at dispatch time. */
    ChargingStrategy resolve(Person person, ElectricVehicle vehicle, ChargingSlot slot,
            DoubleUnaryOperator targetEnergy, DoubleUnaryOperator estimatedEndTime) {
        var tariff = tariffRegistry.getTariff(((HasChargingTariff) slot).getTariffId());
        if (tariff instanceof ManagedChargingTariff managed) {
            return managed.createChargingStrategy(person, vehicle, slot.getCharger(), targetEnergy, estimatedEndTime);
        }

        return new ScheduleBasedChargingStrategy(now -> {
            double target = targetEnergy.applyAsDouble(now);
            double maximumPower = vehicle.getChargingPower().calcChargingPower(slot.getCharger().getSpecification());
            var price = tariff.getChargingPrice_kWh(person.getId(), slot.getCharger().getId());
            var minimizer = new MyopicChargingCostMinimizer(price, maximumPower, target,
                    Double.POSITIVE_INFINITY, chargeTimeStep);
            return minimizer.solve(vehicle.getBattery().getCharge(), now, estimatedEndTime.applyAsDouble(now));
        }, chargeTimeStep);
    }
}
