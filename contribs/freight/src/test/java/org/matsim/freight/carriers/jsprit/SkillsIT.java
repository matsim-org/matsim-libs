/*
 *   *********************************************************************** *
 *   project: org.matsim.*
 *   *********************************************************************** *
 *                                                                           *
 *   copyright       : (C)  by the members listed in the COPYING,        *
 *                     LICENSE and WARRANTY file.                            *
 *   email           : info at matsim dot org                                *
 *                                                                           *
 *   *********************************************************************** *
 *                                                                           *
 *     This program is free software; you can redistribute it and/or modify  *
 *     it under the terms of the GNU General Public License as published by  *
 *     the Free Software Foundation; either version 2 of the License, or     *
 *     (at your option) any later version.                                   *
 *     See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                           *
 *   ***********************************************************************
 *
 */
package org.matsim.freight.carriers.jsprit;

import com.graphhopper.jsprit.core.algorithm.VehicleRoutingAlgorithm;
import com.graphhopper.jsprit.core.algorithm.box.Jsprit;
import com.graphhopper.jsprit.core.problem.VehicleRoutingProblem;
import com.graphhopper.jsprit.core.problem.solution.VehicleRoutingProblemSolution;
import com.graphhopper.jsprit.core.reporting.SolutionPrinter;
import com.graphhopper.jsprit.core.util.Solutions;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.misc.Time;
import org.matsim.freight.carriers.*;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.VehicleType;


public class SkillsIT {

	private static final Logger log = LogManager.getLogger(SkillsIT.class);

	@RegisterExtension
	private MatsimTestUtils utils = new MatsimTestUtils();
	private final Id<Link> carrierLocation = Id.createLinkId("i(1,0)");

	@Test
	void testJspritWithDifferentSkillsRequired() {
		/* First test with different skills. */
		Scenario scenario = setupTestScenario();
		addShipmentsRequiringDifferentSkills(scenario);
		VehicleRoutingProblemSolution solutionWithDifferentSkills = null;
		try {
			solutionWithDifferentSkills = generateCarrierPlans(scenario);
		} catch (Exception e) {
			log.error("Exception while running example", e);
			Assertions.fail("Should run integration test without exception.");
		}
		Assertions.assertEquals(2L, solutionWithDifferentSkills.getRoutes().size(), "Wrong number of vehicles.");
		Assertions.assertEquals(2086.9971014492755, solutionWithDifferentSkills.getCost(), MatsimTestUtils.EPSILON, "Wrong carrier score.");
	}

	@Test
	void testJspritWithSameSkillsRequired(){
		/* Test with same skills. */
		Scenario scenario = setupTestScenario();
		addShipmentsRequiringSameSkills(scenario);
		VehicleRoutingProblemSolution solutionWithSameSkills = null;
		try {
			solutionWithSameSkills = generateCarrierPlans(scenario);
		} catch (Exception e) {
			log.error("Exception while running example", e);
			Assertions.fail("Should run integration test without exception.");
		}
		Assertions.assertEquals(1L, solutionWithSameSkills.getRoutes().size(), "Wrong number of vehicles.");
		Assertions.assertEquals(1044.0985507246377, solutionWithSameSkills.getCost(), MatsimTestUtils.EPSILON, "Wrong carrier score.");
	}

	private VehicleRoutingProblemSolution generateCarrierPlans(Scenario scenario) {
		Carrier carrier = CarriersUtils.getCarriers(scenario).getCarriers().get(Id.create("TestCarrier", Carrier.class));
		NetworkBasedTransportCosts networkBasedTransportCosts = NetworkBasedTransportCosts.Builder.newInstance(
				scenario.getNetwork(), carrier.getCarrierCapabilities().getVehicleTypes())
				.setTimeSliceWidth((int) Time.parseTime("00:30:00"))
				.build();
		VehicleRoutingProblem.Builder vrpBuilder = MatsimJspritFactory.createRoutingProblemBuilder(carrier, scenario.getNetwork());
		vrpBuilder.setRoutingCost(networkBasedTransportCosts);
		VehicleRoutingProblem problem = vrpBuilder.build();

		VehicleRoutingAlgorithm algorithm = Jsprit.Builder.newInstance(problem).buildAlgorithm();

		VehicleRoutingProblemSolution solution = Solutions.bestOf(algorithm.searchSolutions());
		CarrierPlan newPlan = MatsimJspritFactory.createPlan(solution);

		NetworkRouter.routePlan(newPlan, networkBasedTransportCosts);
		carrier.addPlan(newPlan);
		SolutionPrinter.print(problem, solution, SolutionPrinter.Print.VERBOSE);

		return solution;
	}

	private Scenario setupTestScenario() {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new MatsimNetworkReader(scenario.getNetwork()).readFile(utils.getClassInputDirectory() + "grid-network.xml");

		Carriers carriers = CarriersUtils.addOrGetCarriers(scenario );
		{
			Carrier carrier = CarriersUtils.createCarrier( Id.create("TestCarrier", Carrier.class));
			{
				CarrierCapabilities.Builder capabilitiesBuilder = CarrierCapabilities.Builder.newInstance();
				capabilitiesBuilder.setFleetSize(CarrierCapabilities.FleetSize.FINITE);


				/* Vehicle type 1. */
				VehicleType typeOne = scenario.getVehicles().getFactory().createVehicleType(Id.create("Type 1", VehicleType.class));
				typeOne.setNetworkMode(TransportMode.car);
				typeOne.getCostInformation().setFixedCost( 1000.0 ).setCostsPerMeter( 0.001 ).setCostsPerSecond( 0.001 ) ;
				typeOne.getCapacity().setOther( 2.0 );
				CarriersUtils.addSkill(typeOne, "skill 1");
				CarrierVehicle vehicleOne = CarrierVehicle.Builder.newInstance(Id.createVehicleId("1"), carrierLocation, typeOne )
						.setEarliestStart(0.0)
						.setLatestEnd(Time.parseTime("24:00:00"))
						.build();
				capabilitiesBuilder.addVehicle(vehicleOne);

				/* Vehicle type 2. */
				VehicleType typeTwo = scenario.getVehicles().getFactory().createVehicleType(Id.create("Type 1", VehicleType.class));
				typeTwo.setNetworkMode(TransportMode.car);
				typeTwo.getCostInformation().setFixedCost( 1000.0 ).setCostsPerMeter( 0.001 ).setCostsPerSecond( 0.001 ) ;
				typeTwo.getCapacity().setOther( 2.0 );
				CarriersUtils.addSkill(typeTwo, "skill 2");
				CarrierVehicle vehicleTwo = CarrierVehicle.Builder.newInstance(Id.createVehicleId("2"), carrierLocation, typeTwo )
						.setEarliestStart(0.0)
						.setLatestEnd(Time.parseTime("24:00:00"))
						.build();
				capabilitiesBuilder.addVehicle(vehicleTwo);

				carrier.setCarrierCapabilities(capabilitiesBuilder.build());
			}
			carriers.addCarrier(carrier);
		}
		return scenario;
	}

	private void addShipmentsRequiringDifferentSkills(Scenario scenario) {
		Carrier carrier = CarriersUtils.getCarriers(scenario).getCarriers().get(Id.create("TestCarrier", Carrier.class));
		CarrierShipment shipmentOne = CarrierShipment.Builder.newInstance(
				Id.create("1", CarrierShipment.class),
				carrierLocation,
				Id.createLinkId("i(10,10)R"),
				1)
				.setPickupStartingTimeWindow(TimeWindow.newInstance(0.0, Time.parseTime("24:00:00")))
				.setPickupDuration(Time.parseTime("00:05:00"))
				.setDeliveryStartingTimeWindow(TimeWindow.newInstance(0.0, Time.parseTime("24:00:00")))
				.setDeliveryDuration(Time.parseTime("00:05:00"))
				.build();
		CarriersUtils.addSkill(shipmentOne, "skill 1");
		CarriersUtils.addShipment(carrier, shipmentOne);

		CarrierShipment shipmentTwo = CarrierShipment.Builder.newInstance(
				Id.create("2", CarrierShipment.class),
				carrierLocation,
				Id.createLinkId("i(10,10)R"),
				1)
				.setPickupStartingTimeWindow(TimeWindow.newInstance(0.0, Time.parseTime("24:00:00")))
				.setPickupDuration(Time.parseTime("00:05:00"))
				.setDeliveryStartingTimeWindow(TimeWindow.newInstance(0.0, Time.parseTime("24:00:00")))
				.setDeliveryDuration(Time.parseTime("00:05:00"))
				.build();
		CarriersUtils.addSkill(shipmentTwo, "skill 2");
		CarriersUtils.addShipment(carrier, shipmentTwo);
	}

	private void addShipmentsRequiringSameSkills(Scenario scenario) {
		Carrier carrier = CarriersUtils.getCarriers(scenario).getCarriers().get(Id.create("TestCarrier", Carrier.class));
		CarrierShipment shipmentOne = CarrierShipment.Builder.newInstance(
				Id.create("1", CarrierShipment.class),
				carrierLocation,
				Id.createLinkId("i(10,10)R"),
				1)
				.setPickupStartingTimeWindow(TimeWindow.newInstance(0.0, Time.parseTime("24:00:00")))
				.setPickupDuration(Time.parseTime("00:05:00"))
				.setDeliveryStartingTimeWindow(TimeWindow.newInstance(0.0, Time.parseTime("24:00:00")))
				.setDeliveryDuration(Time.parseTime("00:05:00"))
				.build();
		CarriersUtils.addSkill(shipmentOne, "skill 1");
		CarriersUtils.addShipment(carrier, shipmentOne);

		CarrierShipment shipmentTwo = CarrierShipment.Builder.newInstance(
				Id.create("2", CarrierShipment.class),
				carrierLocation,
				Id.createLinkId("i(10,10)R"),
				1)
				.setPickupStartingTimeWindow(TimeWindow.newInstance(0.0, Time.parseTime("24:00:00")))
				.setPickupDuration(Time.parseTime("00:05:00"))
				.setDeliveryStartingTimeWindow(TimeWindow.newInstance(0.0, Time.parseTime("24:00:00")))
				.setDeliveryDuration(Time.parseTime("00:05:00"))
				.build();
		CarriersUtils.addSkill(shipmentTwo, "skill 1");
		CarriersUtils.addShipment(carrier, shipmentTwo);
	}

}
