package org.matsim.contrib.ev.strategic.power;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.StrategicChargingAlternative;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotFactory;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.ManagedChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlansConverter;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;
import org.matsim.contrib.ev.withinday.DefaultActivityBasedChargingSlot;
import org.matsim.contrib.ev.withinday.DefaultLegBasedChargingSlot;
import org.matsim.contrib.ev.withinday.WithinDayEvEngine;
import org.matsim.contrib.ev.withinday.WithinDayEvUtils;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.qsim.agents.HasModifiablePlan;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

class MyopicSmartPowerStrategyTest {
    private Person person;
    private Plan runtimePlan;
    private MobsimAgent agent;
    private ElectricVehicle vehicle;
    private Charger charger;
    private ChargingTariff costs;
    private MyopicSmartPowerStrategy strategy;

    @BeforeEach
    void setUp() {
        person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        person.addPlan(PopulationUtils.createPlan(person));
        runtimePlan = PopulationUtils.createPlan(person);
        agent = mock(MobsimAgent.class, withSettings().extraInterfaces(HasModifiablePlan.class, PlanAgent.class));
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(runtimePlan);
        when(((PlanAgent) agent).getCurrentPlan()).thenReturn(runtimePlan);
        when(agent.getId()).thenReturn(person.getId());
        vehicle = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
        when(vehicle.getBattery().getCapacity()).thenReturn(1200.0);
        when(vehicle.getBattery().getCharge()).thenReturn(0.0);
        var matsimVehicle = VehicleUtils.createVehicle(Id.createVehicleId("ev"),
                VehicleUtils.createVehicleType(Id.create("type", VehicleType.class)));
        when(vehicle.getVehicleSpecification().getMatsimVehicle()).thenReturn(matsimVehicle);
        charger = mock(Charger.class, RETURNS_DEEP_STUBS);
        when(charger.getId()).thenReturn(Id.create("charger", Charger.class));
        when(vehicle.getChargingPower().calcChargingPower(charger.getSpecification())).thenReturn(10.0);
        costs = mock(ChargingTariff.class);
        when(costs.getId()).thenReturn(UniformChargingTariff.ID);
        when(costs.getChargingPrice_kWh(person.getId(), charger.getId())).thenReturn(TimeSequence.of(1.0));
        var tariffs = ChargingTariffRegistry.build(java.util.List.of(() -> java.util.List.of(costs)));
        strategy = new MyopicSmartPowerStrategy(60.0, tariffs);
    }

    @Test
    void managedTariffDelegatesUsingMyopicTargetNotTheCustomersWholePlan() {
        var managed = mock(ManagedChargingTariff.class);
        when(managed.getId()).thenReturn(UniformChargingTariff.ID);
        when(managed.getChargingPrice_kWh(person.getId(), charger.getId())).thenReturn(TimeSequence.of(1.0));
        strategy = new MyopicSmartPowerStrategy(60.0,
                ChargingTariffRegistry.build(List.of(() -> List.of(managed))));
        WithinDayEvUtils.setMaximumSoc(vehicle.getVehicleSpecification().getMatsimVehicle(), 0.75);
        var expected = mock(ChargingStrategy.class);
        var target = org.mockito.ArgumentCaptor.forClass(DoubleUnaryOperator.class);
        when(managed.createChargingStrategy(eq(person), eq(vehicle), eq(charger), target.capture(), any())).thenReturn(expected);
        assertSame(expected, create(activitySlot(240.0)));
        assertEquals(900.0, target.getValue().applyAsDouble(60.0));
        verify(vehicle.getBattery(), never()).getCharge();
    }

    @Test
    void managedDepartureEstimateUsesEachDispatchTimeAcrossLifecycleChanges() {
        var managed = mock(ManagedChargingTariff.class);
        when(managed.getId()).thenReturn(UniformChargingTariff.ID);
        strategy = new MyopicSmartPowerStrategy(60.0,
                ChargingTariffRegistry.build(List.of(() -> List.of(managed))));
        var departure = org.mockito.ArgumentCaptor.forClass(DoubleUnaryOperator.class);
        var expected = mock(ChargingStrategy.class);
        when(managed.createChargingStrategy(eq(person), eq(vehicle), eq(charger), any(), departure.capture()))
                .thenReturn(expected);
        var activity = PopulationUtils.createActivityFromCoord(WithinDayEvEngine.PLUG_ACTIVITY_TYPE, new Coord(0, 0));
        runtimePlan.addActivity(activity);
        when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(activity);
        when(agent.getActivityEndTime()).thenReturn(Double.POSITIVE_INFINITY);

        assertSame(expected, create(new DefaultLegBasedChargingSlot(PopulationUtils.createLeg("car"), 180.0, charger)));
        verify(agent, never()).getActivityEndTime();
        assertEquals(240.0, departure.getValue().applyAsDouble(60.0));
        assertEquals(300.0, departure.getValue().applyAsDouble(120.0));
        activity.setType(WithinDayEvEngine.WAIT_ACTIVITY_TYPE);
        when(agent.getActivityEndTime()).thenReturn(360.0);
        assertEquals(360.0, departure.getValue().applyAsDouble(180.0));
        activity.setType(WithinDayEvEngine.UNPLUG_ACTIVITY_TYPE);
        assertEquals(240.0, departure.getValue().applyAsDouble(240.0));
        verify(managed, never()).getChargingPrice_kWh(any(), any());
    }

    @Test
    void optimizationIsLazyAndUsesLiveBatteryChargeAtFirstPowerQuery() {
        var controller = create(activitySlot(240.0));
        verify(vehicle.getBattery(), never()).getCharge();
        when(vehicle.getBattery().getCharge()).thenReturn(1200.0);
        assertEquals(0.0, controller.getPower(120.0, 60.0));
        verify(costs).getChargingPrice_kWh(person.getId(), charger.getId());
    }

    @Test
    void firstPowerQueryIsFirstExecutableTickNotStrategyConstructionTime() {
        when(vehicle.getBattery().getCharge()).thenReturn(600.0);
        var controller = create(activitySlot(240.0));
        assertEquals(10.0, controller.getPower(120.0, 60.0));
        assertEquals(0.0, controller.getPower(180.0, 60.0));
        assertEquals(0.0, controller.getPower(60.0, 60.0));
    }

    @Test
    void maximumSocAndCompatiblePowerDeterminePartialFinalInterval() {
        WithinDayEvUtils.setMaximumSoc(vehicle.getVehicleSpecification().getMatsimVehicle(), 0.75);
        var controller = create(activitySlot(240.0));
        assertEquals(10.0, controller.getPower(60.0, 60.0));
        assertEquals(5.0, controller.getPower(120.0, 60.0));
        assertEquals(0.0, controller.getPower(180.0, 60.0));
        verify(vehicle.getChargingPower()).calcChargingPower(charger.getSpecification());
    }

    @Test
    void alreadyAtMaximumSocDoesNotCharge() {
        WithinDayEvUtils.setMaximumSoc(vehicle.getVehicleSpecification().getMatsimVehicle(), 0.5);
        when(vehicle.getBattery().getCharge()).thenReturn(600.0);
        assertEquals(0.0, create(activitySlot(240.0)).getPower(60.0, 60.0));
    }

    @Test
    void pricesSelectCheapIntervalsAndQueriesDoNotReoptimize() {
        when(costs.getChargingPrice_kWh(person.getId(), charger.getId()))
                .thenReturn(TimeSequence.readDouble("3.0;120=1.0;180=2.0"));
        WithinDayEvUtils.setMaximumSoc(vehicle.getVehicleSpecification().getMatsimVehicle(), 0.75);
        var controller = create(activitySlot(240.0));
        assertEquals(0.0, controller.getPower(60.0, 60.0));
        when(vehicle.getBattery().getCharge()).thenReturn(1200.0);
        assertEquals(10.0, controller.getPower(120.0, 60.0));
        assertEquals(5.0, controller.getPower(180.0, 60.0));
        assertEquals(10.0, controller.getPower(120.0, 60.0));
        assertEquals(0.0, controller.getPower(240.0, 60.0));
        verify(vehicle.getBattery(), times(1)).getCharge();
    }

    @Test
    void activitySlotUsesRuntimeCopyRatherThanSelectedPopulationPlan() {
        var selectedActivity = PopulationUtils.createActivityFromCoord("work", new Coord(0.0, 0.0));
        selectedActivity.setEndTime(120.0);
        person.getSelectedPlan().addActivity(selectedActivity);
        PopulationUtils.copyFromTo(person.getSelectedPlan(), runtimePlan);
        var runtimeActivity = (Activity) runtimePlan.getPlanElements().getFirst();
        runtimeActivity.setEndTime(180.0);
        assertNotSame(selectedActivity, runtimeActivity);
        var controller = create(new DefaultActivityBasedChargingSlot(runtimeActivity, runtimeActivity, charger));
        assertEquals(10.0, controller.getPower(60.0, 60.0));
        assertEquals(10.0, controller.getPower(120.0, 60.0));
        assertEquals(0.0, controller.getPower(180.0, 60.0));
    }

    @Test
    void activitySlotSpanningActivitiesTracksIntermediateTravelTime() {
        var slot = activitySlot(120.0);
        var leg = PopulationUtils.createLeg("walk");
        leg.setTravelTime(60.0);
        runtimePlan.addLeg(leg);
        var endActivity = PopulationUtils.createActivityFromCoord("work", new Coord(0.0, 0.0));
        endActivity.setMaximumDuration(120.0);
        runtimePlan.addActivity(endActivity);
        when(vehicle.getBattery().getCapacity()).thenReturn(3600.0);
        var controller = create(new DefaultActivityBasedChargingSlot(slot.getStartActivity(), endActivity, charger));
        for (double time = 60.0; time < 300.0; time += 60.0) {
            assertEquals(10.0, controller.getPower(time, 60.0));
        }
        assertEquals(0.0, controller.getPower(300.0, 60.0));
    }

    @Test
    void durationBasedActivityUsesActualStartNotFirstPowerQuery() {
        var slot = activitySlot(240.0);
        slot.getStartActivity().setEndTimeUndefined();
        slot.getStartActivity().setStartTime(60.0);
        slot.getStartActivity().setMaximumDuration(180.0);
        when(vehicle.getBattery().getCapacity()).thenReturn(1800.0);
        var controller = create(slot);
        assertEquals(10.0, controller.getPower(120.0, 60.0));
        assertEquals(10.0, controller.getPower(180.0, 60.0));
        assertEquals(0.0, controller.getPower(240.0, 60.0));
    }

    @Test
    void lateFirstQueryReturnsEmptyScheduleWithoutMovingDeparture() {
        var controller = create(activitySlot(120.0));
        assertEquals(0.0, controller.getPower(180.0, 60.0));
    }

    @Test
    void reusablePolicyCreatesIndependentSessionSchedules() {
        var first = create(activitySlot(240.0));
        assertEquals(10.0, first.getPower(60.0, 60.0));
        when(vehicle.getBattery().getCharge()).thenReturn(1200.0);
        var second = create(activitySlot(360.0));
        assertEquals(0.0, second.getPower(120.0, 60.0));
        assertEquals(10.0, first.getPower(120.0, 60.0));
        assertEquals(0.0, first.getPower(180.0, 60.0));
    }

    @Test
    void activitySlotEndingInsideAnIntervalKeepsThatWholeInterval() {
        when(vehicle.getBattery().getCapacity()).thenReturn(1800.0);
        var controller = create(activitySlot(121.0));
        assertEquals(10.0, controller.getPower(60.0, 60.0));
        assertEquals(10.0, controller.getPower(120.0, 60.0));
        assertEquals(0.0, controller.getPower(180.0, 60.0));
    }

    @Test
    void legBasedSlotUsesAgentsScheduledEndNotUndefinedActivityEndOrFullDurationAgain() {
        var waiting = PopulationUtils.createActivityFromCoord(WithinDayEvEngine.WAIT_ACTIVITY_TYPE, new Coord(0.0, 0.0));
        waiting.setMaximumDuration(180.0);
        runtimePlan.addActivity(waiting);
        when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(waiting);
        when(agent.getActivityEndTime()).thenReturn(240.0);
        when(vehicle.getBattery().getCapacity()).thenReturn(1800.0);
        assertTrue(waiting.getEndTime().isUndefined());
        var controller = create(new DefaultLegBasedChargingSlot(PopulationUtils.createLeg("car"), 180.0, charger));
        assertEquals(10.0, controller.getPower(120.0, 60.0));
        assertEquals(10.0, controller.getPower(180.0, 60.0));
        assertEquals(0.0, controller.getPower(240.0, 60.0));
    }

    @Test
    void legBasedSlotRejectsUnexpectedCurrentActivity() {
        var slot = activitySlot(240.0);
        when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(slot.getStartActivity());
        var controller = create(new DefaultLegBasedChargingSlot(PopulationUtils.createLeg("car"), 180.0, charger));
        assertThrows(IllegalStateException.class, () -> controller.getPower(120.0, 60.0));
    }

    @Test
    void dynamicControllerLeavesUnpluggingToWithinDayEngine() {
        var controller = create(activitySlot(180.0));
        controller.getPower(60.0, 60.0);
        assertFalse(controller.isChargingCompleted(360.0));
        assertTrue(Double.isNaN(controller.calcRemainingEnergyToCharge(60.0)));
        assertEquals(Double.POSITIVE_INFINITY, controller.calcRemainingTimeToCharge(60.0));
    }

    @Test
    void policyInformationCopiesAndRoundTripsWithoutRuntimeSchedule() {
        Person person = mock(Person.class);
        Plan personPlan = mock(Plan.class);
        var plan = new ChargingPlan();
        var information = strategy.apply(person, personPlan, plan);
        assertEquals(MyopicSmartPowerStrategy.Information.class, strategy.getInformationType());
        assertEquals(MyopicSmartPowerStrategy.NAME, information.getStrategy());
        assertNotSame(information, information.copy());
        assertEquals(MyopicSmartPowerStrategy.NAME, information.copy().getStrategy());
        plan.setPowerInformation(information);
        var plans = new ChargingPlans();
        plans.addChargingPlan(plan);
        var converter = new ChargingPlansConverter(Map.of(MyopicSmartPowerStrategy.NAME, strategy.getInformationType()));
        String json = converter.convertToString(plans);
        assertFalse(json.contains("schedule"));
        var restored = converter.convert(json).getSelectedPlan().getPowerInformation();
        assertInstanceOf(MyopicSmartPowerStrategy.Information.class, restored);
        assertEquals(MyopicSmartPowerStrategy.NAME, restored.getStrategy());
    }

    private ChargingSlot activitySlot(double endTime) {
        var activity = PopulationUtils.createActivityFromCoord("work", new Coord(0.0, 0.0));
        activity.setEndTime(endTime);
        runtimePlan.addActivity(activity);
        return new DefaultActivityBasedChargingSlot(activity, activity, charger);
    }

    private ChargingStrategy create(ChargingSlot slot) {
        var factory = new StrategicChargingSlotFactory();
        var alternative = new StrategicChargingAlternative(charger.getId(), slot.getDuration(), UniformChargingTariff.ID);
        var strategicSlot = slot.isLegBased()
                ? factory.createLegBased(slot.getLeg(), slot.getDuration(), charger, null, alternative)
                : factory.createActivityBased(slot.getStartActivity(), slot.getEndActivity(), charger, null, alternative);
        return strategy.createChargingStrategy(0.0, person, vehicle, strategicSlot,
                ChargingAgentContext.forAgent(agent, strategicSlot,
                        TimeInterpretation.create(ConfigUtils.createConfig())), new MyopicSmartPowerStrategy.Information());
    }
}
