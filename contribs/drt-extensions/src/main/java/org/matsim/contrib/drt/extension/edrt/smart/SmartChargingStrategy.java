package org.matsim.contrib.drt.extension.edrt.smart;

import org.matsim.contrib.ev.charging.ChargeUpToMaxSocStrategy;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.smart.MyopicChargingCostMinimizer;

import com.google.common.base.Preconditions;

/**
 * Charging strategy that reacts to a given sequence of prices throghout the
 * day.
 * The vehicles either charge with full power or not, within one task where the
 * vehicle is plugged, until the maximum soc is reached.
 *
 * The base duration of the charging task is determined by calculating the
 * minimum
 * time required for charging at full power up to a given maximum SoC. However,
 * this
 * would mean that the vehicle is forced to accept any price.
 *
 * An absolute and relative charging slack are introduced which extend this
 * duration
 * in order to allow for charging flexibility.
 */
public class SmartChargingStrategy implements ChargingStrategy {
    private final ElectricVehicle vehicle;
    private final MyopicChargingCostMinimizer minimizer;
    private final double plannedDuration;
    private final double targetEnergy;

    private TimeSequence<Double> schedule_W;
    private double endTime = Double.POSITIVE_INFINITY;

    public SmartChargingStrategy(ElectricVehicle vehicle, MyopicChargingCostMinimizer minimizer, double plannedDuration,
            double targetEnergy) {
        this.vehicle = vehicle;
        this.minimizer = minimizer;
        this.plannedDuration = plannedDuration;
        this.targetEnergy = targetEnergy;
    }

    @Override
    public boolean isChargingCompleted(double now) {
        prepare(now);
        return now >= endTime;
    }

    @Override
    public double calcRemainingEnergyToCharge(double now) {
        prepare(now);
        return Math.max(0.0, targetEnergy - vehicle.getBattery().getCharge());
    }

    @Override
    public double calcRemainingTimeToCharge(double now) {
        prepare(now);
        return Math.max(0.0, endTime - now);
    }

    @Override
    public double getPower(double now, double chargeTimeStep) {
        prepare(now);
        return schedule_W.at(now);
    }

    private void prepare(double now) {
        if (this.schedule_W == null) {
            // fix the end time based on the planned charging duration
            this.endTime = now + plannedDuration;

            // generate the charging schedule based on cost minimization
            double startEnergy = vehicle.getBattery().getCharge();
            this.schedule_W = minimizer.solve(startEnergy, now, now + plannedDuration);
        }
    }

    static public class Factory implements ChargingStrategy.Factory {
        private final TimeSequence<Double> price_kWh;
        private final double maximumSoc;
        private final double chargeTimeStep;

        private final double absoluteSlack;
        private final double relativeSlack;

        public Factory(TimeSequence<Double> price_kWh, double maximumSoc, double chargeTimeStep,
                double absoluteSlack, double relativeSlack) {
            this.price_kWh = price_kWh;
            this.maximumSoc = maximumSoc;
            this.chargeTimeStep = chargeTimeStep;
            this.absoluteSlack = absoluteSlack;
            this.relativeSlack = relativeSlack;
        }

        @Override
        public ChargingStrategy createStrategy(double startTime, ChargerSpecification charger, ElectricVehicle ev) {
            double maximumSoc = ChargeUpToMaxSocStrategy.getMaximumSoc(ev.getVehicleSpecification().getMatsimVehicle(),
                    this.maximumSoc);
            double maximumPower = ev.getChargingPower().calcChargingPower(charger);

            double currentEnergy = ev.getBattery().getCharge();
            double targetEnergy = maximumSoc * ev.getBattery().getCapacity();

            // calculate minimum duration
            double chargeableEnergy = Math.max(0.0, targetEnergy - currentEnergy);
            double plannedDuration = Math.max(0.0, chargeableEnergy / maximumPower);

            // apply slack
            if (chargeableEnergy > 0.0) {
                plannedDuration *= relativeSlack;
                plannedDuration += absoluteSlack;
            }

            // set up the minimizer, will be executed upon first power request
            MyopicChargingCostMinimizer minimizer = new MyopicChargingCostMinimizer(price_kWh, maximumPower,
                    targetEnergy, Double.POSITIVE_INFINITY, chargeTimeStep);

            return new SmartChargingStrategy(ev, minimizer, plannedDuration, targetEnergy);
        }
    }
}
