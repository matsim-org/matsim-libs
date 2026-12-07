/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2023 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

package ch.sbb.matsim.contrib.railsim.qsimengine;

import ch.sbb.matsim.contrib.railsim.events.RailsimTrainLeavesLinkEvent;
import ch.sbb.matsim.contrib.railsim.events.RailsimTrainStateEvent;
import ch.sbb.matsim.contrib.railsim.RailsimUtils;
import ch.sbb.matsim.contrib.railsim.config.RailsimConfigGroup;
import ch.sbb.matsim.contrib.railsim.qsimengine.deadlocks.NoDeadlockAvoidance;
import ch.sbb.matsim.contrib.railsim.qsimengine.disposition.DispositionResponse;
import ch.sbb.matsim.contrib.railsim.qsimengine.disposition.MaxSpeedProfile;
import ch.sbb.matsim.contrib.railsim.qsimengine.disposition.SimpleDisposition;
import ch.sbb.matsim.contrib.railsim.qsimengine.disposition.TrainDisposition;
import ch.sbb.matsim.contrib.railsim.qsimengine.resources.RailLink;
import ch.sbb.matsim.contrib.railsim.qsimengine.resources.RailResourceManager;
import ch.sbb.matsim.contrib.railsim.qsimengine.resources.RailResourceManagerImpl;
import ch.sbb.matsim.contrib.railsim.qsimengine.router.TrainRouter;
import jakarta.annotation.Nullable;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.mobsim.framework.MobsimDriverAgent;
import org.matsim.core.mobsim.qsim.interfaces.MobsimVehicle;
import org.matsim.core.network.NetworkUtils;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;
import org.mockito.Answers;
import org.mockito.Mockito;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.io.File;
import java.util.List;
import java.util.function.Consumer;

import static ch.sbb.matsim.contrib.railsim.qsimengine.RailsimTestUtils.createTrainTimeDistanceHandler;
import static org.assertj.core.api.Assertions.assertThat;

public class RailsimEngineTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	private EventsManager eventsManager;
	private RailsimTestUtils.EventCollector collector;

	@BeforeEach
	public void setUp() {
		eventsManager = EventsUtils.createEventsManager();
		collector = new RailsimTestUtils.EventCollector();

		eventsManager.addHandler(collector);
		eventsManager.initProcessing();
	}

	private RailsimTestUtils.Holder getTestEngine(String network, @Nullable Consumer<Link> f) {
		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), network).toString());
		RailsimConfigGroup config = new RailsimConfigGroup();

		collector.clear();

		if (f != null) {
			for (Link link : net.getLinks().values()) {
				f.accept(link);
			}
		}
		TrainManager trains = new TrainManager();
		RailResourceManager res = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, res);
		TrainTimeDistanceHandler ttd = createTrainTimeDistanceHandler();

		return new RailsimTestUtils.Holder(new RailsimEngine(eventsManager, config, res, trains, new SimpleDisposition(res, speed, router), ttd), net);
	}

	private RailsimTestUtils.Holder getTestEngine(String network) {
		return getTestEngine(network, null);
	}

	private void invokeReverseTrain(RailsimEngine engine, double time, UpdateEvent event, RailLink nextLink,
									Id<Link> previousHeadLink, double previousHeadPosition,
									Id<Link> previousTailLink, double previousTailPosition,
									int nextRouteIdx) throws ReflectiveOperationException {
		Method reverseTrain = RailsimEngine.class.getDeclaredMethod("reverseTrain", double.class, TrainState.class, RailLink.class, Id.class, double.class, Id.class, double.class, int.class);
		reverseTrain.setAccessible(true);
		reverseTrain.invoke(engine, time, event.state, nextLink, previousHeadLink, previousHeadPosition, previousTailLink, previousTailPosition, nextRouteIdx);
	}

	private void invokeUpdateDeparture(RailsimEngine engine, double time, UpdateEvent event) throws ReflectiveOperationException {
		Method updateDeparture = RailsimEngine.class.getDeclaredMethod("updateDeparture", double.class, UpdateEvent.class);
		updateDeparture.setAccessible(true);
		updateDeparture.invoke(engine, time, event);
	}

	private void invokeEnterLink(RailsimEngine engine, double time, UpdateEvent event) throws ReflectiveOperationException {
		Method enterLink = RailsimEngine.class.getDeclaredMethod("enterLink", double.class, UpdateEvent.class);
		enterLink.setAccessible(true);
		enterLink.invoke(engine, time, event);
	}

	private void invokeLeaveLink(RailsimEngine engine, double time, UpdateEvent event) throws ReflectiveOperationException {
		Method leaveLink = RailsimEngine.class.getDeclaredMethod("leaveLink", double.class, UpdateEvent.class);
		leaveLink.setAccessible(true);
		leaveLink.invoke(engine, time, event);
	}

	private void invokeDecideNextUpdate(RailsimEngine engine, UpdateEvent event) throws ReflectiveOperationException {
		Method decideNextUpdate = RailsimEngine.class.getDeclaredMethod("decideNextUpdate", UpdateEvent.class);
		decideNextUpdate.setAccessible(true);
		decideNextUpdate.invoke(engine, event);
	}

	/**
	 * Create a train that is 357.12 m before the end of its head link and decelerating to a positive
	 * target speed. Reaching the end of the link needs the deceleration phase (203.35 m) plus another
	 * 153.77 m at target speed.
	 */
	private TrainState createStateShortOfLinkEnd(RailResourceManager resources) {

		RailLink previous = resources.getLink(Id.createLinkId("l1-2"));
		RailLink head = resources.getLink(Id.createLinkId("l2-3"));
		RailLink next = resources.getLink(Id.createLinkId("l3-4"));

		MobsimVehicle vehicle = Mockito.mock(MobsimVehicle.class, Answers.RETURNS_MOCKS);
		MobsimDriverAgent driver = Mockito.mock(MobsimDriverAgent.class, Answers.RETURNS_MOCKS);

		Mockito.when(vehicle.getId()).thenReturn(Id.createVehicleId("train"));
		Mockito.when(driver.getId()).thenReturn(Id.createPersonId("driver_train"));
		Mockito.when(driver.getVehicle()).thenReturn(vehicle);
		Mockito.when(driver.getMode()).thenReturn("rail");

		TrainState state = new TrainState(driver, new TrainInfo(Id.create("train_type", VehicleType.class), 500, 44, 0.5, 0.5, 0.5, 240),
			100, head.getLinkId(), new ArrayList<>(List.of(previous, head, next)));

		state.headLink = head.getLinkId();
		state.headPosition = head.length - 357.12;
		state.tailLink = head.getLinkId();
		state.tailPosition = state.headPosition - state.train.length();
		state.routeIdx = 2;
		state.speed = 31.01;
		state.targetSpeed = 26.79;
		state.acceleration = -0.6;
		state.targetDecelDist = Double.POSITIVE_INFINITY;
		state.approvedDist = 1e6;
		state.approvedSpeed = 0;
		state.allowedMaxSpeed = 44;

		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();

		return state;
	}

	private RailsimEngine createEngine(RailResourceManager resources, Network net) {
		TrainManager trains = new TrainManager();
		return new RailsimEngine(eventsManager, new RailsimConfigGroup(), resources, trains,
			new SimpleDisposition(resources, new MaxSpeedProfile(), new TrainRouter(net, resources)),
			createTrainTimeDistanceHandler());
	}

	@Test
	void testNextLinkChangeIsScheduledByKinematics() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroBi.xml").toString());
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, new RailsimConfigGroup(), net,
			new NoDeadlockAvoidance(net), new TrainManager());
		RailsimEngine engine = createEngine(resources, net);

		TrainState state = createStateShortOfLinkEnd(resources);
		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.ENTER_LINK);

		invokeDecideNextUpdate(engine, event);

		double decelTime = (31.01 - 26.79) / 0.6;
		double decelDist = RailsimCalc.calcTraveledDist(31.01, decelTime, -0.6);
		double expected = 100 + decelTime + (357.12 - decelDist) / 26.79;

		assertThat(event.type).isEqualTo(UpdateEvent.Type.ENTER_LINK);
		assertThat(event.plannedTime)
			.describedAs("link change must be scheduled when the head reaches the end of the link")
			.isCloseTo(expected, Offset.offset(0.0001));
	}

	@Test
	void testEnterLinkDoesNotMoveHeadBeforeLinkEnd() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroBi.xml").toString());
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, new RailsimConfigGroup(), net,
			new NoDeadlockAvoidance(net), new TrainManager());
		RailsimEngine engine = createEngine(resources, net);

		TrainState state = createStateShortOfLinkEnd(resources);
		// The next link is already reserved, only the position of the head is wrong for a link change
		resources.tryBlockLink(100, resources.getLink(Id.createLinkId("l3-4")), RailResourceManager.ANY_TRACK, state);

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.ENTER_LINK);
		invokeEnterLink(engine, 100, event);

		assertThat(state.headLink)
			.describedAs("head must not enter the next link while it is 357.12 m before the end")
			.isEqualTo(Id.createLinkId("l2-3"));
		assertThat(state.headPosition).isEqualTo(2500 - 357.12);
	}

	@Test
	void testEnterLinkWaitsBeforeLinkEndWhenStanding() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroBi.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net,
			new NoDeadlockAvoidance(net), new TrainManager());
		RailsimEngine engine = createEngine(resources, net);

		TrainState state = createStateShortOfLinkEnd(resources);
		state.speed = 0;
		state.targetSpeed = 0;
		state.acceleration = 0;

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.ENTER_LINK);
		invokeEnterLink(engine, 100, event);

		assertThat(state.headLink)
			.describedAs("head must not enter the next link while it is standing 357.12 m before the end")
			.isEqualTo(Id.createLinkId("l2-3"));
		assertThat(event.type).isEqualTo(UpdateEvent.Type.WAIT_FOR_RESERVATION);
		assertThat(event.plannedTime).isEqualTo(100 + config.getPollInterval());
	}

	private void invokeUpdatePosition(RailsimEngine engine, double time, UpdateEvent event) throws ReflectiveOperationException {
		Method updatePosition = RailsimEngine.class.getDeclaredMethod("updatePosition", double.class, UpdateEvent.class);
		updatePosition.setAccessible(true);
		updatePosition.invoke(engine, time, event);
	}

	private boolean invokeBlockLinkTracks(RailsimEngine engine, double time, TrainState state) throws ReflectiveOperationException {
		Method blockLinkTracks = RailsimEngine.class.getDeclaredMethod("blockLinkTracks", double.class, TrainState.class);
		blockLinkTracks.setAccessible(true);
		return (boolean) blockLinkTracks.invoke(engine, time, state);
	}

	/**
	 * Create a moving train whose approved distance is shorter than the distance it still drives until the
	 * end of its head link.
	 */
	private TrainState createStateWithShortApprovedDistance(RailResourceManager resources) {

		RailLink previous = resources.getLink(Id.createLinkId("l1-2"));
		RailLink head = resources.getLink(Id.createLinkId("l2-3"));
		RailLink next = resources.getLink(Id.createLinkId("l3-4"));

		MobsimVehicle vehicle = Mockito.mock(MobsimVehicle.class, Answers.RETURNS_MOCKS);
		MobsimDriverAgent driver = Mockito.mock(MobsimDriverAgent.class, Answers.RETURNS_MOCKS);

		Mockito.when(vehicle.getId()).thenReturn(Id.createVehicleId("train"));
		Mockito.when(driver.getId()).thenReturn(Id.createPersonId("driver_train"));
		Mockito.when(driver.getVehicle()).thenReturn(vehicle);
		Mockito.when(driver.getMode()).thenReturn("rail");

		TrainState state = new TrainState(driver, new TrainInfo(Id.create("train_type", VehicleType.class), 100, 44, 0.5, 0.5, 0.5, 240),
			100, head.getLinkId(), new ArrayList<>(List.of(previous, head, next)));

		state.headLink = head.getLinkId();
		state.headPosition = 100;
		state.tailLink = head.getLinkId();
		state.tailPosition = state.headPosition - state.train.length();
		state.routeIdx = 2;
		state.speed = 10;
		state.targetSpeed = 10;
		state.acceleration = 0;
		state.allowedMaxSpeed = 44;
		state.approvedDist = 5;
		state.approvedSpeed = 0;

		return state;
	}

	@Test
	void testApprovedDistanceDoesNotBecomeNegative() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroBi.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains,
			new SimpleDisposition(resources, new MaxSpeedProfile(), new TrainRouter(net, resources)),
			createTrainTimeDistanceHandler());

		TrainState state = createStateWithShortApprovedDistance(resources);

		// One second later the train has driven 10 m, but only 5 m are approved
		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.POSITION);
		invokeUpdatePosition(engine, 101, event);

		assertThat(state.approvedDist)
			.describedAs("approved distance must not become negative, it is used as a distance")
			.isZero();
	}

	@Test
	void testBlockLinkTracksClampsNegativeApprovedDistance() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroBi.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net,
			new NoDeadlockAvoidance(net), new TrainManager());

		// A disposition response can be negative, e.g. when the head has already passed the end of the
		// approved track
		TrainDisposition disposition = Mockito.mock(TrainDisposition.class);
		Mockito.when(disposition.requestNextSegment(Mockito.anyDouble(), Mockito.any(TrainPosition.class), Mockito.anyDouble()))
			.thenReturn(new DispositionResponse(-42, 0, null));

		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, new TrainManager(), disposition,
			createTrainTimeDistanceHandler());

		TrainState state = createStateWithShortApprovedDistance(resources);

		boolean blocked = invokeBlockLinkTracks(engine, 100, state);

		assertThat(state.approvedDist)
			.describedAs("approved distance from the disposition must not become negative")
			.isZero();
		assertThat(blocked)
			.describedAs("an approved distance of zero means that the train has to stop")
			.isFalse();
	}

	private double invokeRetrieveAllowedMaxSpeed(RailsimEngine engine, TrainState state) throws ReflectiveOperationException {
		Method retrieve = RailsimEngine.class.getDeclaredMethod("retrieveAllowedMaxSpeed", TrainState.class);
		retrieve.setAccessible(true);
		return (double) retrieve.invoke(engine, state);
	}

	@Test
	void testSimple() {

		RailsimTestUtils.Holder test = getTestEngine("networkMicroBi.xml");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "train", 0, "l1-2", "l5-6");

		test.doSimStepUntil(400);
		test.debugFiles(collector, utils.getOutputDirectory() + "/simple");

		RailsimTestUtils.assertThat(collector)
			.hasSizeGreaterThan(5)
			.hasTrainState("train", 144, 0, 44)
			.hasTrainState("train", 234, 2000, 0);

		test = getTestEngine("networkMicroBi.xml");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "train", 0, "l1-2", "l5-6");

		test.doStateUpdatesUntil(400, 1);
		test.debugFiles(collector, utils.getOutputDirectory() + "/simple_detailed");

		RailsimTestUtils.assertThat(collector)
			.hasSizeGreaterThan(5)
			.hasTrainState("train", 144, 0, 44)
			.hasTrainState("train", 234, 2000, 0);

	}

	@Test
	void testReverseTrainSingleLinkKeepsExactState() throws ReflectiveOperationException {
		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroBi.xml").toString());
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, new RailsimConfigGroup(), net, new NoDeadlockAvoidance(net), new TrainManager());
		RailLink forward = resources.getLink(Id.createLinkId("l1-2"));
		RailLink reverse = resources.getLink(Id.createLinkId("l2-1"));

		MobsimDriverAgent driver = Mockito.mock(MobsimDriverAgent.class, Answers.RETURNS_MOCKS);
		TrainState state = new TrainState(driver, new TrainInfo(Id.create("reversible", VehicleType.class), 200, 10, 1, 1, 1, 60),
			0, forward.getLinkId(), new ArrayList<>(List.of(forward, reverse)));
		state.headLink = forward.getLinkId();
		state.headPosition = 1000;
		state.tailLink = forward.getLinkId();
		state.tailPosition = 800;
		state.cumulativeDistance = 1234;
		state.routeIdx = 1;

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.REVERSE_TRAIN);
		RailsimEngine engine = new RailsimEngine(null, new RailsimConfigGroup(), resources, null,
			new SimpleDisposition(resources, new MaxSpeedProfile(), new TrainRouter(net, resources)), null);
		invokeReverseTrain(engine, 0, event, reverse, forward.getLinkId(), 1000, forward.getLinkId(), 800, 2);

		assertThat(state.headLink).isEqualTo(reverse.getLinkId());
		assertThat(state.headPosition).isEqualTo(200);
		assertThat(state.tailLink).isEqualTo(forward.getLinkId());
		assertThat(state.tailPosition).isEqualTo(1000);
		assertThat(state.cumulativeDistance).isEqualTo(1434);
		assertThat(state.routeIdx).isEqualTo(2);
		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();
	}

	@Test
	void testUpdateDepartureKeepsExistingGeometryAcrossCirculationBoundary() throws ReflectiveOperationException {
		File integrationDir = new File(new File(utils.getPackageInputDirectory()).getParentFile(), "integration/shuttleMicro");
		Network net = NetworkUtils.readNetwork(new File(integrationDir, "trainNetwork.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains, new SimpleDisposition(resources, speed, router),
			createTrainTimeDistanceHandler());

		RailLink aToStop1 = resources.getLink(Id.createLinkId("link_A_to_stop_1"));
		RailLink aToStop2 = resources.getLink(Id.createLinkId("link_A_to_stop_2"));
		RailLink aToStop3 = resources.getLink(Id.createLinkId("link_A_to_stop_3"));
		RailLink am1 = resources.getLink(Id.createLinkId("link_AM_1"));
		RailLink am2 = resources.getLink(Id.createLinkId("link_AM_2"));

		VehicleType vehicleType = VehicleUtils.createVehicleType(Id.create("train_type", VehicleType.class));
		Vehicle vehicle = VehicleUtils.createVehicle(Id.createVehicleId("train_1"), vehicleType);
		MobsimVehicle mobsimVehicle = Mockito.mock(MobsimVehicle.class, Answers.RETURNS_MOCKS);
		RailsimTransitDriverAgent driver = Mockito.mock(RailsimTransitDriverAgent.class, Answers.RETURNS_MOCKS);
		TransitStopFacility stop = Mockito.mock(TransitStopFacility.class);
		TransitStopFacility nextStop = Mockito.mock(TransitStopFacility.class);

		Mockito.when(mobsimVehicle.getVehicle()).thenReturn(vehicle);
		Mockito.when(mobsimVehicle.getId()).thenReturn(vehicle.getId());
		Mockito.when(driver.getVehicle()).thenReturn(mobsimVehicle);
		Mockito.when(driver.getId()).thenReturn(Id.createPersonId("driver_train_1"));
		Mockito.when(driver.getMode()).thenReturn("rail");
		Mockito.when(driver.getNextTransitStop()).thenReturn(stop);
		Mockito.when(stop.getLinkId()).thenReturn(aToStop3.getLinkId());
		Mockito.when(driver.handleTransitStop(stop, 1335.0)).thenReturn(60.0);

		TrainState state = new TrainState(driver, new TrainInfo(Id.create("train_type", VehicleType.class), 150, 20, 1, 1, 1, 60),
			1335, aToStop3.getLinkId(), new ArrayList<>(List.of(aToStop3, am1, am2)));
		state.headLink = aToStop3.getLinkId();
		state.headPosition = aToStop3.length;
		state.tailLink = aToStop1.getLinkId();
		state.tailPosition = 0;
		state.previousRoute.addAll(List.of(aToStop1, aToStop2, aToStop3));

		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.DEPARTURE);
		invokeUpdateDeparture(engine, 1335, event);

		assertThat(state.headLink).isEqualTo(aToStop3.getLinkId());
		assertThat(state.headPosition).isEqualTo(aToStop3.length);
		assertThat(state.tailLink).isEqualTo(aToStop1.getLinkId());
		assertThat(state.tailPosition).isZero();
		assertThat(state.routeIdx).isEqualTo(1);
		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();
		assertThat(event.type).isEqualTo(UpdateEvent.Type.ENTER_LINK);
		assertThat(event.plannedTime).isEqualTo(1395);
	}

	@Test
	void testReverseStopUsesScheduledDwellOnlyOnce() throws ReflectiveOperationException {
		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroBi.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains, new SimpleDisposition(resources, speed, router),
			createTrainTimeDistanceHandler());

		RailLink forward = resources.getLink(Id.createLinkId("l1-2"));
		RailLink reverse = resources.getLink(Id.createLinkId("l2-1"));

		VehicleType vehicleType = VehicleUtils.createVehicleType(Id.create("reversible", VehicleType.class));
		Vehicle vehicle = VehicleUtils.createVehicle(Id.createVehicleId("train_reverse_stop"), vehicleType);
		MobsimVehicle mobsimVehicle = Mockito.mock(MobsimVehicle.class, Answers.RETURNS_MOCKS);
		RailsimTransitDriverAgent driver = Mockito.mock(RailsimTransitDriverAgent.class, Answers.RETURNS_MOCKS);
		TransitStopFacility stop = Mockito.mock(TransitStopFacility.class);
		TransitStopFacility nextStop = Mockito.mock(TransitStopFacility.class);

		Mockito.when(mobsimVehicle.getVehicle()).thenReturn(vehicle);
		Mockito.when(mobsimVehicle.getId()).thenReturn(vehicle.getId());
		Mockito.when(driver.getVehicle()).thenReturn(mobsimVehicle);
		Mockito.when(driver.getId()).thenReturn(Id.createPersonId("driver_train_reverse_stop"));
		Mockito.when(driver.getMode()).thenReturn("rail");
		Mockito.when(driver.getNextTransitStop()).thenReturn(stop, nextStop);
		Mockito.when(stop.getLinkId()).thenReturn(forward.getLinkId());
		Mockito.when(nextStop.getLinkId()).thenReturn(reverse.getLinkId());
		Mockito.when(driver.handleTransitStop(stop, 300.0)).thenReturn(60.0);
		Mockito.when(driver.handleTransitStop(stop, 360.0)).thenReturn(10.0);
		Mockito.when(driver.handleTransitStop(stop, 370.0)).thenReturn(0.0);

		TrainState state = new TrainState(driver, new TrainInfo(vehicleType.getId(), 200, 20, 1, 1, 1, 60),
			300, forward.getLinkId(), new ArrayList<>(List.of(forward, reverse)));
		state.headLink = forward.getLinkId();
		state.headPosition = forward.length;
		state.tailLink = forward.getLinkId();
		state.tailPosition = forward.length - state.train.length();
		state.routeIdx = 1;
		state.speed = 0;
		state.acceleration = 0;

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.ENTER_LINK);

		invokeEnterLink(engine, 300, event);

		assertThat(event.plannedTime).isEqualTo(360);
		assertThat(event.lastArrivalTime).isEqualTo(300);
		assertThat(event.type).isEqualTo(UpdateEvent.Type.ENTER_LINK);

		invokeEnterLink(engine, 360, event);

		assertThat(event.plannedTime).isEqualTo(370);
		assertThat(event.lastArrivalTime).isEqualTo(300);
		assertThat(event.type).isEqualTo(UpdateEvent.Type.ENTER_LINK);

		invokeEnterLink(engine, 370, event);

		assertThat(event.plannedTime).isEqualTo(370);
		assertThat(event.lastArrivalTime).isEqualTo(300);
		assertThat(event.type).isEqualTo(UpdateEvent.Type.ENTER_LINK);

		invokeEnterLink(engine, 370, event);

		assertThat(event.type).isEqualTo(UpdateEvent.Type.REVERSE_TRAIN);
		assertThat(event.plannedTime).isEqualTo(370);
		assertThat(event.lastArrivalTime).isEqualTo(300);
	}

	/**
	 * Create a reversible vehicle type for tests that need real reversing.
	 */
	private static VehicleType createReversibleType(String id, double length) {
		VehicleType type = VehicleUtils.createVehicleType(Id.create(id, VehicleType.class));
		type.setLength(length);
		type.setMaximumVelocity(44.444);
		type.setNetworkMode("rail");
		RailsimUtils.setTrainAcceleration(type, 0.5);
		RailsimUtils.setTrainDeceleration(type, 0.5);
		RailsimUtils.setTrainReversible(type, 0.0);
		return type;
	}

	/**
	 * Time of the first train state event of a vehicle on a link.
	 */
	private static double firstTimeOnLink(RailsimTestUtils.EventCollector collector, String veh, String link) {
		return collector.events.stream()
			.filter(ev -> ev instanceof RailsimTrainStateEvent state
				&& state.getVehicleId().toString().equals(veh)
				&& state.getHeadLink().toString().equals(link))
			.mapToDouble(Event::getTime)
			.min()
			.orElse(Double.POSITIVE_INFINITY);
	}

	@Test
	void testReverseReleasesArrivalReservations() {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroReverseStub.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimTestUtils.Holder test = new RailsimTestUtils.Holder(new RailsimEngine(eventsManager, config, resources, trains,
			new SimpleDisposition(resources, speed, router), createTrainTimeDistanceHandler()), net);

		// The train is longer than the platform link p6 and reverses onto the departure links q1..q5.
		// No further stop is reached after p6 ("none"), the helper only needs it to end the dwell.
		RailsimTestUtils.createTransitDeparture(test, createReversibleType("reversing", 205), "reversing", 0,
			List.of("p1", "p2", "p3", "p4", "p5", "p6", "q1", "q2", "q3", "q4", "q5"),
			"p6", 60.0, "none");

		// The follower only needs the platform approach p5, which the reversing train has left long before.
		RailsimTestUtils.createDeparture(test, createReversibleType("following", 100), "following", 120,
			List.of("f1", "p5", "p6"));

		test.doSimStepUntil(600);
		test.debugFiles(collector, utils.getOutputDirectory() + "/reverseStub");

		RailsimTestUtils.assertThat(collector).hasSizeGreaterThan(5);
		assertThat(collector.events.stream().anyMatch(ev -> ev instanceof RailsimTrainStateEvent state
			&& state.getVehicleId().toString().equals("reversing")
			&& state.getHeadLink().toString().equals("q5")
			&& FuzzyUtils.equals(state.getSpeed(), 0))).isTrue();

		// Reservations of the arrival links must not outlive the reversal: the follower can enter the
		// platform approach right after its departure instead of waiting for the reversing train's
		// route end, where all reservations are dropped.
		assertThat(firstTimeOnLink(collector, "following", "p5")).isLessThan(250);
	}

	@Test
	void testReverseKeepsApprovedDistanceWithinReservedTrack() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroReverseStub.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains, new SimpleDisposition(resources, speed, router),
			createTrainTimeDistanceHandler());

		List<RailLink> route = new ArrayList<>(List.of("p1", "p2", "p3", "p4", "p5", "p6", "q1", "q2", "q3", "q4", "q5").stream()
			.map(id -> resources.getLink(Id.createLinkId(id))).toList());

		TrainInfo info = new TrainInfo(Id.create("reversing", VehicleType.class), 205, 44.444, 0.5, 0.5, 0.5, 0.0);

		// The train stands on the short platform link p6, its body reaches back to p2.
		TrainState state = createState(info, "reversing", route, 6, 5, route.get(5).length, 1, 21.229358279466254);
		state.timestamp = 100;
		state.speed = 0;
		state.targetSpeed = 0;
		state.acceleration = 0;
		state.approvedDist = 0;
		state.approvedSpeed = 0;

		resources.tryBlockLink(100, route.get(5), RailResourceManager.ANY_TRACK_NON_BLOCKING, state);

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.REVERSE_TRAIN);
		event.plannedTime = 100;

		// Reserves the departure track from the end of p6 and reverses: the head moves 205 m forward onto q3
		// without driving.
		invokeEnterLink(engine, 100, event);

		assertThat(state.headLink).isEqualTo(route.get(8).getLinkId());

		// The approved distance is measured from the head and must end within the track the train holds.
		double reservedAhead = route.get(state.routeIdx - 1).length - state.headPosition;
		for (int i = state.routeIdx; i < route.size() && resources.isBlockedBy(route.get(i), state); i++) {
			reservedAhead += route.get(i).length;
		}

		assertThat(state.approvedDist)
			.describedAs("approved distance after the reversal must not reach beyond the reserved track")
			.isLessThanOrEqualTo(reservedAhead + 1e-6);
	}

	@Test
	void testReverseWaitsForUnheldDepartureTrack() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroReverseStub.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains, new SimpleDisposition(resources, speed, router),
			createTrainTimeDistanceHandler());

		List<RailLink> route = new ArrayList<>(List.of("p1", "p2", "p3", "p4", "p5", "p6", "q1", "q2", "q3", "q4", "q5").stream()
			.map(id -> resources.getLink(Id.createLinkId(id))).toList());

		TrainInfo info = new TrainInfo(Id.create("reversing", VehicleType.class), 205, 44.444, 0.5, 0.5, 0.5, 0.0);

		// The train stands on the short platform link p6, its body reaches back to p2.
		TrainState state = createState(info, "reversing", route, 6, 5, route.get(5).length, 1, 21.229358279466254);
		state.timestamp = 100;
		state.speed = 0;
		state.targetSpeed = 0;
		state.acceleration = 0;
		state.approvedDist = 0;
		state.approvedSpeed = 0;

		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();

		// The train holds the platform track in the arrival direction.
		resources.tryBlockLink(100, route.get(5), RailResourceManager.ANY_TRACK_NON_BLOCKING, state);

		// Another train holds the departure track that the rebuilt body would cover (q3). The reversal
		// must not move the body onto it.
		TrainState other = createState(info, "other", new ArrayList<>(List.of(route.get(8))), 1, 0, 50, 0, 0);
		resources.tryBlockLink(100, route.get(8), RailResourceManager.ANY_TRACK_NON_BLOCKING, other);

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.REVERSE_TRAIN);
		event.plannedTime = 100;

		invokeEnterLink(engine, 100, event);

		assertThat(state.headLink).isEqualTo(route.get(5).getLinkId());
		assertThat(state.tailLink).isEqualTo(route.get(1).getLinkId());
		assertThat(state.routeIdx).isEqualTo(6);
		assertThat(event.type).isEqualTo(UpdateEvent.Type.REVERSE_TRAIN);
		assertThat(event.plannedTime).isEqualTo(100 + config.getPollInterval());

		// Once the departure track is free, the train reverses.
		resources.releaseLink(110, route.get(8), other.driver);
		state.timestamp = 110;
		event.plannedTime = 110;

		invokeEnterLink(engine, 110, event);

		assertThat(state.headLink).isEqualTo(route.get(8).getLinkId());
		assertThat(state.tailLink).isEqualTo(route.get(6).getLinkId());
		assertThat(state.routeIdx).isEqualTo(9);
		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();
	}

	@Test
	@SuppressWarnings("unchecked")
	void testBodyLinksUseTheLengthOfEachLink() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMicroReverseStub.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), new TrainManager());

		// p1 200 m, p2 31.6 m, p3 28.4 m, p4 31.6 m, p5 116.1 m, p6 18.5 m: links of unequal length.
		List<RailLink> route = List.of("p1", "p2", "p3", "p4", "p5", "p6").stream()
			.map(id -> resources.getLink(Id.createLinkId(id))).toList();

		Method bodyLinks = RailsimEngine.class.getDeclaredMethod("bodyLinks", List.class, int.class, double.class, double.class);
		bodyLinks.setAccessible(true);

		// Head at the end of p5, 150 m train: 116.1 m on p5, 31.6 m on p4 and the last 2.3 m on p3.
		List<RailLink> body = (List<RailLink>) bodyLinks.invoke(null, route, 5, route.get(4).length, 150.0);
		assertThat(body).containsExactly(route.get(4), route.get(3), route.get(2));

		// Head at the end of p6, 120 m train: 18.5 m on p6 and the remaining 101.5 m on p5, nothing on p4.
		body = (List<RailLink>) bodyLinks.invoke(null, route, 6, route.get(5).length, 120.0);
		assertThat(body).containsExactly(route.get(5), route.get(4));
	}

	@Test
	void testReverseHoldsMovingBlockTrackPerLink() throws ReflectiveOperationException {

		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMixedTypes.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains, new SimpleDisposition(resources, speed, router),
			createTrainTimeDistanceHandler());

		Method isHeld = RailsimEngine.class.getDeclaredMethod("isHeld", TrainState.class, RailLink.class, double.class);
		isHeld.setAccessible(true);

		TrainInfo info = new TrainInfo(Id.create("train", VehicleType.class), 100, 44.444, 0.5, 0.5, 0.5, 0.0);

		// Moving block l23 (2-3, 3-4): holding 2-3 does not reserve 3-4.
		List<RailLink> moving = new ArrayList<>(List.of(resources.getLink(Id.createLinkId("2-3")), resources.getLink(Id.createLinkId("3-4"))));
		TrainState onMoving = createState(info, "moving", moving, 1, 0, 100, 0, 0);
		resources.tryBlockLink(0, moving.get(0), 0, onMoving);
		assertThat(resources.isBlockedBy(moving.get(0), onMoving)).isTrue();
		assertThat((boolean) isHeld.invoke(engine, onMoving, moving.get(1), 1.0)).isFalse();

		// A following train on the same track can reserve only up to the leading tail.
		onMoving.tailPosition = 25;
		TrainState follower = createState(info, "follower", moving, 1, 0, 10, 0, 0);
		assertThat(resources.tryBlockLink(0, moving.get(0), 0, follower)).isEqualTo(25);
		assertThat((boolean) isHeld.invoke(engine, follower, moving.get(0), 25.0)).isTrue();
		assertThat((boolean) isHeld.invoke(engine, follower, moving.get(0), 26.0)).isFalse();

		// Releasing a link clears its reserved distance even while another link of the resource is held.
		resources.tryBlockLink(0, moving.get(1), 0, onMoving);
		resources.releaseLink(0, moving.get(0), onMoving.driver);
		assertThat(resources.isBlockedBy(moving.get(0), onMoving)).isFalse();

		// Fixed block l67 (6-7, 7-8): the resource is reserved per driver, holding 6-7 holds the track.
		List<RailLink> fixed = new ArrayList<>(List.of(resources.getLink(Id.createLinkId("6-7")), resources.getLink(Id.createLinkId("7-8"))));
		TrainState onFixed = createState(info, "fixed", fixed, 1, 0, 50, 0, 0);
		resources.tryBlockLink(0, fixed.get(0), RailResourceManager.ANY_TRACK_NON_BLOCKING, onFixed);
		assertThat(resources.isBlockedBy(fixed.get(0), onFixed)).isTrue();
		assertThat((boolean) isHeld.invoke(engine, onFixed, fixed.get(1), 50.0)).isTrue();
	}

	/**
	 * Create a train state with a driver and a vehicle, so that it can reserve tracks.
	 */
	private static TrainState createState(TrainInfo info, String veh, List<RailLink> route, int routeIdx,
										  int headIdx, double headPosition, int tailIdx, double tailPosition) {

		MobsimVehicle mobVeh = Mockito.mock(MobsimVehicle.class, Answers.RETURNS_MOCKS);
		MobsimDriverAgent driver = Mockito.mock(MobsimDriverAgent.class, Answers.RETURNS_MOCKS);
		Vehicle vehicle = VehicleUtils.createVehicle(Id.createVehicleId(veh),
			VehicleUtils.createVehicleType(Id.create(info.id().toString(), VehicleType.class)));

		Mockito.when(mobVeh.getVehicle()).thenReturn(vehicle);
		Mockito.when(mobVeh.getId()).thenReturn(vehicle.getId());
		Mockito.when(driver.getVehicle()).thenReturn(mobVeh);
		Mockito.when(driver.getId()).thenReturn(Id.createPersonId("driver_" + veh));

		TrainState state = new TrainState(driver, info, 0, route.getFirst().getLinkId(), new ArrayList<>(route));
		state.headLink = route.get(headIdx).getLinkId();
		state.headPosition = headPosition;
		state.tailLink = route.get(tailIdx).getLinkId();
		state.tailPosition = tailPosition;
		state.routeIdx = routeIdx;
		return state;
	}

	@Test
	void testLeaveLinkDoesNotAdvanceTailBeforeBoundary() throws ReflectiveOperationException {
		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMixedTypes.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains, new SimpleDisposition(resources, speed, router),
			createTrainTimeDistanceHandler());

		RailLink link12 = resources.getLink(Id.createLinkId("1-2"));
		RailLink link23 = resources.getLink(Id.createLinkId("2-3"));
		RailLink link34 = resources.getLink(Id.createLinkId("3-4"));

		Vehicle vehicle = VehicleUtils.createVehicle(Id.createVehicleId("sprinter"), RailsimTestUtils.vehicles.get(TestVehicle.Sprinter));
		MobsimVehicle mobsimVehicle = Mockito.mock(MobsimVehicle.class, Answers.RETURNS_MOCKS);
		RailsimTransitDriverAgent driver = Mockito.mock(RailsimTransitDriverAgent.class, Answers.RETURNS_MOCKS);

		Mockito.when(mobsimVehicle.getVehicle()).thenReturn(vehicle);
		Mockito.when(mobsimVehicle.getId()).thenReturn(vehicle.getId());
		Mockito.when(driver.getVehicle()).thenReturn(mobsimVehicle);
		Mockito.when(driver.getId()).thenReturn(Id.createPersonId("driver_sprinter"));
		Mockito.when(driver.getMode()).thenReturn("rail");

		TrainState state = new TrainState(driver,
			new TrainInfo(vehicle.getType().getId(), vehicle.getType().getLength(), 90, 0.7, 0.7, 0.7, -1),
			707.298, link23.getLinkId(), new ArrayList<>(List.of(link12, link23, link34)));
		state.headLink = link23.getLinkId();
		state.headPosition = 7.561;
		state.tailLink = link12.getLinkId();
		state.tailPosition = 807.561;
		state.routeIdx = 2;
		state.speed = 0;
		state.targetSpeed = 0;
		state.acceleration = 0;
		state.approvedDist = 0;
		state.approvedSpeed = 0;

		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.LEAVE_LINK);
		event.plannedTime = 708.0;

		invokeLeaveLink(engine, 708.0, event);

		assertThat(state.tailLink).isEqualTo(link12.getLinkId());
		assertThat(state.tailPosition).isEqualTo(807.561);
		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();
		assertThat(event.type).isNotEqualTo(UpdateEvent.Type.LEAVE_LINK);
		assertThat(collector.events).noneMatch(RailsimTrainLeavesLinkEvent.class::isInstance);
	}

	@Test
	void testLeaveLinkKeepsTailOvershoot() throws ReflectiveOperationException {
		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMixedTypes.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains, new SimpleDisposition(resources, speed, router),
			createTrainTimeDistanceHandler());

		RailLink link12 = resources.getLink(Id.createLinkId("1-2"));
		RailLink link23 = resources.getLink(Id.createLinkId("2-3"));
		RailLink link34 = resources.getLink(Id.createLinkId("3-4"));

		Vehicle vehicle = VehicleUtils.createVehicle(Id.createVehicleId("sprinter"), RailsimTestUtils.vehicles.get(TestVehicle.Sprinter));
		MobsimVehicle mobsimVehicle = Mockito.mock(MobsimVehicle.class, Answers.RETURNS_MOCKS);
		RailsimTransitDriverAgent driver = Mockito.mock(RailsimTransitDriverAgent.class, Answers.RETURNS_MOCKS);

		Mockito.when(mobsimVehicle.getVehicle()).thenReturn(vehicle);
		Mockito.when(mobsimVehicle.getId()).thenReturn(vehicle.getId());
		Mockito.when(driver.getVehicle()).thenReturn(mobsimVehicle);
		Mockito.when(driver.getId()).thenReturn(Id.createPersonId("driver_sprinter"));
		Mockito.when(driver.getMode()).thenReturn("rail");

		// 200 m train running at 10 m/s: the tail is 5 m before the end of 1-2 and moves 80 m until the
		// leave-link event is processed, i.e. 75 m of the tail are already beyond the link boundary.
		TrainState state = new TrainState(driver,
			new TrainInfo(vehicle.getType().getId(), vehicle.getType().getLength(), 90, 0.7, 0.7, 0.7, -1),
			700, link23.getLinkId(), new ArrayList<>(List.of(link12, link23, link34)));
		state.headLink = link23.getLinkId();
		state.headPosition = 195;
		state.tailLink = link12.getLinkId();
		state.tailPosition = 995;
		state.routeIdx = 2;
		state.speed = 10;
		state.targetSpeed = 10;
		state.acceleration = 0;
		state.allowedMaxSpeed = 90;
		state.targetDecelDist = Double.POSITIVE_INFINITY;
		state.approvedDist = 1000;

		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();

		UpdateEvent event = new UpdateEvent(state, UpdateEvent.Type.LEAVE_LINK);
		event.plannedTime = 708.0;

		invokeLeaveLink(engine, 708.0, event);

		assertThat(state.tailLink).isEqualTo(link23.getLinkId());
		assertThat(state.tailPosition).isEqualTo(75);
		assertThat(RailsimCalc.checkTrainLength(state)).isTrue();
		assertThat(collector.events)
			.filteredOn(RailsimTrainLeavesLinkEvent.class::isInstance)
			.hasSize(1);
	}

	@Test
	void testAllowedSpeedFollowsTrainBodyNotTailPointer() throws ReflectiveOperationException {
		Network net = NetworkUtils.readNetwork(new File(utils.getPackageInputDirectory(), "networkMixedTypes.xml").toString());
		RailsimConfigGroup config = new RailsimConfigGroup();
		TrainManager trains = new TrainManager();
		RailResourceManager resources = new RailResourceManagerImpl(eventsManager, config, net, new NoDeadlockAvoidance(net), trains);
		MaxSpeedProfile speed = new MaxSpeedProfile();
		TrainRouter router = new TrainRouter(net, resources);
		RailsimEngine engine = new RailsimEngine(eventsManager, config, resources, trains, new SimpleDisposition(resources, speed, router),
			createTrainTimeDistanceHandler());

		// 1-2 is by far the slowest link of the network
		RailLink link12 = resources.getLink(Id.createLinkId("1-2"));
		RailLink link23 = resources.getLink(Id.createLinkId("2-3"));
		RailLink link34 = resources.getLink(Id.createLinkId("3-4"));

		Vehicle vehicle = VehicleUtils.createVehicle(Id.createVehicleId("sprinter"), RailsimTestUtils.vehicles.get(TestVehicle.Sprinter));
		MobsimVehicle mobsimVehicle = Mockito.mock(MobsimVehicle.class, Answers.RETURNS_MOCKS);
		RailsimTransitDriverAgent driver = Mockito.mock(RailsimTransitDriverAgent.class, Answers.RETURNS_MOCKS);

		Mockito.when(mobsimVehicle.getVehicle()).thenReturn(vehicle);
		Mockito.when(mobsimVehicle.getId()).thenReturn(vehicle.getId());
		Mockito.when(driver.getVehicle()).thenReturn(mobsimVehicle);
		Mockito.when(driver.getId()).thenReturn(Id.createPersonId("driver_sprinter"));
		Mockito.when(driver.getMode()).thenReturn("rail");

		// The 200 m body is entirely on 2-3 and 3-4, but the tail pointer still points at 1-2, as it does
		// after a deferred tail update. Only the 50 km/h of the covered links may cap the train.
		TrainState state = new TrainState(driver,
			new TrainInfo(vehicle.getType().getId(), vehicle.getType().getLength(), 90, 0.7, 0.7, 0.7, -1),
			0, link34.getLinkId(), new ArrayList<>(List.of(link12, link23, link34)));
		state.headLink = link34.getLinkId();
		state.headPosition = 100;
		state.tailLink = link12.getLinkId();
		state.tailPosition = 1000;
		state.routeIdx = 3;

		assertThat(link12.getAllowedFreespeed(driver)).isLessThan(10);
		assertThat(invokeRetrieveAllowedMaxSpeed(engine, state)).isEqualTo(50.0);
	}

	@Test
	void testTrainBodyLengthStaysConsistentOverShortLinks() {

		RailsimTestUtils.Holder test = getTestEngine("networkMixedTypes.xml");
		RailsimTestUtils.createDeparture(test, TestVehicle.Sprinter, "sprinter", 0, "1-2", "20-21");

		test.doSimStepUntil(3000);
		test.debugFiles(collector, utils.getOutputDirectory() + "/tailOvershoot");

		List<RailsimTrainStateEvent> states = collector.events.stream()
			.filter(RailsimTrainStateEvent.class::isInstance)
			.map(RailsimTrainStateEvent.class::cast)
			.toList();

		assertThat(states).isNotEmpty();

		// The network is a single chain of links 1-2, 2-3, ... 20-21, which is also the driven route.
		List<RailLink> route = new ArrayList<>();
		for (int i = 1; i < 21; i++) {
			route.add(new RailLink(test.network().getLinks().get(Id.createLinkId(i + "-" + (i + 1))), null));
		}

		for (RailsimTrainStateEvent ev : states) {
			TrainState state = new TrainState(null, new TrainInfo(Id.create("train", VehicleType.class), 200, 90, 0.7, 0.7, 0.7, -1),
				ev.getTime(), ev.getHeadLink(), new ArrayList<>(route));
			state.headLink = ev.getHeadLink();
			state.headPosition = ev.getHeadPosition();
			state.tailLink = ev.getTailLink();
			state.tailPosition = ev.getTailPosition();

			assertThat(RailsimCalc.checkTrainLength(state))
				.as("train body at t = %.0f (head %s %.2f, tail %s %.2f)", ev.getTime(), ev.getHeadLink(),
					ev.getHeadPosition(), ev.getTailLink(), ev.getTailPosition())
				.isTrue();
		}
	}

	@Test
	void testCongested() {

		RailsimTestUtils.Holder test = getTestEngine("networkMicroBi.xml");

		RailsimTestUtils.createDeparture(test, TestVehicle.Cargo, "cargo", 0, "l1-2", "l5-6");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio", 60, "l1-2", "l5-6");

		test.doSimStepUntil(600);
		test.debugFiles(collector, utils.getOutputDirectory() + "/congested");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("cargo", 359, 2000, 0)
			.hasTrainState("regio", 474, 2000, 0);

	}

	@Test
	void testCongestedWithHeadway() {

		RailsimTestUtils.Holder test = getTestEngine("networkMicroBi.xml", l -> RailsimUtils.setMinimumHeadwayTime(l, 60));

		RailsimTestUtils.createDeparture(test, TestVehicle.Cargo, "cargo", 0, "l1-2", "l5-6");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio", 60, "l1-2", "l5-6");

		test.doSimStepUntil(600);
		test.debugFiles(collector, utils.getOutputDirectory() + "/congestedWithHeadway");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("cargo", 359, 2000, 0)
			.hasTrainState("regio", 485, 2000, 0);

	}


	@Test
	void testOpposite() {

		RailsimTestUtils.Holder test = getTestEngine("networkMicroBi.xml");

		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio1", 0, "l1-2", "l7-8");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio2", 0, "l8-7", "l2-1");

		test.doSimStepUntil(600);
		test.debugFiles(collector, utils.getOutputDirectory() + "/opposite");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("regio1", 293, 600, 0)
			.hasTrainState("regio2", 358, 1000, 0);


		test = getTestEngine("networkMicroBi.xml");

		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio1", 0, "l1-2", "l7-8");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio2", 0, "l8-7", "l2-1");

		test.doStateUpdatesUntil(600, 1);
		test.debugFiles(collector, utils.getOutputDirectory() + "/opposite_detailed");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("regio1", 293, 600, 0)
			.hasTrainState("regio2", 358, 1000, 0);

	}

	@Test
	void testVaryingSpeedOne() {

		RailsimTestUtils.Holder test = getTestEngine("networkMesoUni.xml");

		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio", 0, "t1_IN-t1_OUT", "t3_IN-t3_OUT");

		test.doSimStepUntil(10000);
		test.debugFiles(collector, utils.getOutputDirectory() + "/varyingSpeedOne");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("regio", 7599, 0, 2.7777777)
			.hasTrainState("regio", 7674, 200, 0);

		test = getTestEngine("networkMesoUni.xml");

		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio", 0, "t1_IN-t1_OUT", "t3_IN-t3_OUT");

		test.doStateUpdatesUntil(10000, 1);
		test.debugFiles(collector, utils.getOutputDirectory() + "/varyingSpeedOne_detailed");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("regio", 7599, 0, 2.7777777)
			.hasTrainState("regio", 7674, 200, 0);

	}

	@Test
	void testVaryingSpeedMany() {

		RailsimTestUtils.Holder test = getTestEngine("networkMesoUni.xml");

		for (int i = 0; i < 10; i++) {
			RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio" + i, 60 * i, "t1_IN-t1_OUT", "t3_IN-t3_OUT");
		}

		test.doSimStepUntil(30000);
		test.debugFiles(collector, utils.getOutputDirectory() + "/varyingSpeedMany");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("regio0", 7599, 0, 2.7777777)
			.hasTrainState("regio0", 7674, 200, 0)
			.hasTrainState("regio1", 7734, 200, 0)
			.hasTrainState("regio9", 23107, 200, 0);

		test = getTestEngine("networkMesoUni.xml");

		for (int i = 0; i < 10; i++) {
			RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio" + i, 60 * i, "t1_IN-t1_OUT", "t3_IN-t3_OUT");
		}

		test.doStateUpdatesUntil(30000, 1);
		test.debugFiles(collector, utils.getOutputDirectory() + "/varyingSpeedMany_detailed");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("regio0", 7599, 0, 2.7777777)
			.hasTrainState("regio0", 7674, 200, 0)
			.hasTrainState("regio1", 7734, 200, 0)
			.hasTrainState("regio9", 23107, 200, 0);

	}

	@Test
	void testTrainFollowing() {

		RailsimTestUtils.Holder test = getTestEngine("networkMicroUni.xml");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio1", 0, "1-2", "20-21");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio2", 0, "1-2", "20-21");

		test.doSimStepUntil(5000);
		test.debugFiles(collector, utils.getOutputDirectory() + "/trainFollowing");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("regio1", 1138, 1000, 0)
			.hasTrainState("regio2", 1517, 1000, 0);

		test = getTestEngine("networkMicroUni.xml");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio1", 0, "1-2", "20-21");
		RailsimTestUtils.createDeparture(test, TestVehicle.Regio, "regio2", 0, "1-2", "20-21");

		test.doStateUpdatesUntil(5000, 1);
		test.debugFiles(collector, utils.getOutputDirectory() + "/trainFollowing_detailed");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("regio1", 1138, 1000, 0)
			.hasTrainState("regio2", 1517, 1000, 0);
	}

	@Test
	void testMicroTrainFollowingVaryingSpeed() {

		RailsimTestUtils.Holder test = getTestEngine("networkMicroVaryingSpeed.xml");

		RailsimTestUtils.createDeparture(test, TestVehicle.Cargo, "cargo1", 0, "1-2", "20-21");
		RailsimTestUtils.createDeparture(test, TestVehicle.Cargo, "cargo2", 15, "1-2", "20-21");

		test.doSimStepUntil(3000);
		test.debugFiles(collector, utils.getOutputDirectory() + "/microVarying");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("cargo1", 1278, 1000, 0)
			.hasTrainState("cargo2", 2033, 1000, 0);

		// Same test with state updates
		test = getTestEngine("networkMicroVaryingSpeed.xml");
		RailsimTestUtils.createDeparture(test, TestVehicle.Cargo, "cargo1", 0, "1-2", "20-21");
		RailsimTestUtils.createDeparture(test, TestVehicle.Cargo, "cargo2", 15, "1-2", "20-21");
		test.doStateUpdatesUntil(3000, 1);
		test.debugFiles(collector, utils.getOutputDirectory() + "/microVarying_detailed");

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("cargo1", 1278, 1000, 0)
			.hasTrainState("cargo2", 2033, 1000, 0);


	}

	@Test
	void testNoStopCommandOnOpenLine() {

		RailsimTestUtils.Holder test = getTestEngine("networkShortLinks.xml");

		RailsimTestUtils.createDeparture(test, TestVehicle.Sprinter, "train", 0, "1-2", "14-15");

		test.doSimStepUntil(200);
		test.debugFiles(collector, utils.getOutputDirectory() + "/noStopOnOpenLine");

		// A reserved window that ends less than the safety distance (10 m) behind the required stopping
		// distance must not be treated as a stop. On a sequence of short links this happened on the open
		// line, and the train braked for a stop that never existed. Only the final approach may stop.
		List<String> stopCommands = collector.events.stream()
			.filter(RailsimTrainStateEvent.class::isInstance)
			.map(RailsimTrainStateEvent.class::cast)
			.filter(ev -> !ev.getHeadLink().toString().equals("14-15"))
			.filter(ev -> ev.getSpeed() > 0 && ev.getTargetSpeed() == 0)
			.map(ev -> String.format("t=%.1f link=%s speed=%.2f", ev.getTime(), ev.getHeadLink(), ev.getSpeed()))
			.toList();

		assertThat(stopCommands).isEmpty();

		RailsimTestUtils.assertThat(collector)
			.hasTrainState("train", 73, 500, 0);
	}
}
