/* *********************************************************************** *
 * project: org.matsim.*
 * SeepageVehicleQTest.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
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

package org.matsim.core.mobsim.qsim.qnetsimengine.vehicleq;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.core.mobsim.framework.MobsimDriverAgent;
import org.matsim.core.mobsim.qsim.qnetsimengine.QVehicle;
import org.matsim.core.mobsim.qsim.qnetsimengine.QVehicleImpl;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

class SeepageVehicleQTest {

	private static final List<String> SEEP_MODES = List.of(TransportMode.bike);

	private final VehicleType type = VehicleUtils.createVehicleType(Id.create("type", VehicleType.class));
	private final MobsimDriverAgent carDriver = driver(TransportMode.car);
	private final MobsimDriverAgent bikeDriver = driver(TransportMode.bike);

	@Test
	void findsSeepVehicleThatMayLeaveBehindWaitingCars() {
		SeepageVehicleQ queue = new SeepageVehicleQ(SEEP_MODES);
		QVehicle car1 = vehicle("car-1", carDriver, 10);
		QVehicle car2 = vehicle("car-2", carDriver, 11);
		QVehicle bike = vehicle("bike-1", bikeDriver, 12);
		queue.add(bike);
		queue.add(car2);
		queue.add(car1);

		assertSame(car1, queue.peek());
		assertSame(bike, queue.peekSeepVehicle(20));
		assertEquals(3, queue.size());
	}

	@Test
	void returnsNoSeepVehicleBeforeItsExitTime() {
		SeepageVehicleQ queue = new SeepageVehicleQ(SEEP_MODES);
		QVehicle car = vehicle("car-1", carDriver, 10);
		QVehicle bike = vehicle("bike-1", bikeDriver, 30);
		queue.add(car);
		queue.add(bike);

		assertNull(queue.peekSeepVehicle(29));
		assertSame(bike, queue.peekSeepVehicle(30), "a seep vehicle may leave at its earliest exit time");
		assertNull(new SeepageVehicleQ(SEEP_MODES).peekSeepVehicle(100));
	}

	@Test
	void peekAndPollFollowTheEarliestExitTimeOfBothQueues() {
		SeepageVehicleQ queue = new SeepageVehicleQ(SEEP_MODES);
		QVehicle car = vehicle("car-1", carDriver, 15);
		QVehicle bike = vehicle("bike-1", bikeDriver, 12);
		queue.add(car);
		queue.add(bike);

		assertSame(bike, queue.peek());
		assertSame(bike, queue.poll());
		assertSame(car, queue.peek());
		assertSame(car, queue.poll());
		assertNull(queue.peek());
		assertNull(queue.poll());
		assertTrue(queue.isEmpty());
	}

	@Test
	void breaksTiesByVehicleId() {
		SeepageVehicleQ queue = new SeepageVehicleQ(SEEP_MODES);
		QVehicle first = vehicle("veh-1", carDriver, 10);
		QVehicle second = vehicle("veh-2", bikeDriver, 10);
		QVehicle third = vehicle("veh-3", carDriver, 10);
		queue.add(third);
		queue.add(second);
		queue.add(first);

		assertSame(first, queue.poll());
		assertSame(second, queue.poll());
		assertSame(third, queue.poll());
	}

	@Test
	void addFirstMovesVehicleToTheFront() {
		SeepageVehicleQ queue = new SeepageVehicleQ(SEEP_MODES);
		QVehicle car = vehicle("car-1", carDriver, 5);
		QVehicle bike = vehicle("bike-1", bikeDriver, 100);
		queue.add(car);
		queue.addFirst(bike);

		assertEquals(Double.NEGATIVE_INFINITY, bike.getEarliestLinkExitTime());
		assertSame(bike, queue.peek());
		assertSame(bike, queue.peekSeepVehicle(0));
	}

	@Test
	void removesHeadsAndOtherVehicles() {
		SeepageVehicleQ queue = new SeepageVehicleQ(SEEP_MODES);
		QVehicle car1 = vehicle("car-1", carDriver, 10);
		QVehicle car2 = vehicle("car-2", carDriver, 20);
		QVehicle bike1 = vehicle("bike-1", bikeDriver, 15);
		QVehicle bike2 = vehicle("bike-2", bikeDriver, 25);
		queue.addAll(List.of(car1, car2, bike1, bike2));

		assertTrue(queue.remove(bike2), "not the head of its queue");
		assertTrue(queue.remove(car1), "head of its queue");
		assertFalse(queue.remove(car1), "already removed");
		assertFalse(queue.remove(null));
		assertEquals(2, queue.size());
		assertSame(bike1, queue.poll());
		assertSame(car2, queue.poll());
		assertTrue(queue.isEmpty());
	}

	@Test
	void iteratorVisitsEveryVehicleOnceAndCanRemove() {
		SeepageVehicleQ queue = new SeepageVehicleQ(SEEP_MODES);
		List<QVehicle> vehicles = List.of(vehicle("car-1", carDriver, 10), vehicle("bike-1", bikeDriver, 11),
			vehicle("car-2", carDriver, 12), vehicle("bike-2", bikeDriver, 13));
		queue.addAll(vehicles);

		Set<QVehicle> seen = new HashSet<>();
		for (QVehicle veh : queue) {
			assertTrue(seen.add(veh), "visited twice: " + veh.getId());
		}
		assertEquals(new HashSet<>(vehicles), seen);

		Iterator<QVehicle> it = queue.iterator();
		while (it.hasNext()) {
			if (it.next().getDriver() == bikeDriver) {
				it.remove();
			}
		}
		assertEquals(2, queue.size());
		assertNull(queue.peekSeepVehicle(Double.POSITIVE_INFINITY));

		queue.clear();
		assertTrue(queue.isEmpty());
	}

	/**
	 * Drives the queue the way {@code QueueWithBuffer} does (insert vehicles, ask for the next one, remove it if it may leave) and checks
	 * every answer against the previous implementation, which copied all vehicles into a sorted queue and drained the copy until the first
	 * seep vehicle that may leave. Exit times are whole seconds, so that many vehicles share one.
	 */
	@Test
	void givesTheSameAnswersAsTheFullScan() {
		Random random = new Random(4711);
		SeepageVehicleQ queue = new SeepageVehicleQ(SEEP_MODES);
		List<QVehicle> reference = new ArrayList<>();
		double now = 0;
		int created = 0;
		int overtakes = 0;

		for (int step = 0; step < 20_000; step++) {
			double r = random.nextDouble();
			if (r < 0.45) {
				MobsimDriverAgent driver = random.nextDouble() < 0.3 ? bikeDriver : carDriver;
				QVehicle veh = vehicle("random-" + created++, driver, now + random.nextInt(60));
				if (random.nextDouble() < 0.05) {
					queue.addFirst(veh);
				} else {
					queue.add(veh);
				}
				reference.add(veh);
			} else if (r < 0.65) {
				now += random.nextInt(5);
			} else {
				int flowCapacity = 1 + random.nextInt(3);
				for (int moved = 0; moved < flowCapacity; moved++) {
					QVehicle expected = fullScan(reference, now);
					QVehicle actual = nextVehicle(queue, now);
					assertSame(expected, actual, "step " + step);
					if (actual == null || actual.getEarliestLinkExitTime() > now) {
						break;
					}
					if (actual != queue.peek()) {
						overtakes++;
					}
					assertTrue(queue.remove(actual));
					reference.remove(actual);
				}
			}
			assertEquals(reference.size(), queue.size());
			assertSame(reference.stream().min(SeepageVehicleQ.BY_EXIT_TIME_THEN_ID).orElse(null), queue.peek());
		}
		assertTrue(overtakes > 100, "the test should let seep vehicles overtake, but only " + overtakes + " did");
	}

	/**
	 * The previous lookup of {@code QueueWithBuffer.peekFromVehQueue}, without the 4:1 rule, using the same order as {@link SeepageVehicleQ}.
	 */
	private static QVehicle fullScan(Collection<QVehicle> vehicles, double now) {
		PriorityQueue<QVehicle> copy = new PriorityQueue<>(SeepageVehicleQ.BY_EXIT_TIME_THEN_ID);
		copy.addAll(vehicles);
		QVehicle first = copy.peek();
		while (!copy.isEmpty()) {
			QVehicle veh = copy.poll();
			if (veh.getEarliestLinkExitTime() <= now && SEEP_MODES.contains(veh.getDriver().getMode())) {
				return veh;
			}
		}
		return first;
	}

	/**
	 * The new lookup of {@code QueueWithBuffer.peekFromVehQueue} for a {@link SeepageVehicleQ}, without the 4:1 rule.
	 */
	private static QVehicle nextVehicle(SeepageVehicleQ queue, double now) {
		QVehicle seepVehicle = queue.peekSeepVehicle(now);
		return seepVehicle != null ? seepVehicle : queue.peek();
	}

	private static MobsimDriverAgent driver(String mode) {
		MobsimDriverAgent driver = mock(MobsimDriverAgent.class);
		when(driver.getMode()).thenReturn(mode);
		return driver;
	}

	private QVehicle vehicle(String id, MobsimDriverAgent driver, double earliestLinkExitTime) {
		QVehicle veh = new QVehicleImpl(VehicleUtils.createVehicle(Id.create(id, Vehicle.class), type));
		veh.setDriver(driver);
		veh.setEarliestLinkExitTime(earliestLinkExitTime);
		return veh;
	}
}
