package org.matsim.contrib.ev.strategic.propagation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructure;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.contrib.ev.strategic.scoring.ChargingPlanScoringParameters;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotFactory;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotProvider;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.access.ChargerAccess;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.HasChargingTariff;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.WithinDayEvEngine;
import org.matsim.contrib.ev.charging.ChargingLogic;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.strategic.power.StrategicChargingStrategyProvider;
import org.matsim.contrib.ev.strategic.power.DefaultPowerStrategy;
import org.matsim.contrib.ev.strategic.StrategicChargingListener;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.qsim.QSim;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigWriter;
import org.matsim.core.population.PopulationUtils;
import org.matsim.facilities.ActivityFacility;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

class ChargingStatePersistenceTest {
    @TempDir
    Path temp;

    private final ChargingStateStore store = new ChargingStateStore();
    private final Person person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
    private final ElectricVehicle vehicle = mock(ElectricVehicle.class);
    private final Charger charger = mock(Charger.class);
    private final ChargerAccess access = mock(ChargerAccess.class);
    private final ChargingTariff tariff = mock(ChargingTariff.class);
    private final ChargingTariffRegistry tariffs = mock(ChargingTariffRegistry.class);
    private final ChargingInfrastructure infrastructure = mock(ChargingInfrastructure.class);
    private final ChargingSlotFinder finder = mock(ChargingSlotFinder.class);

    @BeforeEach
    void setup() {
        WithinDayEvEngine.activate(person);
        var plan = PopulationUtils.createPlan(person);
        person.addPlan(plan);
        var home = PopulationUtils.createActivityFromLinkId("home", Id.createLinkId("home"));
        var work = PopulationUtils.createActivityFromLinkId("work", Id.createLinkId("work"));
        var last = PopulationUtils.createActivityFromLinkId("home", Id.createLinkId("home"));
        plan.addActivity(home);
        plan.addLeg(PopulationUtils.createLeg("car"));
        plan.addActivity(work);
        plan.addLeg(PopulationUtils.createLeg("car"));
        plan.addActivity(last);
        when(vehicle.getId()).thenReturn(Id.createVehicleId("vehicle"));
        when(vehicle.getChargerTypes()).thenReturn(ImmutableList.of("default"));
        when(charger.getId()).thenReturn(Id.create("charger", Charger.class));
        when(charger.getChargerType()).thenReturn("default");
        when(tariff.getId()).thenReturn(Id.create("tariff", ChargingTariff.class));
        when(tariff.checkAvailability(person.getId(), charger.getId())).thenReturn(true);
        when(tariffs.getTariff(tariff.getId())).thenReturn(tariff);
        when(access.hasAccess(person, charger)).thenReturn(true);
        var chargers = ImmutableMap.of(charger.getId(), charger);
        when(infrastructure.getChargers()).thenReturn(chargers);
        when(finder.findActivityBased(person, plan)).thenReturn(List.of(
                new ChargingSlotFinder.ActivityBasedCandidate(home, home),
                new ChargingSlotFinder.ActivityBasedCandidate(work, work),
                new ChargingSlotFinder.ActivityBasedCandidate(last, last)));
        store.replaceSessions(Map.of(vehicle.getId(), new ChargingStateStore.Session(person.getId(), charger.getId(),
                tariff.getId(), home.getLinkId(), null)));
    }

    private List<ChargingSlot> slots() {
        var propagation = new ChargingStatePropagation(store, infrastructure, mock(QSim.class), access, tariffs);
        return new StrategicChargingSlotProvider(infrastructure, finder, new StrategicChargingSlotFactory(),
                Optional.of(propagation)).findSlots(person, person.getSelectedPlan(), vehicle);
    }

    @Test
    void restoresEvenWithoutSelectedChargingPlanAndPreservesTariff() {
        var slots = slots();
        assertEquals(1, slots.size());
        assertSame(person.getSelectedPlan().getPlanElements().getFirst(), slots.getFirst().getStartActivity());
        assertSame(slots.getFirst().getStartActivity(), slots.getFirst().getEndActivity());
        assertSame(charger, slots.getFirst().getCharger());
        assertInstanceOf(ContinuedSlot.class, slots.getFirst());
        assertEquals(tariff.getId(), ((HasChargingTariff) slots.getFirst()).getTariffId());
        assertNull(ChargingPlans.get(person.getSelectedPlan()).getSelectedPlan());
    }

    @Test
    void replacesMorningOpportunityButPreservesLaterSlots() {
        var plan = person.getSelectedPlan();
        var chargingPlan = new ChargingPlan();
        var morning = new ChargingPlanActivity(0, 0, charger.getId(), tariff.getId(), false);
        var later = new ChargingPlanActivity(1, 1, charger.getId(), tariff.getId(), false);
        chargingPlan.addChargingActivity(morning);
        chargingPlan.addChargingActivity(later);
        ChargingPlans.get(plan).addChargingPlan(chargingPlan);
        when(finder.findLegBased(person, plan)).thenReturn(List.of());
        var slots = slots();
        assertEquals(2, slots.size());
        assertSame(later, ((StrategicChargingSlotFactory.HasChargingPlanActivity) slots.getFirst()).getChargingPlanActivity());
        assertInstanceOf(ContinuedSlot.class, slots.getLast());
        assertEquals(List.of(morning, later), chargingPlan.getChargingActivities());
    }

    @Test
    void changedFirstLocationDoesNotTeleportSession() {
        ((Activity) person.getSelectedPlan().getPlanElements().getFirst())
                .setLinkId(Id.createLinkId("elsewhere"));
        assertTrue(slots().isEmpty());
    }

    @Test
    void missingChargerDoesNotRestore() {
        when(infrastructure.getChargers()).thenReturn(ImmutableMap.of());
        assertTrue(slots().isEmpty());
    }

    @Test
    void unavailableTariffDoesNotRestore() {
        when(tariff.checkAvailability(person.getId(), charger.getId())).thenReturn(false);
        assertTrue(slots().isEmpty());
    }

    @Test
    void lostAccessDoesNotRestore() {
        when(access.hasAccess(person, charger)).thenReturn(false);
        assertTrue(slots().isEmpty());
    }

    @Test
    void incompatiblePlugDoesNotRestore() {
        when(vehicle.getChargerTypes()).thenReturn(ImmutableList.of("other"));
        assertTrue(slots().isEmpty());
    }

    @Test
    void replacingSnapshotDropsOldSessionsAndIsImmutable() {
        assertThrows(UnsupportedOperationException.class, () -> store.getSessions().clear());
        store.replaceSessions(Map.of());
        assertTrue(slots().isEmpty());
    }

    @Test
    void configurationRoundTrip() {
        var config = ConfigUtils.createConfig();
        var strategic = StrategicChargingConfigGroup.get(config);
        assertFalse(strategic.getPropagateChargingState());
        for (boolean enabled : new boolean[] { true, false }) {
            strategic.setPropagateChargingState(enabled);
            var file = temp.resolve("config-" + enabled + ".xml");
            new ConfigWriter(config).write(file.toString());
            var raw = ConfigUtils.loadConfig(file.toString()).getModules().get(StrategicChargingConfigGroup.GROUP_NAME);
            assertEquals(Boolean.toString(enabled), raw.getValue("propagateChargingState"));
            assertTrue(raw.getParameterSets("statePersistence").isEmpty());
            var restored = ConfigUtils.loadConfig(file.toString(), new StrategicChargingConfigGroup());
            assertEquals(enabled, StrategicChargingConfigGroup.get(restored).getPropagateChargingState());
        }
    }

    @Test
    void persistenceRequiresBatteryContinuation() {
        var config = persistenceConfig();
        StrategicChargingConfigGroup.get(config).setPropagateChargingState(true);
        var error = assertThrows(IllegalArgumentException.class, config::checkConsistency);
        assertEquals("Session persistence requires ev.initialSocBehavior = UpdateAfterIteration", error.getMessage());
        EvConfigGroup.get(config).setInitialSocBehavior(EvConfigGroup.InitialSocBehavior.UpdateAfterIteration);
        assertDoesNotThrow(config::checkConsistency);
    }

    @Test
    void persistenceRequiresQSim() {
        var config = persistenceConfig();
        StrategicChargingConfigGroup.get(config).setPropagateChargingState(true);
        EvConfigGroup.get(config).setInitialSocBehavior(EvConfigGroup.InitialSocBehavior.UpdateAfterIteration);
        assertDoesNotThrow(config::checkConsistency);
        for (String mobsim : List.of("dsim", "other")) {
            config.controller().setMobsim(mobsim);
            var error = assertThrows(IllegalArgumentException.class, config::checkConsistency);
            assertEquals("Charging state persistence currently supports QSim only", error.getMessage());
        }
    }

    @Test
    void collectorStoresOnlyActuallyPluggedSessionsAndReplacesSnapshot() {
        var qsim = mock(QSim.class);
        var agent = mock(MobsimAgent.class, withSettings().extraInterfaces(PlanAgent.class));
        var agents = Map.of(person.getId(), agent);
        when(qsim.getAgents()).thenReturn(agents);
        when(((PlanAgent) agent).getCurrentPlanElement()).thenReturn(person.getSelectedPlan().getPlanElements().getLast());
        var logic = mock(ChargingLogic.class);
        when(charger.getLogic()).thenReturn(logic);
        var plugged = List.of(new ChargingLogic.ChargingVehicle(vehicle, mock(ChargingStrategy.class)));
        when(logic.getPluggedVehicles()).thenReturn(plugged);
        var propagation = new ChargingStatePropagation(store, infrastructure, qsim, access, tariffs);
        var strategyProvider = new StrategicChargingStrategyProvider(Map.of(), mock(DefaultPowerStrategy.class),
                mock(EventsManager.class), false, Optional.of(propagation));
        var activity = (Activity) person.getSelectedPlan().getPlanElements().getLast();
        var slot = new StrategicChargingSlotFactory.ActivityBasedSlot(activity, activity, charger, null, tariff.getId());
        assertInstanceOf(StrategicChargingListener.class,
                strategyProvider.createChargingListener(100, person, vehicle, slot, null));
        propagation.notifyMobsimBeforeCleanup(null);
        assertEquals(1, store.getSessions().size());
        assertEquals(tariff.getId(), store.getSession(vehicle.getId()).tariffId());
        assertEquals(activity.getLinkId(), store.getSession(vehicle.getId()).activityLinkId());

        // A queued or unplugged attempt must not survive merely because metadata was recorded.
        when(logic.getPluggedVehicles()).thenReturn(List.of());
        propagation.notifyMobsimBeforeCleanup(null);
        assertTrue(store.getSessions().isEmpty());
    }

    @Test
    void differentFacilityOnSameLinkDoesNotRestore() {
        var activity = (Activity) person.getSelectedPlan().getPlanElements().getFirst();
        activity.setFacilityId(Id.create("newFacility", ActivityFacility.class));
        assertTrue(slots().isEmpty());
    }

    @Test
    void sessionCannotBeTransferredToAnotherPerson() {
        store.replaceSessions(Map.of(vehicle.getId(), new ChargingStateStore.Session(Id.createPersonId("other"),
                charger.getId(), tariff.getId(), Id.createLinkId("home"), null)));
        assertTrue(slots().isEmpty());
    }

    @Test
    void disabledPersistenceDoesNotRequireBatteryContinuation() {
        var config = persistenceConfig();
        assertFalse(StrategicChargingConfigGroup.get(config).getPropagateChargingState());
        assertDoesNotThrow(config::checkConsistency);
        StrategicChargingConfigGroup.get(config).setPropagateChargingState(false);
        assertDoesNotThrow(config::checkConsistency);
        config.controller().setMobsim("dsim");
        assertDoesNotThrow(config::checkConsistency);
    }

    private Config persistenceConfig() {
        var config = ConfigUtils.createConfig(new EvConfigGroup());
        StrategicChargingConfigGroup.get(config).addParameterSet(new ChargingPlanScoringParameters());
        return config;
    }
}
