package org.matsim.contrib.ev.withinday;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Message;
import org.matsim.api.core.v01.MobsimMessageCollector;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.ChargingListener;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.fleet.ElectricFleet;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructure;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotFactory;
import org.matsim.contrib.ev.strategic.StrategicChargingAlternative;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotFactory.HasChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.power.DailySmartPowerStrategy.DailyInformation;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.HasChargingTariff;
import org.matsim.contrib.ev.withinday.events.StartChargingProcessEvent;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.mobsim.dsim.DistributedMobsimAgent;
import org.matsim.core.mobsim.dsim.DistributedMobsimVehicle;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.MobsimTimer;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.qsim.ActivityEngine;
import org.matsim.core.mobsim.qsim.InternalInterface;
import org.matsim.core.mobsim.qsim.agents.HasModifiablePlan;
import org.matsim.core.mobsim.qsim.agents.BasicPlanAgentImpl;
import org.matsim.core.mobsim.qsim.interfaces.Netsim;
import org.matsim.core.mobsim.qsim.qnetsimengine.QVehicleFactory;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.dsim.simulation.net.ParkedVehicles;
import org.matsim.dsim.simulation.net.SimNetwork;
import org.matsim.vehicles.VehicleUtils;
import org.mockito.ArgumentCaptor;

class DistributedWithinDayEvEngineTest {
    private DistributedWithinDayEvEngine engine;
    private final WithinDayChargingStrategyProvider provider = mock(WithinDayChargingStrategyProvider.class);
    private final ChargingScheduler scheduler = mock(ChargingScheduler.class);
    private final ActivityEngine delegate = mock(ActivityEngine.class);
    private final MobsimMessageCollector transfer = mock(MobsimMessageCollector.class);
    private final ChargingSlotProvider slots = mock(ChargingSlotProvider.class);
    private final ChargingAlternativeProvider alternatives = mock(ChargingAlternativeProvider.class);
    private final EventsManager events = mock(EventsManager.class);
    private final Charger charger = mock(Charger.class, RETURNS_DEEP_STUBS);
    private final ElectricVehicle ev = mock(ElectricVehicle.class);
    private final ElectricFleet fleet = mock(ElectricFleet.class);
    private final ChargingStrategy strategy = mock(ChargingStrategy.class);
    private final ChargingListener listener = mock(ChargingListener.class);
    private MobsimAgent agent;
    private Person person;
    private Plan plan;
    private Activity home;
    private ChargingSlot slot;

    @BeforeEach
    void setUp() {
        var scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        person = PopulationUtils.getFactory().createPerson(Id.createPersonId("driver"));
        WithinDayEvEngine.activate(person);
        scenario.getPopulation().addPerson(person);
        plan = PopulationUtils.createPlan(person);
        person.addPlan(plan);
        home = PopulationUtils.createActivityFromLinkId("home", Id.createLinkId("home"));
        home.setEndTime(1000);
        plan.addActivity(home);
        var leg = PopulationUtils.createLeg("car");
        leg.setRoutingMode("car");
        leg.setRoute(RouteUtils.createLinkNetworkRouteImpl(home.getLinkId(), Id.createLinkId("work")));
        plan.addLeg(leg);
        plan.addActivity(PopulationUtils.createActivityFromLinkId("work", Id.createLinkId("work")));
        when(ev.getId()).thenReturn(Id.createVehicleId("ev"));
        VehicleUtils.insertVehicleIdsIntoPersonAttributes(person, Map.of("car", ev.getId()));
        when(charger.getId()).thenReturn(Id.create("charger", Charger.class));
        when(charger.getLink().getId()).thenReturn(Id.createLinkId("charger"));
        var infrastructure = mock(ChargingInfrastructure.class);
        var chargerMap = com.google.common.collect.ImmutableMap.of(charger.getId(), charger);
        when(infrastructure.getChargers()).thenReturn(chargerMap);
        when(fleet.getVehicle(ev.getId())).thenReturn(ev);
        agent = mock(MobsimAgent.class, withSettings().extraInterfaces(
                PlanAgent.class, HasModifiablePlan.class, DistributedMobsimAgent.class));
        when(agent.getId()).thenReturn(person.getId());
        when(((PlanAgent) agent).getCurrentPlan()).thenReturn(plan);
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(plan);
        when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(home);
        when(delegate.handleActivity(any())).thenReturn(true);
        var parked = mock(ParkedVehicles.class);
        when(parked.unpark(eq(ev.getId()), any())).thenReturn(mock(DistributedMobsimVehicle.class));
        engine = new DistributedWithinDayEvEngine(new WithinDayEvConfigGroup(), provider, delegate, fleet,
                scenario.getVehicles(), slots, scheduler, events, scenario, TimeInterpretation.create(scenario.getConfig()),
                parked, transfer, mock(SimNetwork.class), alternatives, infrastructure,
                mock(QVehicleFactory.class), new StrategicChargingSlotFactory());
        var timer = new MobsimTimer(1);
        timer.setTime(100);
        var netsim = mock(Netsim.class);
        when(netsim.getSimTimer()).thenReturn(timer);
        var internal = mock(InternalInterface.class);
        when(internal.getMobsim()).thenReturn(netsim);
        engine.setInternalInterface(internal);
        when(provider.createChargingStrategy(anyDouble(), any(), any(), any(), any())).thenReturn(strategy);
        when(provider.createChargingListener(anyDouble(), any(), any(), any(), any())).thenReturn(listener);
        var reference = new ChargingPlanActivity(0, 0, charger.getId(), Id.create("tariff", ChargingTariff.class), false);
        // Deliberately use a source-partition charger with the same ID.
        var staleCharger = mock(Charger.class, RETURNS_DEEP_STUBS);
        var chargerId = charger.getId();
        var chargerLinkId = charger.getLink().getId();
        when(staleCharger.getId()).thenReturn(chargerId);
        when(staleCharger.getLink().getId()).thenReturn(chargerLinkId);
        slot = new StrategicChargingSlotFactory().createActivityBased(home, home, staleCharger, reference);
    }

    @Test
    void configuredStrategyAndListenerAreUsedForOrdinaryAttempts() {
        var plug = PopulationUtils.createActivityFromLinkId(WithinDayEvEngine.PLUG_ACTIVITY_TYPE, charger.getLink().getId());
        plug.getAttributes().putAttribute(WithinDayEvEngine.CHARGING_SLOT_ATTRIBUTE, slot);
        when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(plug);
        when(((PlanAgent) agent).getPreviousPlanElement()).thenReturn(plan.getPlanElements().get(1));
        assertTrue(engine.handleActivity(agent));
        assertStrategyContext();
        var callbacks = callbacks();
        callbacks.notifyChargingStarted(ev, 110);
        verify(scheduler).scheduleUntilUnplugActivity(agent, home, home);
        verify(listener).notifyChargingStarted(ev, 110);
        callbacks.notifyChargingEnded(ev, 200);
        verify(listener).notifyChargingEnded(ev, 200);
    }

    @Test
    void sameChargerTariffChangeReachesTheConfiguredStrategyWithItsOpportunity() {
        var plug = PopulationUtils.createActivityFromLinkId(WithinDayEvEngine.PLUG_ACTIVITY_TYPE, charger.getLink().getId());
        plug.getAttributes().putAttribute(WithinDayEvEngine.CHARGING_SLOT_ATTRIBUTE, slot);
        plan.getPlanElements().add(2, plug);
        var leg = plan.getPlanElements().get(1);
        when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(leg);
        when(((PlanAgent) agent).getPreviousPlanElement()).thenReturn(home);
        var tariffId = Id.create("alternative-tariff", ChargingTariff.class);
        var proposal = new StrategicChargingAlternative(charger.getId(), 0, tariffId);
        doAnswer(invocation -> {
            Consumer<Optional<ChargingAlternative>> callback = invocation.getArgument(4);
            callback.accept(Optional.of(proposal));
            return null;
        }).when(alternatives).findEnrouteAlternativeAsync(anyDouble(), any(), same(ev), any(), any());

        engine.handleDeparture(100, agent, home.getLinkId());
        when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(plug);
        engine.handleActivity(agent);
        var liveSlot = ArgumentCaptor.forClass(ChargingSlot.class);
        verify(provider).createChargingStrategy(anyDouble(), same(person), same(ev), liveSlot.capture(), any(ChargingAgentContext.class));
        assertEquals(tariffId, ((HasChargingTariff) liveSlot.getValue()).getTariffId());
        assertSame(((HasChargingPlanActivity) slot).getChargingPlanActivity(),
                ((HasChargingPlanActivity) liveSlot.getValue()).getChargingPlanActivity());
        assertNotEquals(tariffId, ((HasChargingTariff) slot).getTariffId());
    }

    @Test
    void chargingMetadataSurvivesCoreAgentMessagesUsingTheEvTransferHooks() {
        var chargingPlan = new ChargingPlan();
        var opportunity = ((HasChargingPlanActivity) slot).getChargingPlanActivity();
        chargingPlan.addChargingActivity(opportunity);
        var information = new DailyInformation();
        information.targetSocs.add(0.6);
        chargingPlan.setPowerInformation(information);
        var metadata = ChargingPlans.get(plan);
        metadata.addChargingPlan(chargingPlan);
        engine.onAgentLeavesPartition((DistributedMobsimAgent) agent, 1);

        var scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        scenario.getPopulation().addPerson(person);
        var message = new BasicPlanAgentImpl.BasicPlanAgentMessage(person.getId(), plan.getPlanElements(),
                0, 1000, 0, MobsimAgent.State.ACTIVITY, home.getLinkId(), 0);
        var restored = new BasicPlanAgentImpl(message, scenario, events, new MobsimTimer(1),
                TimeInterpretation.create(scenario.getConfig()));
        assertNull(restored.getModifiablePlan().getAttributes().getAttribute(ChargingPlans.ATTRIBUTE));

        engine.onAgentEntersPartition(restored);
        assertSame(metadata, ChargingPlans.get(restored.getModifiablePlan()));
        var selected = ChargingPlans.getSelected(restored.getModifiablePlan());
        assertSame(opportunity, selected.getChargingActivities().getFirst());
        assertSame(information, selected.getPowerInformation());
        assertEquals(0.6, ((DailyInformation) selected.getPowerInformation()).targetSocs.getFirst());

        // A later transfer must carry the current agreement, not an earlier snapshot.
        information.targetSocs.set(0, 0.7);
        engine.onAgentLeavesPartition(restored, 0);
        var next = new BasicPlanAgentImpl(restored.toMessage(), scenario, events, new MobsimTimer(1),
                TimeInterpretation.create(scenario.getConfig()));
        engine.onAgentEntersPartition(next);
        assertSame(information, ChargingPlans.getSelected(next.getModifiablePlan()).getPowerInformation());
        assertEquals(0.7, information.targetSocs.getFirst());
    }

    @Test
    void localOvernightChargingReceivesTheRuntimePlanContext() {
        prepareOvernight(true);
        engine.handleActivity(agent);
        assertStrategyContext();
    }

    @Test
    void remoteOvernightChargingCarriesPlanAndMetadataWithoutMovingTheDriver() {
        prepareOvernight(false);
        engine.handleActivity(agent);
        verifyNoInteractions(provider);
        var message = ArgumentCaptor.forClass(Message.class);
        var linkId = charger.getLink().getId();
        verify(transfer).collect(message.capture(), eq(linkId));
        engine.getMessageHandlers().get(DistributedWithinDayEvEngine.OvernightChargingMessage.class)
                .handle(List.of(message.getValue()), 101);
        assertStrategyContext();
        verify(agent, never()).endActivityAndComputeNextState(anyDouble());
    }

    private void prepareOvernight(boolean local) {
        when(slots.findSlots(person, plan, ev)).thenReturn(new java.util.ArrayList<>(List.of(slot)));
        when(transfer.isLocal(charger.getLink().getId())).thenReturn(local);
        var unplug = PopulationUtils.createActivityFromLinkId(WithinDayEvEngine.UNPLUG_ACTIVITY_TYPE, charger.getLink().getId());
        unplug.setStartTime(1000);
        when(scheduler.scheduleUnplugActivityAfterOvernightCharge(agent, home, charger)).thenReturn(unplug);
    }

    private void assertStrategyContext() {
        var liveSlot = ArgumentCaptor.forClass(ChargingSlot.class);
        var context = ArgumentCaptor.forClass(ChargingAgentContext.class);
        verify(provider).createChargingStrategy(eq(100.0), same(person), same(ev), liveSlot.capture(), context.capture());
        assertSame(plan, context.getValue().getPlan());
        assertEquals(1000, context.getValue().estimateDepartureTime(100).seconds());
        assertSame(charger, liveSlot.getValue().getCharger());
        assertSame(((HasChargingPlanActivity) slot).getChargingPlanActivity(),
                ((HasChargingPlanActivity) liveSlot.getValue()).getChargingPlanActivity());
        assertEquals(((HasChargingTariff) slot).getTariffId(), ((HasChargingTariff) liveSlot.getValue()).getTariffId());
        verify(provider).createChargingListener(eq(100.0), same(person), same(ev), same(liveSlot.getValue()), same(context.getValue()));
        verify(events).processEvent(isA(StartChargingProcessEvent.class));
    }

    private ChargingListener callbacks() {
        var callbacks = ArgumentCaptor.forClass(ChargingListener.class);
        verify(charger.getLogic()).addVehicle(same(ev), same(strategy), callbacks.capture(), eq(100.0));
        return callbacks.getValue();
    }
}
