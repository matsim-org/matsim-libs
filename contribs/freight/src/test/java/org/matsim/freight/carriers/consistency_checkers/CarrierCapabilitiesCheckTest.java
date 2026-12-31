/*
 *   *********************************************************************** *
 *   project: org.matsim.*													 *
 *   *********************************************************************** *
 *                                                                           *
 *   copyright       : (C) 2025 by the members listed in the COPYING, 		 *
 *                          LICENSE and WARRANTY file.  					 *
 *   email           : info at matsim dot org   							 *
 *                                                                         	 *
 *   *********************************************************************** *
 *                                                                        	 *
 *     This program is free software; you can redistribute it and/or modify  *
 *      it under the terms of the GNU General Public License as published by *
 *     the Free Software Foundation; either version 2 of the License, or     *
 *     (at your option) any later version.								     *
 *     See also COPYING, LICENSE and WARRANTY file						 	 *
 *                                                                           *
 *   *********************************************************************** *
 */

package org.matsim.freight.carriers.consistency_checkers;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.freight.carriers.*;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import java.util.List;
import java.util.Set;

import static org.matsim.core.config.ConfigUtils.addOrGetModule;
import static org.matsim.freight.carriers.consistency_checkers.CarrierConsistencyCheckers.CheckResult.*;

/**
 * Checks capacities, operating windows, and permitted depot and job links before carrier planning.
 *
 * @author antonstock
 */
public class CarrierCapabilitiesCheckTest {
	private static final String DEPOT_LINK = "i(1,0)";
	private static final String CAR_ONLY_LINK = "i(2,0)";
	private static final String PICKUP_LINK = "i(3,0)";
	private static final String DELIVERY_LINK = "i(5,0)";
	//Please specify wanted logger level here:
	//Level.ERROR -> all log-messages will be displayed as errors in red.
	//Level.WARN -> all log-messages will be displayed as warnings in red.
	//Level.INFO -> all log-messages will be displayed as information in white.
	private final Level lvl = Level.ERROR;

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	/** Checks that sufficient vehicle capacities and operating windows pass the existing checks. */
	@Test
	void CarrierCapabilitiesCheck_passes() {
		Config config = ConfigUtils.createConfig();
		config.network().setInputFile(IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("equil"), "network.xml").toString());
		FreightCarriersConfigGroup freightConfigGroup = addOrGetModule(config, FreightCarriersConfigGroup.class);
		freightConfigGroup.setCarriersFile(utils.getPackageInputDirectory() + "CCTestCarriersShipmentsPASS.xml");
		freightConfigGroup.setCarriersVehicleTypesFile(utils.getPackageInputDirectory() + "CCTestVeh.xml");

		Scenario scenario = ScenarioUtils.loadScenario(config);
		CarriersUtils.loadCarriersAccordingToFreightConfig( scenario );
		Carriers carriers = CarriersUtils.getCarriers(scenario);

		Assertions.assertEquals(CHECK_SUCCESSFUL, CarrierConsistencyCheckers.checkBeforePlanning(carriers, scenario.getNetwork(), lvl),"At least one check failed.");
	}

	/** Checks that insufficient capacities or incompatible operating windows fail the existing checks. */
	@Test
	void CarrierCapabilitiesCheck_fails() {
		Config config = ConfigUtils.createConfig();
		config.network().setInputFile(IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("equil"), "network.xml").toString());
		FreightCarriersConfigGroup freightConfigGroup = addOrGetModule(config, FreightCarriersConfigGroup.class);
		freightConfigGroup.setCarriersFile(utils.getPackageInputDirectory() + "CCTestCarriersShipmentsFAIL.xml");
		freightConfigGroup.setCarriersVehicleTypesFile(utils.getPackageInputDirectory() + "CCTestVeh.xml");

		Scenario scenario = ScenarioUtils.loadScenario(config);
		CarriersUtils.loadCarriersAccordingToFreightConfig( scenario );
		Carriers carriers = CarriersUtils.getCarriers(scenario);

		Assertions.assertEquals(CHECK_FAILED, CarrierConsistencyCheckers.checkBeforePlanning(carriers, scenario.getNetwork(), lvl),"All checks passed.");
	}

	/** Checks that a car-only service link fails for trucks but passes when a car is also available. */
	@Test
	void acceptsServiceAllowedForAtLeastOneVehicleMode() {
		Network network = loadGridNetwork();
		CarrierVehicle truck = createVehicle(TransportMode.truck, DEPOT_LINK);
		Carrier carrier = createCarrier(truck);
		CarriersUtils.addService(carrier, CarrierService.Builder.newInstance(Id.create("service", CarrierService.class),
			Id.createLinkId(CAR_ONLY_LINK), 1).build());

		Assertions.assertEquals(CHECK_FAILED, CarrierConsistencyCheckers.checkBeforePlanning(new Carriers(List.of(carrier)), network, lvl));
		carrier.setCarrierCapabilities(CarrierCapabilities.Builder.newInstance().addVehicle(truck)
			.addVehicle(createVehicle(TransportMode.car, DEPOT_LINK)).build());
		Assertions.assertEquals(CHECK_SUCCESSFUL, CarrierConsistencyCheckers.checkBeforePlanning(new Carriers(List.of(carrier)), network, lvl));
	}

	/** Checks that one vehicle's network mode must be allowed on both pickup and delivery links. */
	@Test
	void requiresOneVehicleModeForAllShipmentLinks() {
		Network network = loadGridNetwork();
		Link delivery = network.getLinks().get(Id.createLinkId(DELIVERY_LINK));
		delivery.setAllowedModes(Set.of(TransportMode.truck));
		Carrier carrier = createCarrier(createVehicle(TransportMode.car, DEPOT_LINK), createVehicle(TransportMode.truck, DEPOT_LINK));
		CarriersUtils.addShipment(carrier, CarrierShipment.Builder.newInstance(Id.create("shipment", CarrierShipment.class),
			Id.createLinkId(CAR_ONLY_LINK), delivery.getId(), 1).build());

		Assertions.assertEquals(CHECK_FAILED, CarrierConsistencyCheckers.checkBeforePlanning(new Carriers(List.of(carrier)), network, lvl));
		delivery.setAllowedModes(Set.of(TransportMode.car, TransportMode.truck));
		Assertions.assertEquals(CHECK_SUCCESSFUL, CarrierConsistencyCheckers.checkBeforePlanning(new Carriers(List.of(carrier)), network, lvl));
	}

	/** Checks that every vehicle needs a nonblank network mode, including vehicles not needed for the job. */
	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {" "})
	void rejectsVehiclesWithoutNetworkMode(String mode) {
		Network network = loadGridNetwork();
		CarrierVehicle car = createVehicle(TransportMode.car, DEPOT_LINK);
		car.getType().setNetworkMode(mode);
		Carrier carrier = createCarrier(car, createVehicle(TransportMode.truck, DEPOT_LINK));
		CarriersUtils.addService(carrier, CarrierService.Builder.newInstance(Id.create("service", CarrierService.class),
			Id.createLinkId(PICKUP_LINK), 1).build());

		Carriers carriers = new Carriers(List.of(carrier));
		Assertions.assertEquals(CHECK_FAILED, CarrierConsistencyCheckers.vehicleNetworkModeCheck(carriers, lvl));
		Assertions.assertEquals(CHECK_FAILED, CarrierConsistencyCheckers.checkBeforePlanning(carriers, network, lvl));
		car.getType().setNetworkMode(TransportMode.car);
		Assertions.assertEquals(CHECK_SUCCESSFUL, CarrierConsistencyCheckers.checkBeforePlanning(carriers, network, lvl));
	}

	/** Checks missing or forbidden depot links and missing job links using carriers with jobs. */
	@ParameterizedTest(name = "invalid {0} link: {1}")
	@CsvSource(value = {"depot;missing", "depot;" + CAR_ONLY_LINK, "service;missing", "pickup;missing", "delivery;missing"}, delimiter = ';')
	void rejectsMissingOrForbiddenDepotAndJobLinks(String location, String invalidLink) {
		Carrier carrier = createCarrier(createVehicle(TransportMode.truck, location.equals("depot") ? invalidLink : DEPOT_LINK));
		if (location.equals("depot") || location.equals("service")) {
			CarriersUtils.addService(carrier, CarrierService.Builder.newInstance(Id.create("service", CarrierService.class),
				Id.createLinkId(location.equals("service") ? invalidLink : PICKUP_LINK), 1).build());
		} else {
			CarriersUtils.addShipment(carrier, CarrierShipment.Builder.newInstance(Id.create("shipment", CarrierShipment.class),
				Id.createLinkId(location.equals("pickup") ? invalidLink : PICKUP_LINK),
				Id.createLinkId(location.equals("delivery") ? invalidLink : DELIVERY_LINK), 1).build());
		}
		Network network = loadGridNetwork();
		Assertions.assertEquals(CHECK_FAILED, CarrierConsistencyCheckers.checkBeforePlanning(new Carriers(List.of(carrier)), network, lvl));
	}

	private static Carrier createCarrier(CarrierVehicle... vehicles) {
		Carrier carrier = CarriersUtils.createCarrier(Id.create("carrier", Carrier.class));
		var capabilities = CarrierCapabilities.Builder.newInstance();
		for (CarrierVehicle vehicle : vehicles) {
			capabilities.addVehicle(vehicle);
		}
		carrier.setCarrierCapabilities(capabilities.build());
		return carrier;
	}

	private static CarrierVehicle createVehicle(String mode, String depot) {
		VehicleType type = VehicleUtils.createVehicleType(Id.createVehicleTypeId(mode), mode);
		type.getCapacity().setOther(10);
		return CarrierVehicle.newInstance(Id.createVehicleId(mode + "_" + depot), Id.createLinkId(depot), type);
	}

	private static Network loadGridNetwork() {
		Network network = NetworkUtils.createNetwork();
		new MatsimNetworkReader(network).readURL(IOUtils.extendUrl(
			ExamplesUtils.getTestScenarioURL("freight-chessboard-9x9"), "grid9x9.xml"));
		network.getLinks().values().forEach(link -> link.setAllowedModes(Set.of(TransportMode.car, TransportMode.truck)));
		network.getLinks().get(Id.createLinkId(CAR_ONLY_LINK)).setAllowedModes(Set.of(TransportMode.car));
		return network;
	}
}
