package org.matsim.contrib.ev.charging;

import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;

/**
 * This interface decides how much power a charger can still provide and at
 * which speed. In a way it is the "charger perspective" while ChargingPower is
 * the "vehicle perspective". For historical reasons, the interfaces (more the
 * latter) have a bit ambiguous names.
 */
public interface ChargerPower {
    interface Factory {
        ChargerPower create(ChargerSpecification charger);
    }

    /**
     * a vehicle is plugged to the charger
     */
    void plugVehicle(double now, ElectricVehicle vehicle);

    /**
     * a vehicle is unplugged from the charger
     */
    void unplugVehicle(double now, ElectricVehicle vehicle);

    /**
     * returns the maximum energy that can be given by the charger
     */
    double calcMaximumEnergyToCharge(double now, ElectricVehicle vehicle);

    /**
     * returns the maximum energy that can be received by the charger
     *
     * Convention: the energy is positive!
     */
    double calcMaximumEnergyToReceive(double now, ElectricVehicle vehicle);

    /**
     * energy is consumed from the charger
     */
    void consumeEnergy(double energy);

    /**
     * regular update whenever charging is simulated
     */
    void update(double now);
}
