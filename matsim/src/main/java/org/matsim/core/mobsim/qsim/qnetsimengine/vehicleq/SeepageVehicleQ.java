/* *********************************************************************** *
 * project: org.matsim.*
 * SeepageVehicleQ.java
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

import java.util.AbstractQueue;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;
import java.util.Set;

import org.matsim.core.mobsim.framework.MobsimDriverAgent;
import org.matsim.core.mobsim.qsim.qnetsimengine.QVehicle;

/**
 * Vehicle queue for {@link org.matsim.core.config.groups.QSimConfigGroup.LinkDynamics#SeepageQ}.
 * <p>
 * Orders vehicles like {@link PassingVehicleQ}, by their earliest link exit time, but keeps the vehicles of the seep modes in a priority
 * queue of their own. {@code QueueWithBuffer} repeatedly needs the seep vehicle that may leave the link first. Since the seep queue is
 * ordered by exit time, its head is that vehicle if any seep vehicle may leave at all, so {@link #peekSeepVehicle(double)} answers in O(1).
 * The previous lookup copies and drains the whole queue on every such request, which costs O(n log n) per request and makes SeepageQ much
 * slower than PassingQ on links with many vehicles. It is still available as
 * {@link org.matsim.core.config.groups.QSimConfigGroup.SeepageImplementation#legacy}; this class is used for
 * {@link org.matsim.core.config.groups.QSimConfigGroup.SeepageImplementation#twoQueues}, the default.
 * <p>
 * {@code offer}, {@code poll} and removing a head take O(log n). {@code QueueWithBuffer} only removes vehicles it has just peeked, i.e.
 * heads. Removing any other vehicle takes O(n).
 * <p>
 * Ties in the exit time are broken by vehicle id. With two queues, ties between their heads need an explicit rule anyway, and the id
 * makes the order independent of the insertion history of the heaps.
 */
public final class SeepageVehicleQ extends AbstractQueue<QVehicle> implements VehicleQ<QVehicle> {

	static final Comparator<QVehicle> BY_EXIT_TIME_THEN_ID = (a, b) -> {
		int c = Double.compare(a.getEarliestLinkExitTime(), b.getEarliestLinkExitTime());
		return c != 0 ? c : a.getId().compareTo(b.getId());
	};

	private final Set<String> seepModes;
	private final PriorityQueue<QVehicle> seepVehicles = new PriorityQueue<>(BY_EXIT_TIME_THEN_ID);
	private final PriorityQueue<QVehicle> otherVehicles = new PriorityQueue<>(BY_EXIT_TIME_THEN_ID);

	public SeepageVehicleQ(Collection<String> seepModes) {
		this.seepModes = Set.copyOf(seepModes);
	}

	private boolean isSeepVehicle(QVehicle veh) {
		MobsimDriverAgent driver = veh.getDriver();
		return driver != null && driver.getMode() != null && seepModes.contains(driver.getMode());
	}

	@Override
	public boolean offer(QVehicle veh) {
		return (isSeepVehicle(veh) ? seepVehicles : otherVehicles).offer(veh);
	}

	/**
	 * @return the vehicle with the earliest exit time, regardless of its mode (same as {@link PassingVehicleQ#peek()}).
	 */
	@Override
	public QVehicle peek() {
		QVehicle seep = seepVehicles.peek();
		QVehicle other = otherVehicles.peek();
		if (seep == null) return other;
		if (other == null) return seep;
		return BY_EXIT_TIME_THEN_ID.compare(seep, other) <= 0 ? seep : other;
	}

	/**
	 * @return the seep vehicle with the earliest exit time if that exit time is not after {@code now}, otherwise {@code null}.
	 */
	public QVehicle peekSeepVehicle(double now) {
		QVehicle seep = seepVehicles.peek();
		return (seep != null && seep.getEarliestLinkExitTime() <= now) ? seep : null;
	}

	@Override
	public QVehicle poll() {
		QVehicle head = peek();
		if (head != null) {
			if (head == seepVehicles.peek()) {
				seepVehicles.poll();
			} else {
				otherVehicles.poll();
			}
		}
		return head;
	}

	@Override
	public boolean remove(Object o) {
		// QueueWithBuffer only removes vehicles it has just peeked, i.e. the head of one of the two queues: O(log n)
		if (o == null) return false;
		if (o == seepVehicles.peek()) {
			seepVehicles.poll();
			return true;
		}
		if (o == otherVehicles.peek()) {
			otherVehicles.poll();
			return true;
		}
		return seepVehicles.remove(o) || otherVehicles.remove(o);
	}

	@Override
	public void addFirst(QVehicle veh) {
		// same as PassingVehicleQ: moving the vehicle to the front means giving it the earliest possible exit time
		veh.setEarliestLinkExitTime(Double.NEGATIVE_INFINITY);
		this.add(veh);
	}

	@Override
	public Iterator<QVehicle> iterator() {
		return new Iterator<>() {
			private final Iterator<QVehicle> seepIt = seepVehicles.iterator();
			private final Iterator<QVehicle> otherIt = otherVehicles.iterator();
			private Iterator<QVehicle> last = null;

			@Override
			public boolean hasNext() {
				return seepIt.hasNext() || otherIt.hasNext();
			}

			@Override
			public QVehicle next() {
				if (seepIt.hasNext()) {
					last = seepIt;
					return seepIt.next();
				}
				if (otherIt.hasNext()) {
					last = otherIt;
					return otherIt.next();
				}
				throw new NoSuchElementException();
			}

			@Override
			public void remove() {
				if (last == null) throw new IllegalStateException();
				last.remove();
				last = null;
			}
		};
	}

	@Override
	public int size() {
		return seepVehicles.size() + otherVehicles.size();
	}

	@Override
	public boolean isEmpty() {
		return seepVehicles.isEmpty() && otherVehicles.isEmpty();
	}

	@Override
	public void clear() {
		seepVehicles.clear();
		otherVehicles.clear();
	}
}
