package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.discharging.DriveEnergyConsumption;
import org.matsim.contrib.ev.charging.BatteryCharging;
import org.matsim.contrib.ev.fleet.ElectricFleetSpecification;
import org.matsim.contrib.ev.fleet.ElectricVehicleSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.replanning.innovator.ChargingPlanCalculatorFactory;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;

class PlanEnergyForecastTest {
    private Network network;
    private Plan plan;
    private Vehicle vehicle;
    private final List<String> traversed = new ArrayList<>();
    private final List<Double> entryTimes = new ArrayList<>();

    @BeforeEach
    void setUp() {
        network = NetworkUtils.createNetwork();
        for (int i = 0; i < 4; i++) {
            network.addNode(network.getFactory().createNode(Id.createNodeId(i), new Coord(i, 0)));
        }
        for (int i = 0; i < 3; i++) {
            var link = network.getFactory().createLink(Id.createLinkId(i), network.getNodes().get(Id.createNodeId(i)),
                    network.getNodes().get(Id.createNodeId(i + 1)));
            link.setLength(100);
            network.addLink(link);
        }
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        plan = PopulationUtils.createPlan(person);
        vehicle = VehicleUtils.createVehicle(Id.createVehicleId("ev"),
                VehicleUtils.createVehicleType(Id.createVehicleTypeId("type")));
        activity("home", 60);
    }

    @Test
    void calculatorFactoryUsesTheSharedTraversalWithItsOwnFactorAndHorizon() {
        carTrip(false);
        activity("work", 180);
        VehicleUtils.insertVehicleIdsIntoPersonAttributes(plan.getPerson(), Map.of("car", vehicle.getId()));
        var specification = mock(ElectricVehicleSpecification.class);
        when(specification.getMatsimVehicle()).thenReturn(vehicle);
        when(specification.getBatteryCapacity()).thenReturn(1000.0);
        when(specification.getInitialCharge()).thenReturn(1000.0);
        var fleet = mock(ElectricFleetSpecification.class);
        when(fleet.getVehicleSpecifications()).thenReturn(Map.of(vehicle.getId(), specification));
        var factory = new ChargingPlanCalculatorFactory(TimeInterpretation.create(ConfigUtils.createConfig()),
                network, (link, time, person, v) -> 30, fleet, mock(ChargingInfrastructureSpecification.class),
                ev -> (link, duration, time) -> link.getLength(), ev -> mock(BatteryCharging.class), 2, 90, "car");
        var calculator = factory.createCalculator(plan);
        assertEquals(List.of(1000.0, 1000.0, 800.0, 800.0, 800.0),
                calculator.calculateEnergyState(1000, List.of(0.0, 0.0)));
    }

    @Test
    void skipsDepartureLinkAndUsesSuccessiveLinkEntryTimes() {
        carTrip(false);
        activity("work", Double.NaN);
        var forecast = forecast(2, Double.POSITIVE_INFINITY);
        assertEquals(List.of("1", "2"), traversed);
        assertEquals(List.of(60.0, 90.0), entryTimes);
        assertEquals(List.of(0.0, 400.0), forecast.consumptionBeforeActivity());
        assertEquals(400, forecast.totalConsumption());
        assertEquals(List.of(0.0, 120.0), forecast.startTimes());
        assertEquals(Double.POSITIVE_INFINITY, forecast.endTimes().getLast());
    }

    @Test
    void sameLinkRouteConsumesNoDrivingEnergy() {
        carTrip(true);
        activity("work", 180);
        var forecast = forecast(1, Double.POSITIVE_INFINITY);
        assertTrue(traversed.isEmpty());
        assertEquals(0, forecast.totalConsumption());
    }

    @Test
    void horizonLimitsLinkEntryRatherThanTruncatingAppliedLinkEnergy() {
        carTrip(false);
        activity("work", 180);
        var forecast = forecast(2, 90);
        assertEquals(List.of("1"), traversed);
        assertEquals(200, forecast.totalConsumption());
        assertEquals(120, forecast.startTimes().getLast());
    }

    @Test
    void otherModeLegsAndStageActivitiesAdvanceTimeButNotMainActivityIndices() {
        var walk = PopulationUtils.createLeg("walk");
        walk.setTravelTime(30);
        plan.addLeg(walk);
        activity("car interaction", 120);
        carTrip(false);
        activity("work", 240);
        var forecast = forecast(1, Double.POSITIVE_INFINITY);
        assertEquals(List.of(0.0, 180.0), forecast.startTimes());
        assertEquals(List.of(120.0, 150.0), entryTimes);
        assertEquals(List.of(0.0, 200.0), forecast.consumptionBeforeActivity());
    }

    private PlanEnergyForecast forecast(double factor, double horizon) {
        DriveEnergyConsumption consumption = (link, duration, time) -> {
            traversed.add(link.getId().toString());
            entryTimes.add(time);
            return link.getLength();
        };
        return PlanEnergyForecast.calculate(plan, "car", network, (link, time, person, v) -> 30,
                TimeInterpretation.create(ConfigUtils.createConfig()), vehicle, consumption, factor, horizon);
    }

    private void activity(String type, double end) {
        var activity = PopulationUtils.createActivityFromCoord(type, new Coord(0, 0));
        if (!Double.isNaN(end)) {
            activity.setEndTime(end);
        }
        plan.addActivity(activity);
    }

    private void carTrip(boolean sameLink) {
        var leg = PopulationUtils.createLeg("car");
        leg.setTravelTime(60);
        leg.setRoute(RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId(0),
                sameLink ? List.of() : List.of(Id.createLinkId(1)), Id.createLinkId(sameLink ? 0 : 2)));
        plan.addLeg(leg);
    }
}
