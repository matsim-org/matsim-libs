package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.BatteryCharging;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.*;
import org.matsim.contrib.ev.strategic.access.ChargerAccess;
import org.matsim.contrib.ev.strategic.infrastructure.ChargerProvider;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.power.*;
import org.matsim.contrib.ev.strategic.tariff.*;
import org.matsim.contrib.ev.withinday.*;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.qsim.agents.HasModifiablePlan;
import org.matsim.core.mobsim.qsim.interfaces.Netsim;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.api.experimental.events.EventsManager;
import org.mockito.ArgumentCaptor;

class OnlineChargingTariffTest {
    private final StrategicChargingSlotFactory factory = new StrategicChargingSlotFactory();
    private final Id<ChargingTariff> originalTariff = Id.create("original", ChargingTariff.class);
    private final Id<ChargingTariff> updatedTariff = Id.create("updated", ChargingTariff.class);

    @Test
    void replacementsKeepPlannedIdentityButUseTheNewTariff() {
        var original = charger("original", 0);
        var replacement = charger("replacement", 1);
        var work = PopulationUtils.createActivityFromCoord("work", new Coord(0, 0));
        var planned = new ChargingPlanActivity(0, 0, original.getId(), originalTariff, false);
        var slot = factory.createActivityBased(work, work, original, planned);
        var alternative = new StrategicChargingAlternative(replacement.getId(), 120, updatedTariff);
        var replaced = factory.createLegBased(PopulationUtils.createLeg("car"), 120, replacement, slot, alternative);
        assertSame(planned, ((StrategicChargingSlotFactory.HasChargingPlanActivity) replaced).getChargingPlanActivity());
        assertEquals(updatedTariff, ((HasChargingTariff) replaced).getTariffId());
        assertEquals(originalTariff, planned.getTariffId(), "Live changes must not rewrite durable plan information");

        var copy = factory.createActivityBased(work, work, replacement, replaced, null);
        assertEquals(updatedTariff, ((HasChargingTariff) copy).getTariffId());
        assertSame(planned, ((StrategicChargingSlotFactory.HasChargingPlanActivity) copy).getChargingPlanActivity());
    }

    @Test
    void tariffCanChangeWithoutChangingChargerOrDuration() {
        var charger = charger("charger", 0);
        var leg = PopulationUtils.createLeg("car");
        var planned = new ChargingPlanActivity(1, 120, charger.getId(), originalTariff, false);
        var slot = factory.createLegBased(leg, 120, charger, planned);
        var replacement = factory.createLegBased(leg, 120, charger, slot,
                new StrategicChargingAlternative(charger.getId(), 120, updatedTariff));
        assertEquals(updatedTariff, ((HasChargingTariff) replacement).getTariffId());
        assertSame(leg, replacement.getLeg());
    }

    @Test
    void spontaneousSlotHasATariffButNoPlannedActivity() {
        var charger = charger("charger", 0);
        var slot = factory.createLegBased(PopulationUtils.createLeg("car"), 120, charger, null,
                new StrategicChargingAlternative(charger.getId(), 120, updatedTariff));
        assertNull(((StrategicChargingSlotFactory.HasChargingPlanActivity) slot).getChargingPlanActivity());
        assertEquals(updatedTariff, ((HasChargingTariff) slot).getTariffId());
    }

    @Test
    void cheapestChooserIncludesSessionFeesAndFiltersIneligibleTariffs() {
        var charger = charger("charger", 0);
        var person = person();
        var vehicle = vehicle(charger);
        var energyCheap = tariff("energyCheap", 0.1, 10, true);
        var sessionCheap = tariff("sessionCheap", 0.5, 0, true);
        var ineligible = tariff("ineligible", 0, 0, false);
        var registry = ChargingTariffRegistry.build(List.of(() -> List.of(energyCheap, sessionCheap, ineligible)));
        var chooser = new CheapestChargingTariffChooser(registry);
        assertSame(sessionCheap, chooser.chooseTariff(60, person, vehicle, charger.getSpecification(), 240).orElseThrow());
        //assertSame(sessionCheap, chooser.chooseTariff(60, person, vehicle, charger.getSpecification(),
        //        Double.POSITIVE_INFINITY).orElseThrow());
        verify(ineligible, never()).calculateChargingCost(any(), any(), anyDouble(), anyDouble(), any());
        var empty = new CheapestChargingTariffChooser(ChargingTariffRegistry.build(List.of(() -> List.of(ineligible))));
        assertTrue(empty.chooseTariff(60, person, vehicle, charger.getSpecification(), 240).isEmpty());
    }

    @Test
    void onlineSearchSkipsCloserChargerWithoutTariffInBothSyncAndAsyncPaths() {
        var scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        var person = person();
        var plan = person.getSelectedPlan();
        var work = PopulationUtils.createActivityFromCoord("work", new Coord(0, 0));
        work.setEndTime(300);
        plan.addActivity(work);
        var original = charger("original", 0);
        var near = charger("near", 1);
        var far = charger("far", 2);
        var slot = factory.createActivityBased(work, work, original,
                new ChargingPlanActivity(0, 0, original.getId(), originalTariff, false));
        var vehicle = vehicle(original);
        var chargers = mock(ChargerProvider.class);
        var candidates = List.of(original.getSpecification(), near.getSpecification(), far.getSpecification());
        when(chargers.findChargers(any(), any(), any())).thenReturn(candidates);
        var infrastructure = mock(ChargingInfrastructure.class);
        var map = ImmutableMap.of(original.getId(), original, near.getId(), near, far.getId(), far);
        when(infrastructure.getChargers()).thenReturn(map);
        var access = mock(ChargerAccess.class);
        when(access.hasAccess(any(), any(Charger.class))).thenReturn(true);
        var chooser = mock(ChargingTariffChooser.class);
        var tariff = tariff("updated", 0.2, 0, true);
        when(chooser.chooseTariff(anyDouble(), any(), any(), eq(candidates.get(1)), anyDouble())).thenReturn(Optional.empty());
        when(chooser.chooseTariff(anyDouble(), any(), any(), eq(candidates.get(2)), anyDouble())).thenReturn(Optional.of(tariff));
        var provider = new StrategicChargingAlternativeProvider(scenario, chargers, infrastructure, access,
                StrategicChargingConfigGroup.AlternativeSearchStrategy.Naive, true,
                TimeInterpretation.create(scenario.getConfig()), null, null, 2, chooser);

        var result = provider.findAlternative(60, person, plan, vehicle, slot, List.of());
        assertEquals(far.getId(), result.getCharger());
        assertEquals(updatedTariff, ((HasChargingTariff) result).getTariffId());
        var agent = mock(PlanAgent.class);
        when(agent.getCurrentPlan()).thenReturn(plan);
        var asyncResult = new AtomicReference<Optional<ChargingAlternative>>();
        provider.findAlternativeAsync(60, agent, vehicle, slot, List.of(), asyncResult::set);
        assertEquals(far.getId(), asyncResult.get().orElseThrow().getCharger());
        assertEquals(updatedTariff, ((HasChargingTariff) asyncResult.get().orElseThrow()).getTariffId());

        when(chooser.chooseTariff(anyDouble(), any(), any(), eq(candidates.get(2)), anyDouble())).thenReturn(Optional.empty());
        assertNull(provider.findAlternative(60, person, plan, vehicle, slot, List.of()));
        provider.findAlternativeAsync(60, agent, vehicle, slot, List.of(), asyncResult::set);
        assertTrue(asyncResult.get().isEmpty());
    }

    @Test
    void criticalChargingSelectsATariffBeforeCommittingToACharger() {
        var person = person();
        CriticalAlternativeProvider.setCriticalSoC(person, 0.5);
        var fast = charger("fast", 0);
        var slow = charger("slow", 1);
        var vehicle = vehicle(fast);
        when(vehicle.getBattery().getCharge()).thenReturn(100.0);
        var charging = mock(BatteryCharging.class);
        when(vehicle.getChargingPower()).thenReturn(charging);
        when(charging.calcChargingTime(eq(fast.getSpecification()), anyDouble())).thenReturn(60.0);
        when(charging.calcChargingTime(eq(slow.getSpecification()), anyDouble())).thenReturn(120.0);
        var chargers = mock(ChargerProvider.class);
        var candidates = List.of(fast.getSpecification(), slow.getSpecification());
        when(chargers.findChargers(any(), any(), any())).thenReturn(candidates);
        var chooser = mock(ChargingTariffChooser.class);
        when(chooser.chooseTariff(anyDouble(), any(), any(), eq(candidates.get(0)), anyDouble())).thenReturn(Optional.empty());
        var tariff = tariff("updated", 0.2, 0, true);
        when(chooser.chooseTariff(anyDouble(), any(), any(), eq(candidates.get(1)), anyDouble())).thenReturn(Optional.of(tariff));
        var config = new StrategicChargingConfigGroup();
        config.setMinimumEnrouteChargingDuration(1800);
        var provider = new CriticalAlternativeProvider(null, null, chargers, config, mock(Netsim.class), chooser);
        var agent = mock(PlanAgent.class);
        when(agent.getCurrentPlan()).thenReturn(person.getSelectedPlan());
        when(agent.getCurrentPlanElement()).thenReturn(PopulationUtils.createLeg("car"));
        var result = new AtomicReference<Optional<ChargingAlternative>>();
        provider.findEnrouteAlternativeAsync(60, agent, vehicle, null, result::set);
        var alternative = result.get().orElseThrow();
        assertEquals(slow.getId(), alternative.getCharger());
        assertEquals(1800, alternative.getDuration());
        assertEquals(updatedTariff, ((HasChargingTariff) alternative).getTariffId());
        when(chooser.chooseTariff(anyDouble(), any(), any(), eq(candidates.get(1)), anyDouble())).thenReturn(Optional.empty());
        provider.findEnrouteAlternativeAsync(60, agent, vehicle, null, result::set);
        assertTrue(result.get().isEmpty());
    }

    @Test
    void liveTariffFeedsBothPowerStrategiesAndTheSettlementListener() {
        var person = person();
        WithinDayEvUtils.activate(person);
        var plan = person.getSelectedPlan();
        var work = PopulationUtils.createActivityFromCoord("work", new Coord(0, 0));
        work.setEndTime(240);
        plan.addActivity(work);
        var charger = charger("charger", 0);
        var vehicle = vehicle(charger);
        var planned = new ChargingPlanActivity(0, 0, charger.getId(), originalTariff, false);
        var chargingPlan = new ChargingPlan();
        chargingPlan.addChargingActivity(planned);
        ChargingPlans.get(plan).addChargingPlan(chargingPlan);
        var initial = factory.createActivityBased(work, work, charger, planned);
        var live = factory.createActivityBased(work, work, charger, initial,
                new StrategicChargingAlternative(charger.getId(), 0, updatedTariff));
        var updated = tariff("updated", 0.2, 0, true);
        when(updated.getChargingPrice_kWh(any(), any())).thenReturn(TimeSequence.readDouble("3;180=1"));
        var registry = ChargingTariffRegistry.build(List.of(() -> List.of(updated)));
        var time = TimeInterpretation.create(ConfigUtils.createConfig());
        var agent = mock(MobsimAgent.class, withSettings().extraInterfaces(HasModifiablePlan.class, PlanAgent.class));
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(plan);
        when(((PlanAgent) agent).getCurrentPlan()).thenReturn(plan);

        var context = ChargingAgentContext.forAgent(agent, live, time);
        var myopic = new MyopicSmartPowerStrategy(60, registry);
        var myopicController = myopic.createChargingStrategy(60, person, vehicle, live, context, null);
        assertEquals(5, myopicController.getPower(120, 60));
        assertEquals(10, myopicController.getPower(180, 60));

        var daily = new DailySmartPowerStrategy(null, null, null, "car", null, null, time, null, 60, 300, registry);
        var info = new DailySmartPowerStrategy.DailyInformation();
        info.targetSocs = List.of(0.5);
        var dailyController = daily.createChargingStrategy(60, person, vehicle, live, context, info);
        assertEquals(0, dailyController.getPower(120, 60));
        assertEquals(5, dailyController.getPower(180, 60));

        var spontaneous = factory.createActivityBased(work, work, charger, null,
                new StrategicChargingAlternative(charger.getId(), 0, updatedTariff));
        var spontaneousContext = ChargingAgentContext.forAgent(agent, spontaneous, time);
        var spontaneousMyopic = myopic.createChargingStrategy(60, person, vehicle, spontaneous, spontaneousContext, null);
        assertEquals(5, spontaneousMyopic.getPower(120, 60));
        assertEquals(10, spontaneousMyopic.getPower(180, 60));
        var recovery = daily.createChargingStrategy(60, person, vehicle, spontaneous, spontaneousContext, info);
        assertEquals(5, recovery.getPower(120, 60));
        assertEquals(10, recovery.getPower(180, 60));
        var events = mock(EventsManager.class);
        var provider = new StrategicChargingStrategyProvider(java.util.Map.of(), new DefaultPowerStrategy(), events, true, Optional.empty());
        provider.createChargingListener(60, person, vehicle, spontaneous, spontaneousContext).notifyChargingStarted(vehicle, 120);
        var event = ArgumentCaptor.forClass(ChargingTariffEvent.class);
        verify(events).processEvent(event.capture());
        assertEquals(updatedTariff, event.getValue().getTariffId());
    }

    private Person person() {
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        person.addPlan(PopulationUtils.createPlan(person));
        return person;
    }

    private Charger charger(String id, double x) {
        var specification = ImmutableChargerSpecification.newBuilder().id(Id.create(id, Charger.class))
                .linkId(Id.createLinkId(id)).chargerType("default").plugCount(1).plugPower(10).build();
        var charger = mock(Charger.class);
        when(charger.getId()).thenReturn(specification.getId());
        when(charger.getSpecification()).thenReturn(specification);
        when(charger.getCoord()).thenReturn(new Coord(x, 0));
        return charger;
    }

    private ElectricVehicle vehicle(Charger charger) {
        var vehicle = mock(ElectricVehicle.class, RETURNS_DEEP_STUBS);
        when(vehicle.getId()).thenReturn(Id.createVehicleId("vehicle"));
        when(vehicle.getBattery().getCapacity()).thenReturn(1200.0);
        when(vehicle.getBattery().getCharge()).thenReturn(300.0);
        when(vehicle.getChargingPower().calcChargingPower(charger.getSpecification())).thenReturn(10.0);
        return vehicle;
    }

    private ChargingTariff tariff(String id, double price, double fee, boolean available) {
        var tariff = mock(ChargingTariff.class);
        when(tariff.getId()).thenReturn(Id.create(id, ChargingTariff.class));
        when(tariff.checkAvailability(any(), any())).thenReturn(available);
        when(tariff.getChargingPrice_kWh(any(), any())).thenReturn(TimeSequence.of(price));
        when(tariff.calculateChargingCost(any(), any(), anyDouble(), anyDouble(), any())).thenAnswer(call ->
                fee + ChargingCostHelper.calculateChargingCost(call.getArgument(2), call.getArgument(3),
                        call.getArgument(4), TimeSequence.of(price)));
        return tariff;
    }
}
