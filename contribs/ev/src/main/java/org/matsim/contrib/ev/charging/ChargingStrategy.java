/* *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2018 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

package org.matsim.contrib.ev.charging;

import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;

/**
 * This class handles the interaction between a vehicle and the charger. In particular,
 * it can modulate the power with which the vehicle is charging and manages how much
 * energy should be transmitted in every time step.
 *
 * Note that the ChargingStrategy interface may be queried for future points in time
 * to provide an estimate starting from that time.
 *
 * @author michalm
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public interface ChargingStrategy {
	/**
	 * Returns whether charging has finished.
	 *
	 * TODO: Would like to get rid of this and plug / unplug vehicles explicitly from chargers.
	 *
	 * @param now Current time
	 */
	boolean isChargingCompleted(double now);

	/**
	 * Calculates the remaining energy that the vehicle would like to charge _in the current time step_
	 *
	 * TODO: Can we get rid of this? Should be outsourced somehow.
	 *
	 * @param now Current time
	 */
	double calcRemainingEnergyToCharge(double now);

	/**
	 * Calculates the remaining time to fully charge the vehicle
	 *
	 * TODO: Can we get rid of this? All other functions are myopic
	 *
	 * @param startTime Time from which the remaining time will be estimated
	 */
	double calcRemainingTimeToCharge(double startTime);

	/**
	* Returns the power with which the vehicle is supposed to charge in the
	* interval [now, now + time step). Note that the charging power remains
	* constant within this interval!
	* Positive power charges the vehicle; negative power feeds energy from the
	* vehicle to the infrastructure. Execution applies battery, vehicle, and
	* infrastructure limits to the requested transfer.
	*
	* @param now Current time.
	* @param chargeTimeStep The time step on which charging is simulated.
	* @return power in W
	*/
	double getPower(double now, double chargeTimeStep);

	/**
	 * Creates a ChargingStrategy. This usually happens when a vehicle is planning to make use of a charger
	 * or at latest when it is being plugged.
	 */
	static public interface Factory {
		/**
		 * Creates a ChargingStrategy that defines the interaction between vehicle and charger.
		 *
		 * @param startTime Expected time when charging will start (but definition may vary dependent on use case)
		 * @param charger Charger to which the vehicle will be connected
		 * @param ev Electric vehicle for which to create the strategy
		 */
		ChargingStrategy createStrategy(double startTime, ChargerSpecification charger, ElectricVehicle ev);
	}
}
