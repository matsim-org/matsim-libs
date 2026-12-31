package org.matsim.contrib.ev.strategic.tariff;

import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.TimeSequence;

public class ChargingCostHelper {
    static public double calculateChargingCost(double startTime, double endTime, TimeSequence<Double> power_W,
            TimeSequence<Double> chargingPrice_kWh) {
        double energyEndTime = power_W.empty() ? endTime
                : Math.max(endTime, power_W.at(power_W.size() - 1).time());

        return chargingPrice_kWh != null ? TimeSequence
                .fold(power_W, chargingPrice_kWh).slots(startTime, energyEndTime).stream().mapToDouble(s -> {
                    double _energy_kWh = EvUnits.J_to_kWh(s.duration() * s.value().first()); // first = power_W
                    return Math.max(0.0, _energy_kWh) * s.value().second(); // second = EUR / kWh
                }).sum() : 0.0;
    }
}
