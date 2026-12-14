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

import java.util.stream.Stream;

import org.matsim.contrib.ev.charging.ChargingLogic.ChargingVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;

/**
 * TODO Does not include future energy demand (e.g. AUX for plugged/queued vehs)
 *
 * @author michalm
 */
public class ChargingEstimations {
	// TODO overestimates for short queues!!! (which is often the case for more advanced dispatch strategies)
	public static double estimateMaxWaitTimeForNextVehicle(Charger charger, double now) {
		if (charger.getLogic().getPluggedVehicles().size() < charger.getPlugCount()) {
			return 0;
		}
		return ChargingEstimations.estimateTotalTimeToCharge(charger.getLogic(), now) / charger.getPlugCount();
	}

	public static double estimateTotalTimeToCharge(ChargingLogic logic, double now) {
		return estimateTotalTimeToCharge(Stream.concat(logic.getPluggedVehicles().stream(), logic.getQueuedVehicles().stream()), now);
	}

	public static double estimateTotalEnergyToCharge(ChargingLogic logic, double now) {
		return estimateTotalEnergyToCharge(Stream.concat(logic.getPluggedVehicles().stream(), logic.getQueuedVehicles().stream()), now);
	}

	public static double estimateTotalTimeToCharge(Stream<ChargingVehicle> vehicles, double now) {
		return vehicles.map(ChargingVehicle::strategy).mapToDouble(s -> {
			return s.calcRemainingTimeToCharge(now);
		}).sum();
	}

	public static double estimateTotalEnergyToCharge(Stream<ChargingVehicle> vehicles, double now) {
		return vehicles.map(ChargingVehicle::strategy).mapToDouble(s -> {
			return s.calcRemainingEnergyToCharge(now);
		}).sum();
	}
}
