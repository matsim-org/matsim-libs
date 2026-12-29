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

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.graphhopper.jsprit.core.algorithm.box.Jsprit;
import com.graphhopper.jsprit.core.problem.Location;
import com.graphhopper.jsprit.core.problem.driver.Driver;
import com.graphhopper.jsprit.core.problem.job.Service;
import com.graphhopper.jsprit.core.problem.solution.VehicleRoutingProblemSolution;
import com.graphhopper.jsprit.core.problem.solution.route.VehicleRoute;
import com.graphhopper.jsprit.core.problem.vehicle.Vehicle;
import com.graphhopper.jsprit.core.util.Solutions;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.roadpricing.*;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.NetworkConfigGroup;
import org.matsim.core.network.NetworkChangeEvent;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.TimeDependentNetwork;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.core.utils.misc.Time;
import org.matsim.examples.ExamplesUtils;
import org.matsim.freight.carriers.*;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.vehicles.VehiclesFactory;

/**
 * Tests network-based transport costs, mode restrictions, and routing of carrier plans.
 */
public class NetworkBasedTransportCostsTest {


	private static final String TYPE_1 = "type1";
	private static final String TYPE_2 = "type2";
	private static final String DEPOT_LINK = "i(1,0)";
	private static final String DESTINATION_LINK = "i(3,0)";
	private static final String CAR_ONLY_LINK = "i(2,0)";
	private static final List<String> CAR_PATH = List.of(CAR_ONLY_LINK);
	private static final List<String> TRUCK_PATH = List.of("j(1,1)", "j(1,2)", "i(2,2)", "j(2,2)R", "j(2,1)R");
	private static final Location DEPOT = Location.newInstance(DEPOT_LINK);
	private static final Location DESTINATION = Location.newInstance(DESTINATION_LINK);

	@RegisterExtension
	public final MatsimTestUtils utils = new MatsimTestUtils();

	/**
	 * Checks that time-dependent routing is enabled only when a finite time-slice width is configured.
	 */
	@Test
	void usesTimeDependentRoutingOnlyWithFiniteTimeSlices() {
		Network network = ScenarioUtils.createScenario(ConfigUtils.createConfig()).getNetwork();

		Assertions.assertFalse(NetworkBasedTransportCosts.Builder.newInstance(network).build().usesTimeDependentRouting());
		Assertions.assertTrue(NetworkBasedTransportCosts.Builder.newInstance(network)
			.setTimeSliceWidth(1800)
			.build()
			.usesTimeDependentRouting());
	}

	/**
	 * Checks costs and distances for both individually registered cost factors and supplied MATSim vehicle types.
	 */
	@ParameterizedTest(name = "vehicle types supplied to builder: {0}")
	@ValueSource(booleans = {false, true})
	void accountsForVehicleTypeCostsAndDistances(boolean supplyVehicleTypes) {
		Config config = ConfigUtils.createConfig();
		Scenario scenario = ScenarioUtils.createScenario(config);
		String NETWORK_FILENAME = utils.getClassInputDirectory() + "network.xml";
		new MatsimNetworkReader(scenario.getNetwork()).readFile(NETWORK_FILENAME);

		Network network = scenario.getNetwork();
		NetworkBasedTransportCosts.Builder builder;
		if (supplyVehicleTypes) {
			VehicleType type1 = VehicleUtils.createVehicleType(Id.createVehicleTypeId(TYPE_1), TransportMode.car);
			VehicleType type2 = VehicleUtils.createVehicleType(Id.createVehicleTypeId(TYPE_2), TransportMode.car);
			type1.getCostInformation().setCostsPerMeter(2.0);
			type2.getCostInformation().setCostsPerMeter(4.0);
			for (VehicleType type : List.of(type1, type2)) {
				type.getCostInformation().setFixedCost(0.0);
				type.getCostInformation().setCostsPerSecond(0.0);
			}
			builder = NetworkBasedTransportCosts.Builder.newInstance(network, List.of(type1, type2));
		} else {
			builder = NetworkBasedTransportCosts.Builder.newInstance(network);
			builder.addVehicleTypeSpecificCosts(TYPE_1, 10.0, 0.0, 2.0);
			builder.addVehicleTypeSpecificCosts(TYPE_2, 20.0, 0.0, 4.0);
		}
		NetworkBasedTransportCosts c = builder.build();

		Vehicle vehicle1 = mockVehicle("vehicle1", TYPE_1);
		Vehicle vehicle2 = mockVehicle("vehicle2", TYPE_2);
		if (supplyVehicleTypes) {
			when(vehicle1.getType().getUserData()).thenReturn(null);
			when(vehicle2.getType().getUserData()).thenReturn(null);
		}

		Assertions.assertEquals(20000.0, c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle1), 0.01);
		Assertions.assertEquals(40000.0, c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle2), 0.01);
		Assertions.assertEquals(20000.0, c.getDistance(Location.newInstance("6"), Location.newInstance("21"), 0.0, vehicle1), 0.01);
		Assertions.assertEquals(20000.0, c.getDistance(Location.newInstance("6"), Location.newInstance("21"), 0.0, vehicle2), 0.01);
	}

	/**
	 * Checks that querying costs for an unregistered vehicle type fails.
	 */
	@Test
	void test_whenVehicleTypeNotKnown_throwException(){
		Config config = ConfigUtils.createConfig();
		Scenario scenario = ScenarioUtils.createScenario(config);
		String NETWORK_FILENAME = utils.getClassInputDirectory() + "network.xml";
		new MatsimNetworkReader(scenario.getNetwork()).readFile(NETWORK_FILENAME);

		Network network = scenario.getNetwork();
		NetworkBasedTransportCosts.Builder builder = NetworkBasedTransportCosts.Builder.newInstance(network);
		builder.addVehicleTypeSpecificCosts(TYPE_1, 10.0, 0.0, 2.0);
		builder.addVehicleTypeSpecificCosts(TYPE_2, 20.0, 0.0, 4.0);
		NetworkBasedTransportCosts c = builder.build();

		Vehicle vehicle = mockVehicle("vehicle2", "typeNotKnown");
		Assertions.assertThrows(IllegalStateException.class, () ->
			c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle));
	}

	/**
	 * Checks that the same link toll is added to the transport costs of both vehicle types.
	 */
	@Test
	void test_whenAddingTwoDifferentVehicleTypes_tollAllTypes(){
		Config config = ConfigUtils.createConfig();
		Scenario scenario = ScenarioUtils.createScenario(config);
		new MatsimNetworkReader(scenario.getNetwork()).readFile(utils.getClassInputDirectory() + "network.xml");

		//Create Rp Scheme from code.
		RoadPricingScheme scheme = createLinkToll("DemoToll4Test");

		NetworkBasedTransportCosts.Builder builder = NetworkBasedTransportCosts.Builder.newInstance(scenario.getNetwork());
		builder.addVehicleTypeSpecificCosts(TYPE_1, 10.0, 0.0, 2.0);
		builder.addVehicleTypeSpecificCosts(TYPE_2, 20.0, 0.0, 4.0);
		builder.setRoadPricingScheme(scheme);
		NetworkBasedTransportCosts c = builder.build();

		Vehicle vehicle1 = mockVehicle("vehicle1", TYPE_1);
		Vehicle vehicle2 = mockVehicle("vehicle2", TYPE_2);

		//vehicle1: includes toll
		Assertions.assertEquals(20099.99, c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle1), 0.01);
		Assertions.assertEquals(20000.0, c.getDistance(Location.newInstance("6"), Location.newInstance("21"), 0.0, vehicle1), 0.01);

		//vehicle2: includes toll
		Assertions.assertEquals(40099.99, c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle2), 0.01);
		Assertions.assertEquals(20000.0, c.getDistance(Location.newInstance("6"), Location.newInstance("21"), 0.0, vehicle2), 0.01);
	}

	/**
	 * Checks that a toll factor using registered MATSim vehicle types tolls only the first type.
	 */
	@Test
	void test_whenAddingTwoDifferentVehicleTypes_tollOneTypeTollFactor(){
		Config config = ConfigUtils.createConfig();
		Scenario scenario = ScenarioUtils.createScenario(config);
		new MatsimNetworkReader(scenario.getNetwork()).readFile(utils.getClassInputDirectory() + "network.xml");

		//*** Begin: Create RoadPricing Scheme from code.
		RoadPricingScheme scheme = createLinkToll("DemoToll4Test");

		//Use toll factor to only toll vehicles of type1.
		TollFactor tollFactor = (personId, vehicleId, linkId, time) -> {
			double tollFactor1 = 0.;
			var vehTypeIdString = VehicleUtils.findVehicle(vehicleId, scenario).getType().getId().toString(); //This needs, the vehicles registered in the scenario.
			if (TYPE_1.equals(vehTypeIdString)) {
				tollFactor1 = 1.;
			}
			return tollFactor1;
		};
		RoadPricingScheme rpSchemeWTollFactor = new RoadPricingSchemeUsingTollFactor( scheme , tollFactor );

		//*** End creating roadPricing scheme from Code

		//Build MATSim vehicles and convert them to jsprit Vehicles ... just to see, that this works across the whole chain and
		//that we can filter/search by (MATSim) vehicle types in TollFactor usage
		VehiclesFactory vf = scenario.getVehicles().getFactory();
		final Vehicle vehicle1;
		{
			VehicleType vehType1 = vf.createVehicleType( Id.createVehicleTypeId(TYPE_1) ).setNetworkMode(TransportMode.car);
				vehType1.getCostInformation().setFixedCost(10.0);
				vehType1.getCostInformation().setCostsPerSecond(0.0);
				vehType1.getCostInformation().setCostsPerMeter(2.0);
			scenario.getVehicles().addVehicleType( vehType1 );
			CarrierVehicle matsimVehicle1 = CarrierVehicle.newInstance( Id.createVehicleId( "vehicle1" ), Id.createLinkId("20"), vehType1 );
			scenario.getVehicles().addVehicle( matsimVehicle1 );
			vehicle1 = MatsimJspritFactory.createJspritVehicle( matsimVehicle1, new Coord() );
		}

		final Vehicle vehicle2;
		{
			VehicleType vehType2 = vf.createVehicleType(Id.createVehicleTypeId(TYPE_2)).setNetworkMode(TransportMode.car);
				vehType2.getCostInformation().setFixedCost(20.0);
				vehType2.getCostInformation().setCostsPerSecond(0.0);
				vehType2.getCostInformation().setCostsPerMeter(4.0);
			scenario.getVehicles().addVehicleType(vehType2);

			CarrierVehicle matsimVehicle2 = CarrierVehicle.newInstance(Id.createVehicleId("vehicle2"), Id.createLinkId("20"), vehType2);
			scenario.getVehicles().addVehicle(matsimVehicle2);
			vehicle2 = MatsimJspritFactory.createJspritVehicle(matsimVehicle2, new Coord());
		}

		//Build the NetbasedTransportCosts object with the roadpricing scheme.
		NetworkBasedTransportCosts c = NetworkBasedTransportCosts.Builder.newInstance(
				scenario.getNetwork(),
				scenario.getVehicles().getVehicleTypes().values() )
			.setRoadPricingScheme(rpSchemeWTollFactor)
			.build() ;

		//vehicle1: includes toll
		Assertions.assertEquals(20099.99, c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle1), 0.01);
		Assertions.assertEquals(20000.0, c.getDistance(Location.newInstance("6"), Location.newInstance("21"), 0.0, vehicle1), 0.01);

		//vehicle 2: no toll
		Assertions.assertEquals(40000.0, c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle2), 0.01);
		Assertions.assertEquals(20000.0, c.getDistance(Location.newInstance("6"), Location.newInstance("21"), 0.0, vehicle2), 0.01);
	}


	/**
	 * Checks that toll factors based on jsprit vehicle IDs apply the full toll and half the toll, respectively.
	 */
	@Test
	void test_whenAddingTwoDifferentVehicleTypes_tollBasedOnVehicleId(){
		Config config = ConfigUtils.createConfig();
		Scenario scenario = ScenarioUtils.createScenario(config);
		new MatsimNetworkReader(scenario.getNetwork()).readFile(utils.getClassInputDirectory() + "network.xml");

		//Create Rp Scheme from code.
		RoadPricingScheme scheme = createLinkToll("DemoToll4TestType1");

		//Use a factor to take into account the different types. type2 gehts tolled with 50% of the toll of type1
		TollFactor tollFactor = (personId, vehicleId, linkId, time) -> {
			//No information about the vehicleType available anywhere, because it is not registered centrally.
			// -> Use the vehicleId to distinguish the types.
			// KMT (Feb'25): I think the type should no be available.
			var vehTypeIdString = vehicleId.toString();
			//Factor 1 for vehicle1, 0.5 for vehicle2, 0 for all others.
			return vehTypeIdString.equals("vehicle1") ? 1 : vehTypeIdString.equals("vehicle2") ? 0.5 : 0;
		};
		RoadPricingSchemeUsingTollFactor rpSchemeWTollFactor = new RoadPricingSchemeUsingTollFactor( scheme , tollFactor );

		//*** End creating toll scheme from code

		NetworkBasedTransportCosts.Builder builder = NetworkBasedTransportCosts.Builder.newInstance(scenario.getNetwork());
		builder.addVehicleTypeSpecificCosts(TYPE_1, 10.0, 0.0, 2.0);
		builder.addVehicleTypeSpecificCosts(TYPE_2, 20.0, 0.0, 4.0);
		builder.setRoadPricingScheme(rpSchemeWTollFactor); //add the rpCalculator to activate the tolling.
		NetworkBasedTransportCosts c = builder.build();

		Vehicle vehicle1 = mockVehicle("vehicle1", TYPE_1);
		Vehicle vehicle2 = mockVehicle("vehicle2", TYPE_2);

		//vehicle1: includes toll of 99.99 for entering the final link
		Assertions.assertEquals(20099.99, c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle1), 0.01);
		Assertions.assertEquals(20000.0, c.getDistance(Location.newInstance("6"), Location.newInstance("21"), 0.0, vehicle1), 0.01);

		//vehicle 2: includes toll of 49.995 (50% of 99.99) for entering the final link
		Assertions.assertEquals(40049.995, c.getTransportCost(Location.newInstance("20"), Location.newInstance("21"), 0.0, mock(Driver.class), vehicle2), 0.01);
		Assertions.assertEquals(20000.0, c.getDistance(Location.newInstance("6"), Location.newInstance("21"), 0.0, vehicle2), 0.01);

	}

	/** Checks that all toll schemes are considered, including their type and the costs per vehicle type. */
	@Test
	void considersAllTollSchemesOfScenario() {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new MatsimNetworkReader(scenario.getNetwork()).readFile(utils.getClassInputDirectory() + "network.xml");
		double tolledLength = scenario.getNetwork().getLinks().get(Id.createLinkId("21")).getLength();

		RoadPricingSchemes schemes = RoadPricingUtils.addOrGetRoadPricingSchemes(scenario);
		RoadPricingSchemes.CostScheme costScheme = schemes.createAndAddCostScheme("costs");
		costScheme.createAndAddCost(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 1.0);
		RoadPricingSchemes.LinkGroup distance = schemes.createAndAddTollScheme("distance", RoadPricingScheme.TOLL_TYPE_DISTANCE).createAndAddLinkGroup();
		distance.addLink(Id.createLinkId("21"));
		distance.addCostRef(null, costScheme, 0.01);
		RoadPricingSchemes.LinkGroup bridge = schemes.createAndAddTollScheme("bridge", RoadPricingScheme.TOLL_TYPE_LINK).createAndAddLinkGroup();
		bridge.addLink(Id.createLinkId("21"));
		bridge.addCostRef(Id.createVehicleTypeId(TYPE_2), costScheme, 7.0);

		NetworkBasedTransportCosts.Builder builder = NetworkBasedTransportCosts.Builder.newInstance(scenario.getNetwork());
		builder.addVehicleTypeSpecificCosts(TYPE_1, 10.0, 0.0, 2.0);
		builder.addVehicleTypeSpecificCosts(TYPE_2, 20.0, 0.0, 4.0);
		NetworkBasedTransportCosts c = builder.setTollCosts(RoadPricingUtils.getTollCosts(scenario)).build();

		Location from = Location.newInstance("20");
		Location to = Location.newInstance("21");
		Assertions.assertEquals(20000.0 + 0.01 * tolledLength, c.getTransportCost(from, to, 0.0, mock(Driver.class), mockVehicle("vehicle1", TYPE_1)), 1e-6);
		Assertions.assertEquals(40000.0 + 0.01 * tolledLength + 7.0, c.getTransportCost(from, to, 0.0, mock(Driver.class), mockVehicle("vehicle2", TYPE_2)), 1e-6);
	}

	/** Checks that registered MATSim vehicle types require a nonblank network mode before routing. */
	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {" "})
	void rejectsRegisteredTypesWithoutNetworkMode(String mode) {
		VehicleType type = VehicleUtils.createVehicleType(Id.createVehicleTypeId("missingMode"), mode);
		IllegalStateException exception = Assertions.assertThrows(IllegalStateException.class,
			() -> NetworkBasedTransportCosts.Builder.newInstance(loadNetwork(false), List.of(type)));
		Assertions.assertTrue(exception.getMessage().contains("missingMode"));
		Assertions.assertTrue(exception.getMessage().contains("networkMode"));
	}

	/** Checks that jsprit vehicles require MATSim type metadata with a network mode when no type is registered. */
	@ParameterizedTest(name = "MATSim type metadata present: {0}")
	@ValueSource(booleans = {false, true})
	void rejectsJspritVehiclesWithoutNetworkMode(boolean attachMatsimType) {
		var builder = NetworkBasedTransportCosts.Builder.newInstance(loadNetwork(false));
		builder.addVehicleTypeSpecificCosts(TYPE_1, 0., 0., 1.);
		NetworkBasedTransportCosts costs = builder.build();
		Vehicle vehicle = mockVehicle("standalone", TYPE_1);
		when(vehicle.getType().getUserData()).thenReturn(attachMatsimType
			? VehicleUtils.createVehicleType(Id.createVehicleTypeId(TYPE_1), null) : null);

		IllegalStateException exception = Assertions.assertThrows(IllegalStateException.class,
			() -> costs.getTransportCost(DEPOT, DESTINATION, 0., null, vehicle));
		Assertions.assertTrue(exception.getMessage().contains("networkMode"));
		Assertions.assertTrue(exception.getMessage().contains(attachMatsimType ? TYPE_1 : "standalone"));
	}

	/**
	 * Checks that trucks cannot reach forbidden start or destination links,
	 * including trips on the same link. Also checks infinite results for unreachable truck connections
	 * and finite vehicle-independent neighborhood estimates.
	 */
	@Test
	void checksReachabilityForTrucks() {
		Network network = loadNetwork(false);
		VehicleType truckType = createType("truckType", TransportMode.truck, 10);
		Vehicle truck = MatsimJspritFactory.createJspritVehicle(CarrierVehicle.newInstance(Id.createVehicleId("truck"), Id.createLinkId(DEPOT_LINK), truckType), new Coord());
		NetworkBasedTransportCosts costs = NetworkBasedTransportCosts.Builder.newInstance(network, List.of(truckType)).build();
		Link startLink = network.getLinks().get(Id.createLinkId(DEPOT_LINK));
		Link carOnlyLink = network.getLinks().get(Id.createLinkId(CAR_ONLY_LINK));
		Location carOnly = Location.newInstance(CAR_ONLY_LINK);
		var router = costs.getRouter();

		Assertions.assertNull(router.calcLeastCostPath(startLink, carOnlyLink, 0., null,
			VehicleUtils.createVehicle(Id.createVehicleId("truck"), truckType)));
		Assertions.assertEquals(Double.POSITIVE_INFINITY, costs.getTransportCost(DEPOT, carOnly, 0., null, truck));
		Assertions.assertEquals(Double.POSITIVE_INFINITY, costs.getTransportTime(DEPOT, carOnly, 0., null, truck));
		Assertions.assertEquals(Double.POSITIVE_INFINITY, costs.getDistance(DEPOT, carOnly, 0., truck));
		Assertions.assertEquals(Double.POSITIVE_INFINITY, costs.getTransportTime(carOnly, DESTINATION, 0., null, truck));
		Assertions.assertEquals(Double.POSITIVE_INFINITY, costs.getTransportTime(carOnly, carOnly, 0., null, truck));
		Assertions.assertEquals(0., costs.getTransportTime(DEPOT, DEPOT, 0., null, truck));
		// Neighborhood estimates have no vehicle and must not exclude jobs that another mode can reach.
		Assertions.assertEquals(1000., costs.getTransportCost(DEPOT, carOnly, 0., null, null));
	}

	/**
	 * Checks that filtering preserves network change events on intermediate and destination links.
	 */
	@Test
	void preservesNetworkChangeEventsOnFilteredLinks() {
		Network network = loadNetwork(true);
		NetworkChangeEvent event = new NetworkChangeEvent(3600.);
		event.addLink(network.getLinks().get(Id.createLinkId(TRUCK_PATH.getFirst())));
		event.addLink(network.getLinks().get(Id.createLinkId(DESTINATION_LINK)));
		event.setFreespeedChange(new NetworkChangeEvent.ChangeValue(NetworkChangeEvent.ChangeType.ABSOLUTE_IN_SI_UNITS, 1.));
		((TimeDependentNetwork) network).addNetworkChangeEvent(event);
		VehicleType truckType = createType("truckType", TransportMode.truck, 10);
		Vehicle truck = MatsimJspritFactory.createJspritVehicle(CarrierVehicle.newInstance(Id.createVehicleId("truck"), Id.createLinkId(DEPOT_LINK), truckType), new Coord());
		NetworkBasedTransportCosts costs = NetworkBasedTransportCosts.Builder.newInstance(network, List.of(truckType))
			.setTimeSliceWidth(900).build();

		Assertions.assertEquals(800., costs.getTransportTime(DEPOT, DESTINATION, 0., null, truck), 1e-6);
		Assertions.assertEquals(2000. + 4000. / 7.5, costs.getTransportTime(DEPOT, DESTINATION, 3600., null, truck), 1e-6);
	}

	/**
	 * Checks that car and truck tours with the same depot and service link take different allowed routes.
	 * Costs, travel times, and distances are checked for each vehicle.
	 * Vehicle capacities require both vehicles to be used. Every route link, including start and destination,
	 * is checked against the vehicle's network mode.
	 */
	@Test
	void routesCarAndTruckDifferentlyForSameStartAndDestination() {
		Network network = loadNetwork(false);
		VehicleType carType = createType("carType", TransportMode.car, 1);
		VehicleType truckType = createType("truckType", TransportMode.truck, 2);
		Carrier carrier = createCarrier(carType, truckType);
		// Three demand units exceed the truck's capacity, and only the truck can carry the large service.
		CarriersUtils.addService(carrier, CarrierService.Builder.newInstance(Id.create("large", CarrierService.class), Id.createLinkId(DESTINATION_LINK), 2)
			.build());
		CarriersUtils.addService(carrier, CarrierService.Builder.newInstance(Id.create("small", CarrierService.class), Id.createLinkId(DESTINATION_LINK), 1)
			.build());
		NetworkBasedTransportCosts costs = NetworkBasedTransportCosts.Builder.newInstance(network, List.of(carType, truckType)).build();

		VehicleRoutingProblemSolution solution = solve(carrier, network, costs);
		Assertions.assertTrue(solution.getUnassignedJobs().isEmpty());
		CarrierPlan plan = MatsimJspritFactory.createPlan(solution);
		NetworkRouter.routePlan(plan, costs);
		Assertions.assertEquals(List.of(TransportMode.car, TransportMode.truck), plan.getScheduledTours().stream()
			.map(tour -> tour.getVehicle().getType().getNetworkMode()).sorted().toList());
		for (ScheduledTour tour : plan.getScheduledTours()) {
			String mode = tour.getVehicle().getType().getNetworkMode();
			Vehicle vehicle = MatsimJspritFactory.createJspritVehicle(tour.getVehicle(), new Coord());
			double expectedDistance = mode.equals(TransportMode.car) ? 2000. : 6000.;
			Assertions.assertEquals(expectedDistance, costs.getTransportCost(DEPOT, DESTINATION, 0., null, vehicle));
			Assertions.assertEquals(expectedDistance / 7.5, costs.getTransportTime(DEPOT, DESTINATION, 0., null, vehicle), 1e-6);
			Assertions.assertEquals(expectedDistance, costs.getDistance(DEPOT, DESTINATION, 0., vehicle));
			Tour.Leg firstLeg = (Tour.Leg) tour.getTour().getTourElements().getFirst();
			NetworkRoute outboundRoute = (NetworkRoute) firstLeg.getRoute();
			Assertions.assertEquals(Id.createLinkId(DEPOT_LINK), outboundRoute.getStartLinkId());
			Assertions.assertEquals(Id.createLinkId(DESTINATION_LINK), outboundRoute.getEndLinkId());
			Assertions.assertEquals(mode.equals(TransportMode.car) ? CAR_PATH : TRUCK_PATH,
				outboundRoute.getLinkIds().stream().map(Id::toString).toList());
			for (Tour.TourElement element : tour.getTour().getTourElements()) {
				if (element instanceof Tour.Leg leg) {
					NetworkRoute route = (NetworkRoute) leg.getRoute();
					List<Id<Link>> links = new ArrayList<>(route.getLinkIds());
					links.add(leg.getRoute().getStartLinkId());
					links.add(leg.getRoute().getEndLinkId());
					for (Id<Link> linkId : links) {
						Assertions.assertTrue(network.getLinks().get(linkId).getAllowedModes().contains(mode), mode + " cannot use " + linkId);
					}
				}
			}
		}
	}

	/**
	 * Checks that jsprit leaves a job on a destination link forbidden for trucks unassigned and returns a finite solution cost.
	 */
	@Test
	void leavesUnreachableJobsUnassigned() {
		Network network = loadNetwork(false);
		VehicleType truckType = createType("truckType", TransportMode.truck, 10);
		Carrier carrier = createCarrier(truckType);
		CarriersUtils.addService(carrier, CarrierService.Builder.newInstance(Id.create("unreachable", CarrierService.class), Id.createLinkId(CAR_ONLY_LINK), 1)
			.build());
		NetworkBasedTransportCosts costs = NetworkBasedTransportCosts.Builder.newInstance(network, List.of(truckType)).build();

		VehicleRoutingProblemSolution solution = solve(carrier, network, costs);
		Assertions.assertEquals(1, solution.getUnassignedJobs().size());
		Assertions.assertTrue(solution.getRoutes().isEmpty());
		Assertions.assertTrue(Double.isFinite(solution.getCost()));
	}

	/**
	 * Checks that routing rejects forbidden destination links, including trips on the same link,
	 * while accepting a trip on a permitted link.
	 */
	@Test
	void rejectsPlansWithForbiddenDestinationLinks() {
		Network network = loadNetwork(false);
		VehicleType truckType = createType("truckType", TransportMode.truck, 10);
		NetworkBasedTransportCosts costs = NetworkBasedTransportCosts.Builder.newInstance(network, List.of(truckType)).build();
		CarrierPlan forbiddenDestination = createUnroutedPlan(truckType, DEPOT_LINK, CAR_ONLY_LINK);
		Assertions.assertThrows(IllegalStateException.class, () -> NetworkRouter.routePlan(forbiddenDestination, costs));
		CarrierPlan forbiddenSameLink = createUnroutedPlan(truckType, CAR_ONLY_LINK, CAR_ONLY_LINK);
		Assertions.assertThrows(IllegalStateException.class, () -> NetworkRouter.routePlan(forbiddenSameLink, costs));
		CarrierPlan allowedSameLink = createUnroutedPlan(truckType, DEPOT_LINK, DEPOT_LINK);
		Assertions.assertDoesNotThrow(() -> NetworkRouter.routePlan(allowedSameLink, costs));
	}

	/**
	 * Creates a jsprit vehicle mock with the given ID, type ID, and a maximum speed of 5 m/s.
	 */
	private static Vehicle mockVehicle(String vehicleId, String typeId) {
		Vehicle vehicle = mock(Vehicle.class);
		com.graphhopper.jsprit.core.problem.vehicle.VehicleType type = mock(com.graphhopper.jsprit.core.problem.vehicle.VehicleType.class);
		when(type.getMaxVelocity()).thenReturn(5.0);
		when(type.getTypeId()).thenReturn(typeId);
		VehicleType matsimType = VehicleUtils.createVehicleType(Id.createVehicleTypeId(typeId), TransportMode.car);
		matsimType.setMaximumVelocity(5.0);
		when(type.getUserData()).thenReturn(matsimType);
		when(vehicle.getType()).thenReturn(type);
		when(vehicle.getId()).thenReturn(vehicleId);
		return vehicle;
	}

	private static CarrierPlan createUnroutedPlan(VehicleType type, String depot, String destination) {
		Vehicle vehicle = MatsimJspritFactory.createJspritVehicle(CarrierVehicle.newInstance(
			Id.createVehicleId("truck"), Id.createLinkId(depot), type), new Coord());
		Service service = Service.Builder.newInstance("service").setLocation(Location.newInstance(destination)).build();
		VehicleRoute route = VehicleRoute.Builder.newInstance(vehicle).addService(service).build();
		return MatsimJspritFactory.createPlan(new VehicleRoutingProblemSolution(List.of(route), 0.));
	}

	private static VehicleRoutingProblemSolution solve(Carrier carrier, Network network, NetworkBasedTransportCosts costs) {
		var problem = MatsimJspritFactory.createRoutingProblemBuilder(carrier, network).setRoutingCost(costs).build();
		var algorithm = Jsprit.Builder.newInstance(problem).buildAlgorithm();
		algorithm.setMaxIterations(10);
		return Solutions.bestOf(algorithm.searchSolutions());
	}

	private static Carrier createCarrier(VehicleType... types) {
		Carrier carrier = CarriersUtils.createCarrier(Id.create("carrier", Carrier.class));
		var capabilities = CarrierCapabilities.Builder.newInstance().setFleetSize(CarrierCapabilities.FleetSize.FINITE);
		for (VehicleType type : types) {
			capabilities.addVehicle(CarrierVehicle.Builder.newInstance(Id.createVehicleId(type.getId()), Id.createLinkId(DEPOT_LINK), type)
				.setLatestEnd(10000.).build());
		}
		carrier.setCarrierCapabilities(capabilities.build());
		return carrier;
	}

	private static VehicleType createType(String id, String mode, int capacity) {
		VehicleType type = VehicleUtils.createVehicleType(Id.createVehicleTypeId(id), mode);
		type.getCapacity().setOther(capacity);
		type.setMaximumVelocity(10.);
		type.getCostInformation().setCostsPerMeter(1.);
		type.getCostInformation().setCostsPerSecond(0.);
		type.getCostInformation().setFixedCost(0.);
		return type;
	}

	/**
	 * Loads the standard grid and restricts its direct connection to cars, leaving a detour for trucks.
	 *
	 * @param timeVariant whether the network supports time-dependent change events
	 */
	private static Network loadNetwork(boolean timeVariant) {
		URL context = ExamplesUtils.getTestScenarioURL("freight-chessboard-9x9");
		URL networkURL = IOUtils.extendUrl(context, "grid9x9.xml");
		NetworkConfigGroup networkConfig = new NetworkConfigGroup();
		networkConfig.setTimeVariantNetwork(timeVariant);
		Network network = NetworkUtils.createNetwork(networkConfig);
		new MatsimNetworkReader(network).readURL(networkURL);
		network.getLinks().values().forEach(link -> link.setAllowedModes(Set.of(TransportMode.car, TransportMode.truck)));
		// Cars can continue east along the bottom row; trucks must take the northern detour.
		network.getLinks().get(Id.createLinkId(CAR_ONLY_LINK)).setAllowedModes(Set.of(TransportMode.car));
		return network;
	}

	/** Creates a toll of 99.99 for link 21. */
	private static RoadPricingScheme createLinkToll(String name) {
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		RoadPricingSchemes.CostScheme costScheme = schemes.createAndAddCostScheme(name);
		costScheme.createAndAddCost(Time.parseTime("00:00:00"), Time.parseTime("72:00:00"), 99.99);
		RoadPricingSchemes.TollScheme tollScheme = schemes.createAndAddTollScheme(name, RoadPricingScheme.TOLL_TYPE_LINK);
		RoadPricingSchemes.LinkGroup linkGroup = tollScheme.createAndAddLinkGroup();
		linkGroup.addCostRef(null, costScheme, 1.0);
		linkGroup.addLink(Id.createLinkId("21"));
		return tollScheme;
	}
}
