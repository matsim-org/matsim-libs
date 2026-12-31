package org.matsim.contrib.ev.strategic.v2g;

import java.util.function.DoubleUnaryOperator;
import java.util.function.Supplier;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ManagedChargingTariff;

import com.google.common.base.Preconditions;

/**
 * A flat, iteration-lagged tariff on net delivered energy (feeding earns the same
 * unit-price credit). Only realized grid purchases and sales determine its next
 * price. Updating the price is deliberately separate from recording events.
 */
public final class V2GChargingTariff implements ManagedChargingTariff {
    private final Id<ChargingTariff> id;
    private final V2GMembership membership;
    private final double minimumProfitMargin;
    private final double minimumPrice_kWh;
    private double price_kWh;
    private double purchasingCost;
    private double feedingRevenue;
    private double netDeliveredEnergy;
    private final Supplier<V2GOperator> operator;
    private final TimeSequence<Double> maximumChargingPower_W;

    public V2GChargingTariff(V2GOperatorParameters parameters, V2GMembership membership) {
        this(parameters, membership, null);
    }

    public V2GChargingTariff(V2GOperatorParameters parameters, V2GMembership membership, Supplier<V2GOperator> operator) {
        this.id = Id.create("v2g:" + parameters.getOperatorId(), ChargingTariff.class);
        this.membership = membership;
        this.minimumProfitMargin = parameters.getMinimumProfitMargin();
        this.minimumPrice_kWh = parameters.getMinimumPrice_kWh();
        this.price_kWh = Math.max(minimumPrice_kWh, parameters.getInitialPrice_kWh());
        this.operator = operator;
        this.maximumChargingPower_W = parameters.getMaximumChargingPower_kW().map(p -> p * 1000.0);
    }

    @Override
    public ChargingStrategy createChargingStrategy(Person person, ElectricVehicle vehicle, Charger charger,
            DoubleUnaryOperator departureEnergyAtStart, DoubleUnaryOperator estimatedEndTime) {
        Preconditions.checkArgument(checkAvailability(person.getId(), charger.getId()), "not a V2G member/charger pair");
        Preconditions.checkState(operator != null, "V2G tariff has no dispatch service");
        return operator.get().createChargingStrategy(person, vehicle, charger, estimatedEndTime, departureEnergyAtStart);
    }

    @Override
    public TimeSequence<Double> getMaximumChargingPower_W(Id<Person> personId, Id<Charger> chargerId) {
        Preconditions.checkArgument(checkAvailability(personId, chargerId), "not a V2G member/charger pair");
        return maximumChargingPower_W;
    }

    @Override
    public Id<ChargingTariff> getId() {
        return id;
    }

    @Override
    public boolean checkAvailability(Id<Person> personId, Id<Charger> chargerId) {
        return membership.contains(personId, chargerId);
    }

    @Override
    public synchronized TimeSequence<Double> getChargingPrice_kWh(Id<Person> personId, Id<Charger> chargerId) {
        Preconditions.checkArgument(checkAvailability(personId, chargerId), "not a V2G member/charger pair");
        return TimeSequence.of(price_kWh);
    }

    @Override
    public synchronized double calculateChargingCost(Id<Person> personId, Id<Charger> chargerId,
            double startTime, double endTime, TimeSequence<Double> power_W) {
        Preconditions.checkArgument(checkAvailability(personId, chargerId), "not a V2G member/charger pair");
        // Like the existing tariff helper, include the entire last applied EV tick.
        double energyEndTime = power_W.empty() ? endTime
                : Math.max(endTime, power_W.at(power_W.size() - 1).time());
        if (energyEndTime <= startTime) {
            return 0.0;
        }
        double energy = power_W.slots(startTime, energyEndTime).stream()
                .mapToDouble(s -> s.duration() * s.value()).sum();
        return energy / EvUnits.J_PER_kWh * price_kWh;
    }

    @Override
    public double calculateReservationCost(Id<Person> personId, Id<Charger> chargerId, double duration) {
        return 0.0;
    }

    synchronized void record(double energy, double gridCostOrRevenue) {
        netDeliveredEnergy += energy;
        if (energy >= 0.0) {
            purchasingCost += gridCostOrRevenue;
        } else {
            feedingRevenue += gridCostOrRevenue;
        }
    }

    /** Returns false if a volumetric cost-covering price cannot be calculated. */
    public synchronized boolean updatePrice() {
        if (netDeliveredEnergy <= 1e-3) {
            return false; // retain the previous price; expose unrecovered cost in Statistics
        }
        double nextPrice = Math.max(minimumPrice_kWh,
                minimumProfitMargin * Math.max(0.0, purchasingCost - feedingRevenue)
                        / (netDeliveredEnergy / EvUnits.J_PER_kWh));
        Preconditions.checkState(Double.isFinite(nextPrice), "non-finite V2G tariff price");
        price_kWh = nextPrice;
        return true;
    }

    synchronized void resetAccounting() {
        purchasingCost = 0.0;
        feedingRevenue = 0.0;
        netDeliveredEnergy = 0.0;
    }

    public synchronized Statistics getStatistics() {
        return new Statistics(purchasingCost, feedingRevenue, netDeliveredEnergy, price_kWh);
    }

    public record Statistics(double purchasingCost, double feedingRevenue, double netDeliveredEnergy,
            double price_kWh) {
    }
}
