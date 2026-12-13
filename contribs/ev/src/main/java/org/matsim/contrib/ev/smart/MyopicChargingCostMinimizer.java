package org.matsim.contrib.ev.smart;

import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.IntStream;

import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.TimeSequence;

import com.google.common.base.Preconditions;

/**
 * This optimizer finds the minimum cost trajectory when a vehicle is plugged to a charger.
 * - On a given time interval [start time, end time]
 * - Charging between zero and full power, with a fractional final selected interval
 * - Aligned to charging time steps
 * - Until a minimum given energy is reached
 * - OR a maximum budget is reached
 *
 * The idea is the following: We identify all charging intervals that are covered by the
 * each price slot. The first one starts at or after the given start time, the last relevant
 * charging interval is the one the given end time falls into. For each interval, we calculate
 * the theoretic cost when charging at full power. We then sort the intervals from cheapest
 * to most expensive. We then add increasingly expensive charging intervals until the minimum
 * energy or the maximum budget is reached. If in the last slot we go over the budget or energy
 * constraint, the power for this slot is reduced to exactly reach the constraint boundary.
 */
public class MyopicChargingCostMinimizer {
    private final TimeSequence<Double> price_kWh;
    private final double maximumPower;

    private final double minimumEnergy;
    private final double maximumBudget;

    private final double chargeTimeInterval;

    public MyopicChargingCostMinimizer(
            TimeSequence<Double> price_kWh,
            double maximumPower,
            double minimumEnergy,
            double maximumBudget,
            double chargeTimeInterval) {
        this.price_kWh = price_kWh;
        this.maximumPower = maximumPower;

        this.minimumEnergy = minimumEnergy;
        this.maximumBudget = maximumBudget;

        this.chargeTimeInterval = chargeTimeInterval;

        Preconditions.checkArgument(minimumEnergy >= 0.0);
        Preconditions.checkArgument(maximumBudget >= 0.0);
        Preconditions.checkArgument(chargeTimeInterval >= 0.0);
        Preconditions.checkArgument(maximumPower >= 0.0);

    }

    public TimeSequence<Double> solve(double startEnergy, double startTime, double endTime) {
        if (startEnergy >= minimumEnergy) {
            // nothing to do, we already have enough of energy
            return TimeSequence.empty(0.0);
        }

        // snap start time to next charging interval start
        startTime = Math.ceil(startTime / chargeTimeInterval) * chargeTimeInterval;

        if (startTime >= endTime) {
            // start of next charging interval is after the end time, do nothing
            return TimeSequence.empty(0.0);
        }

        // calculate intervals (we charge at least one, even if vehicle is unplgged
        // during this one)
        int intervals = (int) Math.ceil((endTime - startTime) / chargeTimeInterval);

        // prepare list of costs slots: they define how much the user needs to pay if
        // the vehicle is plugged
        // with the given power during the full charging interval
        double[] cost = new double[intervals];

        for (var slot : price_kWh.slots(startTime, startTime + intervals * chargeTimeInterval)) {
            // find the first cost index that is covered by this price slot
            int startIndex = (int) Math.floor((slot.start() - startTime) / chargeTimeInterval);

            // find the last cost index that is covered by this price slot
            int endIndex = (int) Math.ceil((slot.end() - startTime) / chargeTimeInterval) - 1;

            if (startIndex == endIndex) {
                // slot is covered fully by one interval
                cost[startIndex] += slot.duration() * maximumPower * slot.value() / EvUnits.J_PER_kWh;
            } else {
                // contribution in the first covered interval
                double startDuration = startTime + (startIndex + 1) * chargeTimeInterval - slot.start();
                Preconditions.checkState(startDuration >= 0.0 && startDuration <= chargeTimeInterval);
                cost[startIndex] += startDuration * maximumPower * slot.value() / EvUnits.J_PER_kWh;

                // contribution in the last covered interval
                double endDuration = slot.end() - (startTime + endIndex * chargeTimeInterval);
                Preconditions.checkState(endDuration >= 0.0 && endDuration <= chargeTimeInterval);
                cost[endIndex] += endDuration * maximumPower  * slot.value() / EvUnits.J_PER_kWh;

                // fully covered intervals
                for (int coveredIndex = startIndex + 1; coveredIndex < endIndex; coveredIndex++) {
                    cost[coveredIndex] += chargeTimeInterval * maximumPower * slot.value() / EvUnits.J_PER_kWh;
                }
            }
        }

        // sort intervals by cost, cheapest interval first
        Integer[] sequence = IntStream.range(0, intervals).boxed().toArray(Integer[]::new);
        Arrays.sort(sequence, Comparator.comparingDouble(k -> cost[k]));

        // construct power sequence
        TimeSequence.SlotBuilder<Double> active = TimeSequence.slotBuilder(0.0);

        double cumulativeCost = 0.0;
        double currentEnergy = startEnergy;

        for (int nextIndex : sequence) {
            double fraction = 1.0;

            if (cumulativeCost + cost[nextIndex] > maximumBudget) {
                fraction = Math.min(fraction, (maximumBudget - cumulativeCost) / cost[nextIndex]);
            }

            if (currentEnergy + chargeTimeInterval * maximumPower > minimumEnergy) {
                fraction = Math.min(fraction, (minimumEnergy - currentEnergy) / (chargeTimeInterval * maximumPower));
            }

            active.slot( //
                    startTime + nextIndex * chargeTimeInterval, //
                    startTime + (nextIndex + 1) * chargeTimeInterval, //
                    maximumPower * fraction);

            currentEnergy += fraction * chargeTimeInterval * maximumPower;
            cumulativeCost += fraction * cost[nextIndex];

            if (fraction < 1.0 || currentEnergy >= minimumEnergy) {
                break; // stop, we reached the energy boundary
            }
        }

        return active.build();
    }
}
