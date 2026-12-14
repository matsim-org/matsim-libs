package org.matsim.contrib.ev.charging;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.fleet.ElectricVehicleSpecification;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureUtils;
import org.matsim.contrib.ev.infrastructure.ImmutableChargerSpecification;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive unit tests for {@link ChargingWithQueueingLogic} that exercise the logic
 * directly (without the ActivityEngine layer). Tests cover normal charging, queue management,
 * vehicle removal, multi-plug scenarios, and bidirectional charging.
 *
 * Note: When addVehicle() is called, the vehicle is placed in arrivingVehicles. On the first
 * chargeVehicles() call it is plugged or queued (but NOT charged). Actual charging happens
 * on the NEXT chargeVehicles() call.
 */
public class ChargingWithQueueingLogicTest {

    private static final Id<Link> CHARGER_LINK = Id.createLinkId("l1");
    private static final Id<Charger> CHARGER_ID = Id.create("charger", Charger.class);
    private static final double BATTERY_CAPACITY_J = 10_000.0;
    private static final double CHARGER_POWER_W = 1_000.0;

    private double simTime = 0.0;
    private List<Event> collectedEvents;
    private EventsManager eventsManager;
    private org.matsim.contrib.ev.infrastructure.Charger charger;
    private ChargingWithQueueingLogic logic;

    @BeforeEach
    void setUp() {
        simTime = 0.0;
        collectedEvents = new ArrayList<>();
        eventsManager = EventsUtils.createEventsManager();
        eventsManager.addHandler((BasicEventHandler) collectedEvents::add);

        var spec = ImmutableChargerSpecification.newBuilder()
                .id(CHARGER_ID)
                .chargerType(ChargerSpecification.DEFAULT_CHARGER_TYPE)
                .linkId(CHARGER_LINK)
                .plugPower(CHARGER_POWER_W)
                .plugCount(1)
                .build();

        var infraSpec = ChargingInfrastructureUtils.createChargingInfrastructureSpecification();
        infraSpec.addChargerSpecification(spec);

        EvConfigGroup config = new EvConfigGroup();
        config.setChargeTimeStep(1);

        var logicFactory = new ChargingWithQueueingLogic.Factory(
                eventsManager,
                _ -> (_, __) -> true,
                new DefaultChargerPower.Factory(config));

        var network = org.matsim.core.network.NetworkUtils.createNetwork();
        var n1 = org.matsim.core.network.NetworkUtils.createNode(Id.createNodeId("n1"));
        var n2 = org.matsim.core.network.NetworkUtils.createNode(Id.createNodeId("n2"));
        network.addNode(n1);
        network.addNode(n2);
        var link = org.matsim.core.network.NetworkUtils.createLink(CHARGER_LINK, n1, n2, network, 100, 10, 1000, 1);
        network.addLink(link);

        var infra = ChargingInfrastructureUtils.createChargingInfrastructure(infraSpec, network.getLinks()::get, logicFactory);
        charger = infra.getChargers().get(CHARGER_ID);
        logic = (ChargingWithQueueingLogic) charger.getLogic();
    }

    // -------------------------------------------------------------------------
    // Basic charging tests
    // -------------------------------------------------------------------------

    @Test
    void singleVehicle_chargesToFull_vehicleUnpluggedAutomatically() {
        ElectricVehicle ev = createEv(Id.create("ev1", Vehicle.class), 0.0);

        ChargingStrategy strategy = new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev, 1.0);
        logic.addVehicle(ev, strategy, simTime);

        // First chargeVehicles: plug the vehicle (no charging yet)
        logic.chargeVehicles(1, simTime);
        assertTrue(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev)));
        assertEquals(0, logic.getQueuedVehicles().size());
        assertEquals(0.0, ev.getBattery().getCharge(), 1e-6);
        assertEventFired(ChargingStartEvent.class, 1);

        // Second chargeVehicles: actual charging
        simTime = 1.0;
        logic.chargeVehicles(1, simTime);
        assertEquals(1_000.0, ev.getBattery().getCharge(), 1e-6);
        assertEventFired(EnergyChargedEvent.class, 1);

        // Continue charging until full
        for (double t = 2.0; t <= 10.0; t++) {
            simTime = t;
            logic.chargeVehicles(1, simTime);
        }

        assertEquals(BATTERY_CAPACITY_J, ev.getBattery().getCharge(), 1e-6);
        assertTrue(logic.getPluggedVehicles().stream().noneMatch(cv -> cv.ev().equals(ev)));
        assertEventFired(ChargingEndEvent.class, 1);
    }

    @Test
    void vehicleRequestsNoEnergy_strategyReturnsZero_energyNotCharged() {
        ElectricVehicle ev = createEv(Id.create("ev2", Vehicle.class), 10_000.0);

        ChargingStrategy strategy = new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev, 1.0);

        logic.addVehicle(ev, strategy, simTime);
        logic.chargeVehicles(1, simTime);

        assertTrue(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev)));
        assertEquals(BATTERY_CAPACITY_J, ev.getBattery().getCharge(), 1e-6);

        // Second chargeVehicles call: checks isChargingCompleted (true for full battery)
        simTime = 1.0;
        logic.chargeVehicles(1, simTime);

        assertEventFired(ChargingEndEvent.class, 1);
    }

    // -------------------------------------------------------------------------
    // Queue management tests
    // -------------------------------------------------------------------------

    @Test
    void multipleVehicles_onePlug_secondVehiclesQueued() {
        ElectricVehicle ev1 = createEv(Id.create("ev1", Vehicle.class), 0.0);
        ElectricVehicle ev2 = createEv(Id.create("ev3", Vehicle.class), 0.0);

        ChargingStrategy strategy1 = new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev1, 1.0);
        ChargingStrategy strategy2 = new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev2, 1.0);

        logic.addVehicle(ev1, strategy1, simTime);
        logic.addVehicle(ev2, strategy2, simTime);
        logic.chargeVehicles(1, simTime);

        assertTrue(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev1)));
        assertTrue(logic.getQueuedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev2)));
        assertEventFired(QueuedAtChargerEvent.class, 1);
        assertEventFired(ChargingStartEvent.class, 1);
    }

    @Test
    void queuedVehicle_promotedWhenPlugFrees() {
        ElectricVehicle holderEv = createEv(Id.create("holder", Vehicle.class), 0.0);
        ChargingStrategy holderStrategy = new ChargeUpToMaxSocStrategy(charger.getSpecification(), holderEv, 1.0);
        logic.addVehicle(holderEv, holderStrategy, simTime);
        logic.chargeVehicles(1, simTime);

        ElectricVehicle newEv = createEv(Id.create("newEv", Vehicle.class), 0.0);
        ChargingStrategy newStrategy = new ChargeUpToMaxSocStrategy(charger.getSpecification(), newEv, 1.0);
        logic.addVehicle(newEv, newStrategy, simTime);
        logic.chargeVehicles(1, simTime);

        assertTrue(logic.getQueuedVehicles().stream().anyMatch(cv -> cv.ev().equals(newEv)));

        // Simulate until holder finishes charging
        for (double t = 2.0; t <= 10.0; t++) {
            simTime = t;
            logic.chargeVehicles(1, simTime);
            if (logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(newEv))) {
                break;
            }
        }

        assertTrue(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(newEv)));
        assertEventFired(ChargingStartEvent.class, 2);
    }

    @Test
    void removeQueuedVehicle_vehicleRemovedFromQueue_cleanly() {
        ElectricVehicle ev1 = createEv(Id.create("ev1", Vehicle.class), 0.0);
        ElectricVehicle ev2 = createEv(Id.create("ev2", Vehicle.class), 0.0);

        logic.addVehicle(ev1, new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev1, 1.0), simTime);
        logic.chargeVehicles(1, simTime);

        logic.addVehicle(ev2, new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev2, 1.0), simTime);
        logic.chargeVehicles(1, simTime);

        assertTrue(logic.getQueuedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev2)));

        logic.removeVehicle(ev2, simTime);

        assertFalse(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev2)));
        assertFalse(logic.getQueuedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev2)));
        assertEventFired(QuitQueueAtChargerEvent.class, 1);
    }

    @Test
    void removePluggedVehicle_plugFrees_nextQueuedPromoted() {
        ElectricVehicle ev1 = createEv(Id.create("ev1", Vehicle.class), 0.0);
        ElectricVehicle ev2 = createEv(Id.create("ev2", Vehicle.class), 0.0);
        ElectricVehicle ev3 = createEv(Id.create("ev3", Vehicle.class), 0.0);

        logic.addVehicle(ev1, new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev1, 1.0), simTime);
        logic.chargeVehicles(1, simTime);

        logic.addVehicle(ev2, new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev2, 1.0), simTime);
        logic.chargeVehicles(1, simTime);

        logic.addVehicle(ev3, new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev3, 1.0), simTime);
        logic.chargeVehicles(1, simTime);

        assertTrue(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev1)));
        assertEquals(2, logic.getQueuedVehicles().size());

        logic.removeVehicle(ev1, simTime);

        assertTrue(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev2)));
        assertTrue(logic.getQueuedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev3)));
        assertFalse(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev1)));
        assertEventFired(ChargingStartEvent.class, 2);
    }

    // -------------------------------------------------------------------------
    // Power limiting tests
    // -------------------------------------------------------------------------

    @Test
    void powerLessThanCharger_plimitedToStrategy() {
        ElectricVehicle ev = createEvWithChargingPower(Id.create("lowPower", Vehicle.class), 0.0, CHARGER_POWER_W / 2.0);

        ChargingStrategy strategy = new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev, 1.0);

        logic.addVehicle(ev, strategy, simTime);
        logic.chargeVehicles(1, simTime);

        // plug only, no charging
        assertEquals(0.0, ev.getBattery().getCharge(), 1e-6);

        simTime = 1.0;
        logic.chargeVehicles(1, simTime);

        // Should receive only half the power (500 J per tick)
        assertEquals(500.0, ev.getBattery().getCharge(), 1e-6);
        assertEventFired(EnergyChargedEvent.class, 1);
        EnergyChargedEvent lastEvent = collectedEvents.stream()
                .filter(EnergyChargedEvent.class::isInstance)
                .map(EnergyChargedEvent.class::cast)
                .reduce((first, last) -> last)
                .orElse(null);
        assertNotNull(lastEvent);
        assertEquals(500.0, lastEvent.getEnergy(), 1e-6);
    }

    @Test
    void batteryNearlyFull_chargingLimitedByCapacity() {
        ElectricVehicle ev = createEv(Id.create("nearFull", Vehicle.class), 9_500.0);

        ChargingStrategy strategy = new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev, 1.0);

        logic.addVehicle(ev, strategy, simTime);
        logic.chargeVehicles(1, simTime);

        simTime = 1.0;
        logic.chargeVehicles(1, simTime);

        // Only 500 J available, but strategy requests 1000 J
        assertEquals(10_000.0, ev.getBattery().getCharge(), 1e-6);
        EnergyChargedEvent lastEvent = collectedEvents.stream()
                .filter(EnergyChargedEvent.class::isInstance)
                .map(EnergyChargedEvent.class::cast)
                .reduce((first, last) -> last)
                .orElse(null);
        assertNotNull(lastEvent);
        assertEquals(500.0, lastEvent.getEnergy(), 1e-6);
        assertEventFired(ChargingEndEvent.class, 1);
    }

    // -------------------------------------------------------------------------
    // Multiple plugs tests
    // -------------------------------------------------------------------------

    @Test
    void multiPlugCharger_multipleVehicles_pluggedConcurrently() throws Exception {
        var multiPlugSpec = ImmutableChargerSpecification.newBuilder()
                .id(Id.create("multi", Charger.class))
                .chargerType(ChargerSpecification.DEFAULT_CHARGER_TYPE)
                .linkId(CHARGER_LINK)
                .plugPower(CHARGER_POWER_W)
                .plugCount(3)
                .build();

        var infraSpec = ChargingInfrastructureUtils.createChargingInfrastructureSpecification();
        infraSpec.addChargerSpecification(multiPlugSpec);

        var network = org.matsim.core.network.NetworkUtils.createNetwork();
        var n1 = org.matsim.core.network.NetworkUtils.createNode(Id.createNodeId("n1"));
        var n2 = org.matsim.core.network.NetworkUtils.createNode(Id.createNodeId("n2"));
        network.addNode(n1);
        network.addNode(n2);
        var link = org.matsim.core.network.NetworkUtils.createLink(CHARGER_LINK, n1, n2, network, 100, 10, 1000, 1);
        network.addLink(link);

        EvConfigGroup config = new EvConfigGroup();
        config.setChargeTimeStep(1);

        var logicFactory = new ChargingWithQueueingLogic.Factory(
                eventsManager,
                _ -> (_, __) -> true,
                new DefaultChargerPower.Factory(config));

        var infra = ChargingInfrastructureUtils.createChargingInfrastructure(infraSpec, network.getLinks()::get, logicFactory);
        org.matsim.contrib.ev.infrastructure.Charger multiPlugCharger = infra.getChargers().get(Id.create("multi", Charger.class));
        ChargingWithQueueingLogic multiPlugLogic = (ChargingWithQueueingLogic) multiPlugCharger.getLogic();

        ElectricVehicle ev1 = createEv(Id.create("ev1a", Vehicle.class), 0.0);
        ElectricVehicle ev2 = createEv(Id.create("ev2a", Vehicle.class), 0.0);
        ElectricVehicle ev3 = createEv(Id.create("ev3a", Vehicle.class), 0.0);

        multiPlugLogic.addVehicle(ev1, new ChargeUpToMaxSocStrategy(multiPlugCharger.getSpecification(), ev1, 1.0), simTime);
        multiPlugLogic.addVehicle(ev2, new ChargeUpToMaxSocStrategy(multiPlugCharger.getSpecification(), ev2, 1.0), simTime);
        multiPlugLogic.addVehicle(ev3, new ChargeUpToMaxSocStrategy(multiPlugCharger.getSpecification(), ev3, 1.0), simTime);
        multiPlugLogic.chargeVehicles(1, simTime);

        assertEquals(3, multiPlugLogic.getPluggedVehicles().size());
        assertEquals(0, multiPlugLogic.getQueuedVehicles().size());
    }

    // -------------------------------------------------------------------------
    // Bidirectional charging tests
    // -------------------------------------------------------------------------

    @Test
    void bidirectional_charging_dischargesVehicle() {
        ElectricVehicle ev = createEv(Id.create("bidirEv", Vehicle.class), 5_000.0);
        ChargingStrategy dischargeStrategy = new DischargeStrategy(ev, CHARGER_POWER_W);

        logic.addVehicle(ev, dischargeStrategy, simTime);
        logic.chargeVehicles(1, simTime);
        simTime = 1.0;
        logic.chargeVehicles(1, simTime);

        assertEquals(4_000.0, ev.getBattery().getCharge(), 1e-6);
        EnergyChargedEvent lastEvent = collectedEvents.stream()
                .filter(EnergyChargedEvent.class::isInstance)
                .map(EnergyChargedEvent.class::cast)
                .reduce((first, last) -> last)
                .orElse(null);
        assertNotNull(lastEvent);
        assertEquals(-1_000.0, lastEvent.getEnergy(), 1e-6);
    }

    @Test
    void bidirectional_dischargeToEmpty_chargingStopsAtZero() {
        ElectricVehicle ev = createEv(Id.create("emptyEv", Vehicle.class), 500.0);
        ChargingStrategy dischargeStrategy = new DischargeStrategy(ev, CHARGER_POWER_W);

        logic.addVehicle(ev, dischargeStrategy, simTime);
        logic.chargeVehicles(1, simTime);
        simTime = 1.0;
        logic.chargeVehicles(1, simTime);

        assertEquals(0.0, ev.getBattery().getCharge(), 1e-6);
        EnergyChargedEvent lastEvent = collectedEvents.stream()
                .filter(EnergyChargedEvent.class::isInstance)
                .map(EnergyChargedEvent.class::cast)
                .reduce((first, last) -> last)
                .orElse(null);
        assertNotNull(lastEvent);
        assertEquals(-500.0, lastEvent.getEnergy(), 1e-6);
    }

    @Test
    void bidirectional_negativeRemainingEnergy_strategyReportsNegative() {
        ElectricVehicle ev = createEv(Id.create("negEnergy", Vehicle.class), 5_000.0);
        ChargingStrategy dischargeStrategy = new DischargeStrategy(ev, CHARGER_POWER_W);

        logic.addVehicle(ev, dischargeStrategy, simTime);
        logic.chargeVehicles(1, simTime);
        simTime = 1.0;
        logic.chargeVehicles(1, simTime);

        double remaining = dischargeStrategy.calcRemainingEnergyToCharge(simTime);
        assertTrue(remaining < 0, "Remaining energy should be negative after discharging: " + remaining);
    }

    @Test
    void bidirectional_mixedChargingAndDischarging() {
        ElectricVehicle ev = createEv(Id.create("mixedEv", Vehicle.class), 5_000.0);
        ChargingStrategy strategy = new MixedStrategy(ev, CHARGER_POWER_W);

        logic.addVehicle(ev, strategy, simTime);
        logic.chargeVehicles(1, simTime);
        simTime = 1.0;
        logic.chargeVehicles(1, simTime);

        assertEquals(4_000.0, ev.getBattery().getCharge(), 1e-6);
        assertEventFired(EnergyChargedEvent.class, 1);

        EnergyChargedEvent firstEvent = collectedEvents.stream()
                .filter(EnergyChargedEvent.class::isInstance)
                .map(EnergyChargedEvent.class::cast)
                .findFirst().orElse(null);
        assertNotNull(firstEvent);
        assertEquals(-1_000.0, firstEvent.getEnergy(), 1e-6);

        collectedEvents.clear();
        simTime = 2.0;
        logic.chargeVehicles(1, simTime);
        assertEquals(5_000.0, ev.getBattery().getCharge(), 1e-6);

        EnergyChargedEvent secondEvent = collectedEvents.stream()
                .filter(EnergyChargedEvent.class::isInstance)
                .map(EnergyChargedEvent.class::cast)
                .findFirst().orElse(null);
        assertNotNull(secondEvent);
        assertEquals(1_000.0, secondEvent.getEnergy(), 1e-6);
    }

    // -------------------------------------------------------------------------
    // Vehicle removal edge cases
    // -------------------------------------------------------------------------

    @Test
    void removeUnknownVehicle_throwsIllegalStateException() {
        ElectricVehicle ev = createEv(Id.create("unknown", Vehicle.class), 0.0);
        assertThrows(IllegalStateException.class, () -> logic.removeVehicle(ev, simTime));
    }

    @Test
    void multipleTicks_noVehicleAdded_nothingHappens() {
        logic.chargeVehicles(1, simTime);
        assertEquals(0, logic.getPluggedVehicles().size());
        assertEquals(0, logic.getQueuedVehicles().size());
    }

    // -------------------------------------------------------------------------
    // Listener notification tests
    // -------------------------------------------------------------------------

    @Test
    void addVehicleWithListener_listenersNotifiedOnQueueAndPlug() {
        ElectricVehicle ev = createEv(Id.create("listenerEv", Vehicle.class), 0.0);

        ElectricVehicle holderEv = createEv(Id.create("holder", Vehicle.class), 0.0);
        logic.addVehicle(holderEv, new ChargeUpToMaxSocStrategy(charger.getSpecification(), holderEv, 1.0), simTime);
        logic.chargeVehicles(1, simTime);

        List<String> notifications = new ArrayList<>();
        ChargingListener listener = new ChargingListener() {
            @Override
            public void notifyVehicleQueued(ElectricVehicle ev, double now) {
                notifications.add("queued:" + now);
            }
            @Override
            public void notifyChargingStarted(ElectricVehicle ev, double now) {
                notifications.add("started:" + now);
            }
            @Override
            public void notifyChargingEnded(ElectricVehicle ev, double now) {
                notifications.add("ended:" + now);
            }
            @Override
            public void notifyVehicleQuitChargerQueue(ElectricVehicle ev, double now) {
                notifications.add("quit:" + now);
            }
        };

        ChargingStrategy strategy = new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev, 1.0);
        logic.addVehicle(ev, strategy, listener, simTime);
        logic.chargeVehicles(1, simTime);

        assertTrue(notifications.contains("queued:" + simTime));
        assertEquals(1, notifications.size());

        logic.removeVehicle(holderEv, simTime);

        simTime = 2.0;
        logic.chargeVehicles(1, simTime);

        assertTrue(notifications.stream().anyMatch(n -> n.startsWith("started:")));
    }

    @Test
    void removePluggedVehicle_listenerNotified() {
        ElectricVehicle ev = createEv(Id.create("removeListenerEv", Vehicle.class), 0.0);
        List<String> notifications = new ArrayList<>();

        ChargingListener listener = new ChargingListener() {
            @Override
            public void notifyChargingEnded(ElectricVehicle ev, double now) {
                notifications.add("ended:" + now);
            }
        };

        logic.addVehicle(ev, new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev, 1.0), listener, simTime);
        logic.chargeVehicles(1, simTime);

        assertTrue(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev)));

        logic.removeVehicle(ev, simTime);

        assertTrue(notifications.stream().anyMatch(n -> n.startsWith("ended:")));
        assertFalse(logic.getPluggedVehicles().stream().anyMatch(cv -> cv.ev().equals(ev)));
    }

    // -------------------------------------------------------------------------
    // Events verification
    // -------------------------------------------------------------------------

    @Test
    void fullChargingCycle_eventsInCorrectOrder() {
        ElectricVehicle ev = createEv(Id.create("eventOrder", Vehicle.class), 8_000.0);

        ChargingStrategy strategy = new ChargeUpToMaxSocStrategy(charger.getSpecification(), ev, 1.0);
        logic.addVehicle(ev, strategy, simTime);

        List<String> eventTypes = new ArrayList<>();
        eventsManager.addHandler(new BasicEventHandler() {
            @Override
            public void handleEvent(Event event) {
                eventTypes.add(event.getClass().getSimpleName());
            }
        });

        for (double t = 0.0; t <= 3.0; t++) {
            simTime = t;
            logic.chargeVehicles(1, simTime);
        }

        assertEquals("ChargingStartEvent", eventTypes.get(0));
        for (int i = 1; i < eventTypes.size(); i++) {
            if (!"ChargingEndEvent".equals(eventTypes.get(i))) {
                assertEquals("EnergyChargedEvent", eventTypes.get(i));
            }
        }
        assertEquals("ChargingEndEvent", eventTypes.get(eventTypes.size() - 1));
    }

    // -------------------------------------------------------------------------
    // Helper methods
    // -------------------------------------------------------------------------

    private void assertEventFired(Class<? extends Event> type, int expectedCount) {
        long actual = collectedEvents.stream().filter(type::isInstance).count();
        assertEquals(expectedCount, actual,
                "Expected " + expectedCount + " event(s) of type " + type.getSimpleName() +
                        " but found " + actual + ". Events: " + collectedEvents.stream()
                        .map(e -> e.getClass().getSimpleName()).toList());
    }

    private ElectricVehicle createEv(Id<Vehicle> vehicleId, double initialCharge) {
        return createEvWithChargingPower(vehicleId, initialCharge, CHARGER_POWER_W);
    }

    private ElectricVehicle createEvWithChargingPower(Id<Vehicle> vehicleId, double initialCharge, double chargingPower) {
        record TestEvSpec(Id<Vehicle> getId, Vehicle getMatsimVehicle, String getVehicleType,
                          ImmutableList<String> getChargerTypes, double getBatteryCapacity,
                          double getInitialSoc) implements ElectricVehicleSpecification {
        }

        var matsimVehicle = VehicleUtils.createVehicle(vehicleId,
                VehicleUtils.createVehicleType(Id.createVehicleTypeId("electric")));
        var evSpec = new TestEvSpec(vehicleId, matsimVehicle, "electric",
                ImmutableList.of(ChargerSpecification.DEFAULT_CHARGER_TYPE),
                BATTERY_CAPACITY_J, initialCharge / BATTERY_CAPACITY_J);

        return ElectricFleetUtils.create(evSpec,
                v -> (link, travelTime, linkEnterTime) -> { throw new UnsupportedOperationException(); },
                v -> (beginTime, duration, linkId) -> { throw new UnsupportedOperationException(); },
                v -> charger -> Math.min(chargingPower, charger.getPlugPower()));
    }

    // -------------------------------------------------------------------------
    // Test strategies for bidirectional charging
    // -------------------------------------------------------------------------

    /**
     * A strategy that always discharges at a constant power (negative = energy flows from vehicle to charger).
     */
    static class DischargeStrategy implements ChargingStrategy {
        private final ElectricVehicle ev;
        private final double dischargePower;

        DischargeStrategy(ElectricVehicle ev, double dischargePower) {
            this.ev = ev;
            this.dischargePower = dischargePower;
        }

        @Override
        public boolean isChargingCompleted(double now) {
            return false;
        }

        @Override
        public double calcRemainingEnergyToCharge(double now) {
            double currentCharge = ev.getBattery().getCharge();
            return -(ev.getBattery().getCapacity() - currentCharge);
        }

        @Override
        public double calcRemainingTimeToCharge(double now) {
            return Double.POSITIVE_INFINITY;
        }

        @Override
        public double getPower(double now, double chargeTimeStep) {
            return -dischargePower;
        }
    }

    /**
     * Alternates between discharging and charging based on time.
     * Charges during [0,1), [2,3), ...; discharges during [1,2), [3,4), ...
     */
    static class MixedStrategy implements ChargingStrategy {
        private final ElectricVehicle ev;
        private final double power;

        MixedStrategy(ElectricVehicle ev, double power) {
            this.ev = ev;
            this.power = power;
        }

        @Override
        public boolean isChargingCompleted(double now) {
            return now > 3.0;
        }

        @Override
        public double calcRemainingEnergyToCharge(double now) {
            if ((int) now % 2 == 0) {
                return ev.getBattery().getCapacity() - ev.getBattery().getCharge();
            } else {
                return -(ev.getBattery().getCapacity() - ev.getBattery().getCharge());
            }
        }

        @Override
        public double calcRemainingTimeToCharge(double now) {
            return Double.POSITIVE_INFINITY;
        }

        @Override
        public double getPower(double now, double chargeTimeStep) {
            if ((int) now % 2 == 0) {
                return power;
            }
            return -power;
        }
    }

    @Test
    void bidirectional_explicitFeedingCanExceedChargingPower() {
        charger.getSpecification().getAttributes().putAttribute(
                ChargingInfrastructureUtils.FEEDING_PLUG_POWER_ATTRIBUTE, 3000.0);
        // Recreate the power model because DefaultChargerPower caches plug limits.
        logic = new ChargingWithQueueingLogic(charger.getSpecification(), eventsManager, (_, __) -> true,
                new DefaultChargerPower(charger.getSpecification(), 1));
        ElectricVehicle ev = createEv(Id.createVehicleId("asymmetric"), 5000);
        ElectricFleetUtils.setMaximumFeedingPower(ev.getVehicleSpecification().getMatsimVehicle(), 2000);
        logic.addVehicle(ev, new DischargeStrategy(ev, 10000), 0);
        logic.chargeVehicles(1, 0);
        logic.chargeVehicles(1, 1);
        assertEquals(3000, ev.getBattery().getCharge(), 1e-6);
    }

    @Test
    void bidirectional_customStrategyCannotExceedVehicleFeedingLimit() {
        for (double limit : new double[] { 0, 250, 2000 }) {
            ElectricVehicle ev = createEv(Id.create("limited" + limit, Vehicle.class), 5000);
            ElectricFleetUtils.setMaximumFeedingPower(ev.getVehicleSpecification().getMatsimVehicle(), limit);
            logic.addVehicle(ev, new DischargeStrategy(ev, 10000), 0);
            logic.chargeVehicles(1, 0);
            logic.chargeVehicles(1, 1);
            assertEquals(5000 - Math.min(limit, CHARGER_POWER_W), ev.getBattery().getCharge(), 1e-6);
            logic.removeVehicle(ev, 1);
        }
    }

    @Test
    void bidirectional_zeroVehicleFeedingLimitDoesNotPreventCharging() {
        ElectricVehicle ev = createEv(Id.create("noExport", Vehicle.class), 5000);
        ElectricFleetUtils.setMaximumFeedingPower(ev.getVehicleSpecification().getMatsimVehicle(), 0);
        logic.addVehicle(ev, new MixedStrategy(ev, CHARGER_POWER_W), 0);
        logic.chargeVehicles(1, 0);
        logic.chargeVehicles(1, 1);
        assertEquals(5000, ev.getBattery().getCharge(), 1e-6);
        logic.chargeVehicles(1, 2);
        assertEquals(6000, ev.getBattery().getCharge(), 1e-6);
    }
}
