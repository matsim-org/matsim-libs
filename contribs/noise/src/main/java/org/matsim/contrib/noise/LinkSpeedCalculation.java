/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2015 by the members listed in the COPYING,        *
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

/**
 *
 */
package org.matsim.contrib.noise;

import java.util.HashMap;
import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.events.handler.LinkEnterEventHandler;
import org.matsim.api.core.v01.events.handler.LinkLeaveEventHandler;
import org.matsim.api.core.v01.events.handler.VehicleLeavesTrafficEventHandler;
import org.matsim.vehicles.Vehicle;

import com.google.inject.Inject;

/**
 * @author ikaddoura
 *
 */
final class LinkSpeedCalculation implements LinkEnterEventHandler, LinkLeaveEventHandler, VehicleLeavesTrafficEventHandler {

    @Inject
    private NoiseContext noiseContext;

    @Inject
    private NoiseVehicleIdentifier vehicleIdentifier;

    private Map<Id<Vehicle>, Double> vehicleId2enterTime = new HashMap<>();

    @Override
    public void reset(int iteration) {
        this.vehicleId2enterTime.clear();
    }

    @Override
    public void handleEvent(LinkLeaveEvent event) {

        if (this.vehicleId2enterTime.get(event.getVehicleId()) != null) {
            NoiseLink noiseLink = this.noiseContext.getNoiseLinks().get(event.getLinkId());

            double travelTime = event.getTime() - this.vehicleId2enterTime.get(event.getVehicleId());

			final NoiseVehicleType id = vehicleIdentifier.identifyVehicle(event.getVehicleId());

			if (noiseLink != null) {
				double travelTimeSum = noiseLink.getTravelTime_sec(id) + travelTime;
				noiseLink.setTravelTime(id, travelTimeSum);
				noiseLink.addLeavingAgent(id);

			} else {
				noiseLink = new NoiseLink(event.getLinkId());
				noiseLink.setTravelTime(id, travelTime);
				noiseLink.addLeavingAgent(id);
				this.noiseContext.getNoiseLinks().put(event.getLinkId(), noiseLink);
			}
        } else {
            // the person has just departed, don't count this vehicle
        }
    }

    @Override
    public void handleEvent(VehicleLeavesTrafficEvent event) {
        // the vehicle has arrived and is no longer traveling. Without this, the time it is parked on the link
        // would be counted as travel time when it departs again and leaves the link.
        this.vehicleId2enterTime.remove(event.getVehicleId());
    }

    @Override
    public void handleEvent(LinkEnterEvent event) {
        // the person has entered the link, store the time
        this.vehicleId2enterTime.put(event.getVehicleId(), event.getTime());
    }

    public void setNoiseContext(NoiseContext noiseContext) {
        this.noiseContext = noiseContext;
    }

}
