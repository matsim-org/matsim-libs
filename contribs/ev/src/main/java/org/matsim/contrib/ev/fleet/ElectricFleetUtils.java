/*
 * *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2022 by the members listed in the COPYING,        *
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
 * *********************************************************************** *
 */

package org.matsim.contrib.ev.fleet;

import com.google.common.base.Preconditions;
import org.matsim.contrib.ev.charging.ChargingPower;
import org.matsim.contrib.ev.discharging.AuxEnergyConsumption;
import org.matsim.contrib.ev.discharging.DriveEnergyConsumption;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureUtils;
import org.matsim.vehicles.*;

import java.util.Collection;
import java.util.Objects;

public final class ElectricFleetUtils {
	public static final String EV_ENGINE_HBEFA_TECHNOLOGY = "electricity";
	public static final String INITIAL_SOC = "initialSoc";// in [0, 1]
	public static final String CHARGER_TYPES = "chargerTypes";
	public static final String MAXIMUM_FEEDING_POWER_W = "maximumFeedingPower_W";
	private static final String INITIAL_ENERGY_kWh = "initialEnergyInKWh";

	private ElectricFleetUtils() {} // do not instantiate

	/** Maximum vehicle power exported through a charger, in W; zero disables feeding. */
	public static void setMaximumFeedingPower(Vehicle vehicle, double power_W) {
		checkFeedingPower(vehicle, power_W);
		vehicle.getAttributes().putAttribute(MAXIMUM_FEEDING_POWER_W, power_W);
	}

	/** Returns the explicit vehicle feeding limit in W, or null for the legacy charging-power fallback. */
	public static Double getMaximumFeedingPower(Vehicle vehicle) {
		Object value = vehicle.getAttributes().getAttribute(MAXIMUM_FEEDING_POWER_W);
		if (value == null) {
			return null;
		}
		Preconditions.checkArgument(value instanceof Number, "Expected numeric %s for vehicle %s",
				MAXIMUM_FEEDING_POWER_W, vehicle.getId());
		double power = ((Number) value).doubleValue();
		checkFeedingPower(vehicle, power);
		return power;
	}

	private static void checkFeedingPower(Vehicle vehicle, double power) {
		Preconditions.checkArgument(Double.isFinite(power) && power >= 0.0,
				"Invalid %s for vehicle %s: %s", MAXIMUM_FEEDING_POWER_W, vehicle.getId(), power);
	}

	/**
	 * Effective feeding power in W, limited independently by vehicle and plug.
	 * Without an explicit vehicle limit, retain the legacy charging-power approximation.
	 * An explicit feeding limit is not constrained by charging power or its SoC curve.
	 */
	public static double calculateMaximumFeedingPower(ElectricVehicle vehicle, ChargerSpecification charger) {
		Vehicle matsimVehicle = vehicle.getVehicleSpecification().getMatsimVehicle();
		Double configured = getMaximumFeedingPower(matsimVehicle);
		double vehiclePower = configured == null ? vehicle.getChargingPower().calcChargingPower(charger) : configured;
		checkFeedingPower(matsimVehicle, vehiclePower);
		return Math.min(vehiclePower, ChargingInfrastructureUtils.getFeedingPlugPower(charger));
	}

	/**
	 * Sets the state of charge at the beginning of the simulation for the vehicle.
	 * The value must be provided in the range [0, 1].
	 */
	public static void setInitialSoc(Vehicle vehicle, double initialSoc) {
		Preconditions.checkArgument(initialSoc >= 0 && initialSoc <= 1,
			"Trying to set invalid initialSoc value for vehicle: %s. Please provide a value in [0, 1] or batteryCapacity of ", vehicle.getId());
		vehicle.getAttributes().putAttribute(INITIAL_SOC, initialSoc);
	}

	/**
	 * Sets the charger types the vehicle type is compatible with.
	 */
	public static void setChargerTypes(VehicleType vehicleType, Collection<String> chargerTypes) {
		vehicleType.getEngineInformation().getAttributes().putAttribute(CHARGER_TYPES, chargerTypes);
	}

	/**
	 * Changes the attribute of the vehicle type's engine information such that the vehicle type is considered to be electric (by the EV contrib).
	 */
	public static void setElectricVehicleType(VehicleType vehicleType) {
		VehicleUtils.setHbefaTechnology(vehicleType.getEngineInformation(), EV_ENGINE_HBEFA_TECHNOLOGY);
	}

	public static void run(String file) {
		var vehicles = VehicleUtils.createVehiclesContainer();
		var reader = new MatsimVehicleReader(vehicles);
		reader.readFile(file);

		for (var v : vehicles.getVehicles().values()) {
			double battery_kWh = VehicleUtils.getEnergyCapacity(v.getType().getEngineInformation());
			double initial_kWh = (double) v.getAttributes().getAttribute(INITIAL_ENERGY_kWh);
			double initial_soc = initial_kWh / battery_kWh;
			v.getAttributes().removeAttribute(INITIAL_ENERGY_kWh);
			v.getAttributes().putAttribute(INITIAL_SOC, initial_soc);
		}

		var writer = new MatsimVehicleWriter(vehicles);
		writer.writeFile(file);
	}

	public static ElectricVehicle create(ElectricVehicleSpecification vehicleSpecification,
	                                     DriveEnergyConsumption.Factory driveFactory, AuxEnergyConsumption.Factory auxFactory,
	                                     ChargingPower.Factory chargingFactory) {
		ElectricVehicleDefaultImpl ev = new ElectricVehicleDefaultImpl(vehicleSpecification);
		ev.driveEnergyConsumption = Objects.requireNonNull(driveFactory.create(ev));
		ev.auxEnergyConsumption = Objects.requireNonNull(auxFactory.create(ev));
		ev.chargingPower = Objects.requireNonNull(chargingFactory.create(ev));
		return ev;
	}

	public static void createAndAddVehicleSpecificationsFromMatsimVehicles(ElectricFleetSpecification fleetSpecification, Collection<Vehicle> vehicles) {
		vehicles.stream()
			.filter(vehicle -> isElectricVehicleType(vehicle.getType()))
			.map(ElectricVehicleSpecificationDefaultImpl::new)
			.forEach(fleetSpecification::addVehicleSpecification);
	}

	public static ElectricVehicleSpecification createElectricVehicleSpecificationDefaultImpl(Vehicle matsimVehicle) {
		return new ElectricVehicleSpecificationDefaultImpl(matsimVehicle);
	}

	public static boolean isElectricVehicleType(VehicleType vehicleType) {
		var engineInformation = vehicleType.getEngineInformation();
		var hbefaTechnology = VehicleUtils.getHbefaTechnology(engineInformation);
		return EV_ENGINE_HBEFA_TECHNOLOGY.equals(hbefaTechnology);
	}
}
