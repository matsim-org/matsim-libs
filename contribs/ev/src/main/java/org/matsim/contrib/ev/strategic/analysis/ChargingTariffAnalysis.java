package org.matsim.contrib.ev.strategic.analysis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.reservation.AdvanceReservationEvent;
import org.matsim.contrib.ev.strategic.tariff.ChargingCostListener;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.vehicles.Vehicle;

/**
 * Collects realized energy and customer expenditure at billing time. In particular,
 * no costs are recalculated after V2G tariffs update their iteration-lagged prices.
 * Methods are synchronized because billing and V2G dispatch may run on different partitions.
 */
public final class ChargingTariffAnalysis implements ChargingCostListener {
    public record SessionKey(Id<Vehicle> vehicleId, Id<Charger> chargerId, double startTime) {
    }

    public record Session(SessionKey key, Id<Person> personId, Id<ChargingTariff> tariffId,
            double endTime, double importEnergy_kWh, double exportEnergy_kWh, double expenditure) {
    }

    public record GridKey(String operatorId, Id<ChargingTariff> tariffId) {
    }

    public static final class Statistics {
        private double importEnergy_kWh;
        private double exportEnergy_kWh;
        private double expenditure;
        private double purchasingCost;
        private double feedingRevenue;

        public double importEnergy_kWh() { return importEnergy_kWh; }
        public double exportEnergy_kWh() { return exportEnergy_kWh; }
        public double expenditure() { return expenditure; }
        public double purchasingCost() { return purchasingCost; }
        public double feedingRevenue() { return feedingRevenue; }

        private void addEnergy(double energy_kWh) {
            importEnergy_kWh += Math.max(0.0, energy_kWh);
            exportEnergy_kWh += Math.max(0.0, -energy_kWh);
        }

        public void add(Statistics other) {
            importEnergy_kWh += other.importEnergy_kWh;
            exportEnergy_kWh += other.exportEnergy_kWh;
            expenditure += other.expenditure;
            purchasingCost += other.purchasingCost;
            feedingRevenue += other.feedingRevenue;
        }
    }

    private final double interval;
    private final double chargeTimeStep;
    private final Map<SessionKey, Session> sessions = new HashMap<>();
    private final Map<Id<ChargingTariff>, Map<Long, Statistics>> tariffs = new HashMap<>();
    private final Map<GridKey, Map<Long, Statistics>> grid = new HashMap<>();
    private double endTime;
    private long lastBin;

    public ChargingTariffAnalysis(StrategicChargingConfigGroup config, double chargeTimeStep) {
        config.checkAnalysisInterval(chargeTimeStep);
        this.interval = config.getAnalysisInterval();
        this.chargeTimeStep = chargeTimeStep;
    }

    public synchronized void reset() {
        sessions.clear();
        tariffs.clear();
        grid.clear();
        endTime = 0.0;
        lastBin = 0;
    }

    @Override
    public synchronized void recordChargingCost(Id<Person> personId, Id<Vehicle> vehicleId, Id<Charger> chargerId,
            ChargingTariff tariff, double startTime, double endTime, TimeSequence<Double> power_W, double cost) {
        double energyEndTime = power_W.last().map(p -> Math.max(endTime, p.time())).orElse(endTime);
        this.endTime = Math.max(this.endTime, energyEndTime);
        Map<Long, Statistics> profile = tariffs.computeIfAbsent(tariff.getId(), id -> new HashMap<>());
        double previousCost = 0.0;
        double imported = 0.0;
        double exported = 0.0;
        // Even a zero-duration session may incur a connection fee.
        long first = bin(startTime);
        long last = Math.max(first, (long) Math.ceil(energyEndTime / interval) - 1);
        lastBin = Math.max(lastBin, last);
        for (long bin = first; bin <= last; bin++) {
            double stop = Math.min(energyEndTime, (bin + 1) * interval);
            Statistics item = profile.computeIfAbsent(bin, b -> new Statistics());
            for (var slot : power_W.slots(Math.max(startTime, bin * interval), stop)) {
                double energy = slot.duration() * slot.value() / EvUnits.J_PER_kWh;
                item.addEnergy(energy);
                imported += Math.max(0.0, energy);
                exported += Math.max(0.0, -energy);
            }
            // Differences of cumulative bills preserve connection fees, blocking thresholds,
            // time-varying prices and custom tariffs, unlike billing each bin as a new session.
            // Trim the power sequence as the tariff helper includes its entire last EV tick.
            double cumulativeCost = cost;
            if (bin != last) {
                var prefix = new ArrayList<>(power_W.until(stop).toList());
                prefix.add(new TimeSequence.Breakpoint<>(stop, 0.0));
                cumulativeCost = tariff.calculateChargingCost(personId, chargerId, startTime,
                        Math.min(endTime, stop), TimeSequence.of(prefix, power_W.baseValue()));
            }
            item.expenditure += cumulativeCost - previousCost;
            previousCost = cumulativeCost;
        }
        var key = new SessionKey(vehicleId, chargerId, startTime);
        sessions.put(key, new Session(key, personId, tariff.getId(), endTime, imported, exported, cost));
    }

    @Override
    public synchronized void recordReservationCost(AdvanceReservationEvent event, double cost) {
        tariffs.computeIfAbsent(event.getTariffId(), id -> new HashMap<>())
                .computeIfAbsent(bin(event.getTime()), b -> new Statistics()).expenditure += cost;
        endTime = Math.max(endTime, event.getTime());
        lastBin = Math.max(lastBin, bin(event.getTime()));
    }

    /** Called only for transfers acknowledged by the operator's pending-dispatch accounting. */
    public synchronized void recordGridTransfer(String operatorId, Id<ChargingTariff> tariffId,
            double time, double energy_J, double costOrRevenue) {
        Statistics item = grid.computeIfAbsent(new GridKey(operatorId, tariffId), id -> new HashMap<>())
                .computeIfAbsent(bin(time), b -> new Statistics());
        item.addEnergy(energy_J / EvUnits.J_PER_kWh);
        if (energy_J >= 0.0) {
            item.purchasingCost += costOrRevenue;
        } else {
            item.feedingRevenue += costOrRevenue;
        }
        endTime = Math.max(endTime, time + chargeTimeStep);
    }

    @Override
    public synchronized void finishCosts(double simulationEndTime) {
        endTime = Math.max(endTime, simulationEndTime);
    }

    private long bin(double time) {
        return (long) Math.floor(time / interval);
    }

    public double getInterval() { return interval; }
    public long getBinCount() { return Math.max(lastBin + 1, (long) Math.ceil(endTime / interval)); }
    public Map<SessionKey, Session> getSessions() { return Map.copyOf(sessions); }
    public Map<Id<ChargingTariff>, Map<Long, Statistics>> getTariffs() { return tariffs; }
    public Map<GridKey, Map<Long, Statistics>> getGrid() { return grid; }
}
