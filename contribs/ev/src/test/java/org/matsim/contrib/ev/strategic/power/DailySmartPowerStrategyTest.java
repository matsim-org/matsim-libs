package org.matsim.contrib.ev.strategic.power;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.*;
import org.matsim.contrib.ev.infrastructure.*;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotFactory;
import org.matsim.contrib.ev.strategic.StrategicChargingAlternative;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.ManagedChargingTariff;
import org.matsim.contrib.ev.strategic.plan.*;
import org.matsim.contrib.ev.strategic.power.DailySmartPowerStrategy.DailyInformation;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;
import org.matsim.contrib.ev.withinday.WithinDayEvEngine;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.qsim.agents.HasModifiablePlan;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.VehicleUtils;

class DailySmartPowerStrategyTest {
    private Person person;
    private Plan plan;
    private Network network;
    private DailySmartPowerStrategy strategy;
    private ChargingTariff costs;
    private ChargerSpecification earlyCharger;
    private ChargerSpecification lateCharger;
    private ChargingTariffRegistry tariffs;
    private int driveModelCreations;
    private int chargingModelCreations;

    @BeforeEach
    void setUp() {
        person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        plan = PopulationUtils.createPlan(person);
        person.addPlan(plan);
        var matsimVehicle = VehicleUtils.createVehicle(Id.createVehicleId("ev"),
                VehicleUtils.createVehicleType(Id.createVehicleTypeId("type")));
        VehicleUtils.insertVehicleIdsIntoPersonAttributes(person, Map.of("car", matsimVehicle.getId()));
        var specification = mock(ElectricVehicleSpecification.class);
        when(specification.getMatsimVehicle()).thenReturn(matsimVehicle);
        when(specification.getBatteryCapacity()).thenReturn(1200.0);
        when(specification.getInitialSoc()).thenReturn(0.5);
        when(specification.getInitialCharge()).thenReturn(600.0);
        var fleet = mock(ElectricFleetSpecification.class);
        when(fleet.getVehicleSpecifications()).thenReturn(Map.of(matsimVehicle.getId(), specification));

        network = NetworkUtils.createNetwork();
        var factory = network.getFactory();
        for (int k = 0; k < 4; k++) {
            var node = factory.createNode(Id.createNodeId(k), new Coord(k * 100.0, 0.0));
            network.addNode(node);
        }
        for (int k = 0; k < 3; k++) {
            var link = factory.createLink(Id.createLinkId(k), network.getNodes().get(Id.createNodeId(k)),
                    network.getNodes().get(Id.createNodeId(k + 1)));
            link.setLength(100.0);
            network.addLink(link);
        }
        earlyCharger = charger("early");
        lateCharger = charger("late");
        var infrastructure = mock(ChargingInfrastructureSpecification.class);
        when(infrastructure.getChargerSpecifications()).thenReturn(Map.of(
                earlyCharger.getId(), earlyCharger, lateCharger.getId(), lateCharger));
        costs = mock(ChargingTariff.class);
        when(costs.getId()).thenReturn(UniformChargingTariff.ID);
        when(costs.getChargingPrice_kWh(person.getId(), earlyCharger.getId())).thenReturn(TimeSequence.of(0.8));
        when(costs.getChargingPrice_kWh(person.getId(), lateCharger.getId())).thenReturn(TimeSequence.of(0.2));
        tariffs = mock(ChargingTariffRegistry.class);
        when(tariffs.getTariff(UniformChargingTariff.ID)).thenReturn(costs);
        strategy = new DailySmartPowerStrategy(fleet, ev -> {
            driveModelCreations++;
            return (link, duration, time) -> link.getLength();
        }, ev -> {
            chargingModelCreations++;
            return charger -> 10.0;
        }, "car", network, (link, time, p, v) -> 60.0,
                TimeInterpretation.create(ConfigUtils.createConfig()), infrastructure, 60.0, 900.0, tariffs);

        addActivity("home", 60.0);
        addTrip();
        addActivity("work", 300.0);
        addTrip();
        addActivity("work", 600.0);
        addTrip();
        addActivity("home", Double.NaN);
        StrategicChargingUtils.setMinimumEndSoc(person, 0.5);
    }

    @Test
    void createsOneSetOfForecastModelsPerOptimizationWithoutCachingAcrossCalls() {
        apply(activityPlan(false));
        assertEquals(1, driveModelCreations);
        assertEquals(1, chargingModelCreations);
        verify(costs).getChargingPrice_kWh(person.getId(), earlyCharger.getId());
        verify(costs).getChargingPrice_kWh(person.getId(), lateCharger.getId());
        apply(activityPlan(false));
        assertEquals(2, driveModelCreations);
        assertEquals(2, chargingModelCreations);
    }

    @Test
    void managedTariffReceivesDailyAgreementOnlyWhenTheVehicleIsActuallyPlugged() {
        var chargingPlan = activityPlan(false);
        var information = apply(chargingPlan);
        WithinDayEvEngine.activate(person);
        chargingPlan.setPowerInformation(information);
        ChargingPlans.get(plan).addChargingPlan(chargingPlan);
        var managed = managedTariff();
        when(tariffs.getTariff(UniformChargingTariff.ID)).thenReturn(managed);
        var agent = mock(MobsimAgent.class, withSettings().extraInterfaces(HasModifiablePlan.class, PlanAgent.class));
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(plan);
        when(((PlanAgent) agent).getCurrentPlan()).thenReturn(plan);
        var vehicle = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
        when(vehicle.getBattery().getCapacity()).thenReturn(1200.0);
        var charger = mock(Charger.class);
        when(charger.getId()).thenReturn(earlyCharger.getId());
        when(charger.getSpecification()).thenReturn(earlyCharger);
        when(vehicle.getChargingPower().calcChargingPower(earlyCharger)).thenReturn(10.0);
        var work = (Activity) plan.getPlanElements().get(2);
        var slot = new StrategicChargingSlotFactory().createActivityBased(work, work, charger,
                chargingPlan.getChargingActivities().getFirst());
        var expected = mock(org.matsim.contrib.ev.charging.ChargingStrategy.class);
        var quote = org.mockito.ArgumentCaptor.forClass(DoubleUnaryOperator.class);
        when(managed.createChargingStrategy(eq(person), eq(vehicle), eq(charger), quote.capture(), any())).thenReturn(expected);
        assertSame(expected, strategy.createChargingStrategy(0, person, vehicle, slot, context(agent, slot), information));
        verify(vehicle.getBattery(), never()).getCharge();
        when(vehicle.getBattery().getCharge()).thenReturn(200.0);
        assertEquals(200.0, quote.getValue().applyAsDouble(180), 1e-6);
        assertEquals(200.0 / 1200, information.targetSocs.getFirst(), 1e-9);
        assertEquals(0.0, information.arrivalSocs.getLast(), 1e-9);
        assertEquals(800.0 / 1200, information.targetSocs.getLast(), 1e-9);
    }

    @Test
    void advertisedServicePowerConstrainsDailyPlanningEvenWhenItsPriceIsCheap() {
        var managed = managedTariff();
        when(managed.getChargingPrice_kWh(person.getId(), earlyCharger.getId())).thenReturn(TimeSequence.of(0.01));
        when(managed.getMaximumChargingPower_W(person.getId(), earlyCharger.getId())).thenReturn(TimeSequence.of(0.0));
        when(tariffs.getTariff(UniformChargingTariff.ID)).thenReturn(managed);
        var information = apply(activityPlan(false));
        assertEquals(400.0 / 1200, information.targetSocs.getFirst(), 1e-9);
        assertEquals(800.0 / 1200, information.targetSocs.getLast(), 1e-9);
    }

    private ManagedChargingTariff managedTariff() {
        var managed = mock(ManagedChargingTariff.class);
        when(managed.getChargingPrice_kWh(person.getId(), earlyCharger.getId())).thenReturn(TimeSequence.of(0.8));
        when(managed.getChargingPrice_kWh(person.getId(), lateCharger.getId())).thenReturn(TimeSequence.of(0.2));
        when(managed.getMaximumChargingPower_W(any(), any())).thenReturn(TimeSequence.of(Double.POSITIVE_INFINITY));
        return managed;
    }

    @Test
    void reconciliationSharesModelsAcrossRemainingOpportunitiesAndRefreshesTariffs() {
        var chargingPlan = activityPlan(false);
        var information = apply(chargingPlan);
        WithinDayEvEngine.activate(person);
        chargingPlan.setPowerInformation(information);
        ChargingPlans.get(plan).addChargingPlan(chargingPlan);
        var agent = mock(MobsimAgent.class, withSettings().extraInterfaces(HasModifiablePlan.class, PlanAgent.class));
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(plan);
        when(((PlanAgent) agent).getCurrentPlan()).thenReturn(plan);
        var vehicle = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
        when(vehicle.getBattery().getCapacity()).thenReturn(1200.0);
        when(vehicle.getBattery().getCharge()).thenReturn(1000.0);
        var charger = mock(Charger.class);
        when(charger.getId()).thenReturn(earlyCharger.getId());
        when(charger.getSpecification()).thenReturn(earlyCharger);
        when(vehicle.getChargingPower().calcChargingPower(earlyCharger)).thenReturn(10.0);
        var work = (Activity) plan.getPlanElements().get(2);
        var slot = new StrategicChargingSlotFactory().createActivityBased(work, work, charger,
                chargingPlan.getChargingActivities().getFirst());
        var controller = strategy.createChargingStrategy(180, person, vehicle, slot, context(agent, slot), information);
        assertEquals(0.0, controller.getPower(180, 60));
        assertEquals(2, driveModelCreations);
        assertEquals(2, chargingModelCreations);
        // Initial forecast, reconciliation, and local execution of the current session.
        verify(costs, times(3)).getChargingPrice_kWh(person.getId(), earlyCharger.getId());
        verify(costs, times(2)).getChargingPrice_kWh(person.getId(), lateCharger.getId());
        assertEquals(1000.0 / 1200, information.targetSocs.getFirst(), 1e-9);
        assertEquals(800.0 / 1200, information.targetSocs.getLast(), 1e-9);
    }

    @Test
    void ordinarySessionReconcilesSurplusWithoutRewritingCompletedTargets() {
        var chargingPlan = activityPlan(false);
        var information = apply(chargingPlan);
        WithinDayEvEngine.activate(person);
        chargingPlan.setPowerInformation(information);
        ChargingPlans.get(plan).addChargingPlan(chargingPlan);
        var agent = mock(MobsimAgent.class, withSettings().extraInterfaces(HasModifiablePlan.class, PlanAgent.class));
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(plan);
        when(((PlanAgent) agent).getCurrentPlan()).thenReturn(plan);
        var vehicle = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
        when(vehicle.getBattery().getCapacity()).thenReturn(1200.0);
        when(vehicle.getBattery().getCharge()).thenReturn(1000.0);
        var charger = mock(Charger.class);
        when(charger.getId()).thenReturn(lateCharger.getId());
        when(charger.getSpecification()).thenReturn(lateCharger);
        when(vehicle.getChargingPower().calcChargingPower(lateCharger)).thenReturn(10.0);
        var work = (Activity) plan.getPlanElements().get(4);
        var slot = new StrategicChargingSlotFactory().createActivityBased(work, work, charger,
                chargingPlan.getChargingActivities().getLast());
        var controller = strategy.createChargingStrategy(450, person, vehicle, slot, context(agent, slot), information);
        assertEquals(0.0, controller.getPower(480, 60));
        assertEquals(400.0 / 1200, information.targetSocs.getFirst(), 1e-9);
        assertEquals(1000.0 / 1200, information.targetSocs.getLast(), 1e-9);
        assertEquals(1000.0 / 1200, information.arrivalSocs.getLast(), 1e-9);
        assertEquals(2, driveModelCreations); // initial optimization and reconciliation
        assertEquals(2, chargingModelCreations);
    }

    @Test
    void allocatesToCheaperLaterSlotAndIncludesDrivingAfterLastSlot() {
        var information = apply(activityPlan(false));
        assertEquals(400.0 / 1200.0, information.targetSocs.get(0), 1e-9);
        assertEquals(800.0 / 1200.0, information.targetSocs.get(1), 1e-9);
    }

    @Test
    void fractionalDailyChargingReachesExactTerminalTarget() {
        StrategicChargingUtils.setMinimumEndSoc(person, 0.375);
        var information = apply(activityPlan(false));
        assertEquals(400.0 / 1200.0, information.targetSocs.get(0), 1e-9);
        assertEquals(650.0 / 1200.0, information.targetSocs.get(1), 1e-9);
    }

    @Test
    void chronologicalOptimizationKeepsTargetsInOriginalReferenceOrder() {
        var information = apply(activityPlan(true));
        assertEquals(800.0 / 1200.0, information.targetSocs.get(0), 1e-9);
        assertEquals(400.0 / 1200.0, information.targetSocs.get(1), 1e-9);
    }

    @Test
    void integratesPriceChangesWithinChargingIntervals() {
        when(costs.getChargingPrice_kWh(person.getId(), earlyCharger.getId()))
                .thenReturn(TimeSequence.readDouble("1.0;210=9.0"));
        when(costs.getChargingPrice_kWh(person.getId(), lateCharger.getId())).thenReturn(TimeSequence.of(4.0));
        var information = apply(activityPlan(false));
        // Early slot starts at 180: its first interval averages 5, not 1.
        assertEquals(400.0 / 1200.0, information.targetSocs.get(0), 1e-9);
        assertEquals(800.0 / 1200.0, information.targetSocs.get(1), 1e-9);
    }

    @Test
    void enrouteDurationIsRelativeToItsPredictedStart() {
        var chargingPlan = new ChargingPlan();
        chargingPlan.addChargingActivity(new ChargingPlanActivity(1, 120.0, earlyCharger.getId(), UniformChargingTariff.ID, false));
        var information = apply(chargingPlan);
        assertEquals(1000.0 / 1200.0, information.targetSocs.getFirst(), 1e-9);
    }

    @Test
    void stageActivitiesDoNotChangeMainActivityIndices() {
        var stage = PopulationUtils.createActivityFromCoord("car interaction", new Coord(0.0, 0.0));
        stage.setMaximumDuration(10.0);
        plan.getPlanElements().add(2, stage);
        var information = apply(activityPlan(false));
        assertEquals(400.0 / 1200.0, information.targetSocs.get(0), 1e-9);
        assertEquals(800.0 / 1200.0, information.targetSocs.get(1), 1e-9);
    }

    @Test
    void undefinedFinalActivityEndIsLimitedToSimulationHorizon() {
        var chargingPlan = new ChargingPlan();
        chargingPlan.addChargingActivity(new ChargingPlanActivity(3, 3, lateCharger.getId(), UniformChargingTariff.ID, false));
        assertEquals(0.5, apply(chargingPlan).targetSocs.getFirst(), 1e-9);
    }

    @Test
    void emptyChargingPlanHasEmptyInformation() {
        assertTrue(apply(new ChargingPlan()).targetSocs.isEmpty());
    }

    @Test
    void preferredTargetDoesNotOverrideHigherMinimumEndSoc() {
        StrategicChargingUtils.setTargetSoc(person, 0.1);
        assertEquals(800.0 / 1200.0, apply(activityPlan(false)).targetSocs.get(1), 1e-9);
    }

    @Test
    void physicallyImpossibleScheduleDoesNotReturnOutOfBatteryBoundsTargets() {
        StrategicChargingUtils.setMinimumEndSoc(person, 1.0);
        var chargingPlan = new ChargingPlan();
        // The battery is exhausted before reaching this opportunity. Neither
        // relaxing the terminal requirement nor policy bands can repair that.
        network.getLinks().values().forEach(link -> link.setLength(300.0));
        chargingPlan.addChargingActivity(new ChargingPlanActivity(3, 3, lateCharger.getId(), UniformChargingTariff.ID, false));
        apply(chargingPlan); // no exception, we always get a (constraint violating) plan
    }

    @Test
    void runtimeUsesChargingPlanActivityAndConvertsSocToJoulesWithLiveBattery() {
        WithinDayEvEngine.activate(person);
        var chargingPlan = activityPlan(false);
        var information = new DailyInformation(List.of(0.25, 0.625));
        chargingPlan.setPowerInformation(information);
        ChargingPlans.get(plan).addChargingPlan(chargingPlan);
        var runtimePlan = PopulationUtils.createPlan(person);
        PopulationUtils.copyFromTo(plan, runtimePlan);
        var runtimeChargingPlan = ChargingPlans.getSelected(runtimePlan);
        var chargingActivity = runtimeChargingPlan.getChargingActivities().get(1);
        assertNotSame(chargingPlan.getChargingActivities().get(1), chargingActivity,
                "QSim owns a deep copy of the charging-plan activities");
        runtimePlan.getPlanElements().clear();
        var inserted = PopulationUtils.createActivityFromCoord("ev:plug interaction", new Coord(0.0, 0.0));
        runtimePlan.addActivity(inserted);
        var work = PopulationUtils.createActivityFromCoord("work", new Coord(0.0, 0.0));
        work.setEndTime(300.0);
        runtimePlan.addActivity(work);
        var agent = mock(MobsimAgent.class, withSettings().extraInterfaces(HasModifiablePlan.class, PlanAgent.class));
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(runtimePlan);
        when(((PlanAgent) agent).getCurrentPlan()).thenReturn(runtimePlan);
        var vehicle = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
        when(vehicle.getBattery().getCapacity()).thenReturn(1200.0);
        var charger = mock(Charger.class);
        when(charger.getId()).thenReturn(lateCharger.getId());
        when(charger.getSpecification()).thenReturn(lateCharger);
        when(vehicle.getChargingPower().calcChargingPower(lateCharger)).thenReturn(10.0);
        var slotFactory = new StrategicChargingSlotFactory();
        var slot = slotFactory.createActivityBased(work, work, charger, chargingActivity);
        var controller = strategy.createChargingStrategy(0.0, person, vehicle,
                slot, context(agent, slot), information);
        verify(vehicle.getBattery(), never()).getCharge();
        when(vehicle.getBattery().getCharge()).thenReturn(300.0);
        assertEquals(7.5, controller.getPower(120.0, 60.0));
        assertEquals(0.0, controller.getPower(180.0, 60.0));

        // Alternative attempts can replace the slot (including changing its
        // kind), but must still resolve the original planned activity's target.
        var legSlot = slotFactory.createLegBased(PopulationUtils.createLeg("car"), 180.0, charger, slot, null);
        var replacementSlot = slotFactory.createActivityBased(work, work, charger, legSlot, null);
        assertSame(chargingActivity, ((StrategicChargingSlotFactory.HasChargingPlanActivity) replacementSlot)
                .getChargingPlanActivity());
        var replacement = strategy.createChargingStrategy(0.0, person, vehicle, replacementSlot, context(agent, replacementSlot), information);
        assertEquals(7.5, replacement.getPower(120.0, 60.0));
        assertEquals(0.0, replacement.getPower(180.0, 60.0));

        var recoverySlot = slotFactory.createActivityBased(work, work, charger, null,
                new StrategicChargingAlternative(charger.getId(), 0, UniformChargingTariff.ID));
        var recovery = strategy.createChargingStrategy(0.0, person, vehicle,
                recoverySlot, context(agent, recoverySlot), information);
        assertEquals(10.0, recovery.getPower(120.0, 60.0));
        assertEquals(5.0, recovery.getPower(180.0, 60.0),
                "An unplanned session uses myopic full charging, not a planned target");

        work.setEndTimeUndefined();
        var overnight = strategy.createChargingStrategy(0.0, person, vehicle,
                slot, context(agent, slot), information);
        assertEquals(7.5, overnight.getPower(120.0, 60.0),
                "An undefined final activity end must use the finite simulation horizon");
        var afterHorizon = strategy.createChargingStrategy(0.0, person, vehicle,
                slot, context(agent, slot), information);
        assertEquals(0.0, afterHorizon.getPower(960.0, 60.0));
    }

    @Test
    void informationSurvivesCopyAndJsonRoundTripWithoutAliasing() {
        var chargingPlan = activityPlan(false);
        var information = apply(chargingPlan);
        chargingPlan.setPowerInformation(information);
        var plans = new ChargingPlans();
        plans.addChargingPlan(chargingPlan);
        var converter = new ChargingPlansConverter(Map.of(DailySmartPowerStrategy.NAME, DailyInformation.class));
        var restored = (DailyInformation) converter.convert(converter.convertToString(plans))
                .getSelectedPlan().getPowerInformation();
        assertEquals(information.targetSocs, restored.targetSocs);
        assertEquals(information.arrivalSocs, restored.arrivalSocs);
        assertEquals(information.forecast.startTimes, restored.forecast.startTimes);
        assertEquals(information.forecast.endTimes, restored.forecast.endTimes);
        assertEquals(information.forecast.consumptionBefore, restored.forecast.consumptionBefore);
        assertEquals(information.forecast.finalConsumption, restored.forecast.finalConsumption);
        var copy = (DailyInformation) information.copy();
        assertEquals(information.targetSocs, copy.targetSocs);
        copy.arrivalSocs.set(0, -1.0);
        copy.forecast.consumptionBefore.set(0, -1.0);
        assertNotEquals(copy.arrivalSocs, information.arrivalSocs);
        assertNotEquals(copy.forecast.consumptionBefore, information.forecast.consumptionBefore);
        copy.targetSocs.set(0, 0.0);
        assertNotEquals(copy.targetSocs, information.targetSocs);
        assertEquals(DailySmartPowerStrategy.NAME, copy.getStrategy());
    }

    @Test
    void legacyDailyInformationWithoutForecastsStillDeserializes() {
        var converter = new ChargingPlansConverter(Map.of(DailySmartPowerStrategy.NAME, DailyInformation.class));
        var plans = converter.convert("{\"plans\":[{\"power\":{\"strategy\":\"daily\",\"targetSocs\":[0.3]}}],\"selected\":0}");
        var information = (DailyInformation) plans.getSelectedPlan().getPowerInformation();
        assertEquals(List.of(0.3), information.targetSocs);
        assertTrue(information.arrivalSocs.isEmpty());
        assertNull(information.forecast);
        assertNull(((DailyInformation) information.copy()).forecast);
    }

    private ChargingAgentContext context(MobsimAgent agent, ChargingSlot slot) {
        return ChargingAgentContext.forAgent(agent, slot,
                TimeInterpretation.create(ConfigUtils.createConfig()));
    }

    private DailyInformation apply(ChargingPlan chargingPlan) {
        return (DailyInformation) strategy.apply(person, plan, chargingPlan);
    }

    private ChargingPlan activityPlan(boolean reversed) {
        var chargingPlan = new ChargingPlan();
        var early = new ChargingPlanActivity(1, 1, earlyCharger.getId(), UniformChargingTariff.ID, false);
        var late = new ChargingPlanActivity(2, 2, lateCharger.getId(), UniformChargingTariff.ID, false);
        chargingPlan.addChargingActivity(reversed ? late : early);
        chargingPlan.addChargingActivity(reversed ? early : late);
        return chargingPlan;
    }

    private ChargerSpecification charger(String id) {
        return ImmutableChargerSpecification.newBuilder().id(Id.create(id, Charger.class))
                .linkId(Id.createLinkId(0)).chargerType("default").plugCount(1).plugPower(10.0).build();
    }

    private void addActivity(String type, double end) {
        Activity activity = PopulationUtils.createActivityFromCoord(type, new Coord(0.0, 0.0));
        if (!Double.isNaN(end)) {
            activity.setEndTime(end);
        }
        plan.addActivity(activity);
    }

    private void addTrip() {
        var leg = PopulationUtils.createLeg("car");
        leg.setTravelTime(120.0);
        leg.setRoute(RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId(0), List.of(Id.createLinkId(1)), Id.createLinkId(2)));
        plan.addLeg(leg);
    }
}
