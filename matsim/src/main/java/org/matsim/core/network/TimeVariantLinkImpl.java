/* *********************************************************************** *
 * project: org.matsim.*
 * TimeVariantLinkImpl.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2008 by the members listed in the COPYING,        *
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

package org.matsim.core.network;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.*;

/**
 * A link whose freespeed, flow capacity and number of lanes change over time through {@link NetworkChangeEvent}s.
 *
 * <p>The time-dependent getters are read on hot paths (routing, QSim) from many threads. They therefore do not lock:
 * each attribute publishes its values as an immutable snapshot. Only applying or clearing events and the
 * recalculation that follows them are synchronized. The recalculation is lazy, so that registering many events one by
 * one does not recompute the attribute after every single event.
 *
 * @author laemmel
 * @author illenberger
 *
 */
 final class TimeVariantLinkImpl extends LinkImpl {

	//////////////////////////////////////////////////////////////////////
	// member variables
	//////////////////////////////////////////////////////////////////////

	/**
	 * Change events by start time. Several events may be registered for the same start time, so each time maps to a
	 * list rather than to a single event. Keying by time alone would let a later event silently evict an earlier one
	 * while the attributes' event counters still expected both.
	 */
	private TreeMap<Double,List<NetworkChangeEvent>> changeEvents;

	private final TimeVariantAttribute variableFreespeed;
	private final TimeVariantAttribute variableFlowCapacity;
	private final TimeVariantAttribute variableLanes;

	//////////////////////////////////////////////////////////////////////
	// constructor
	//////////////////////////////////////////////////////////////////////

	public static TimeVariantLinkImpl createLinkWithVariableIntervalAttributes(final Id<Link> id,
			final Node from, final Node to, final Network network, final double length,
			final double freespeed, final double capacity, final double lanes) {
		return new TimeVariantLinkImpl(id, from, to, network, length, freespeed, capacity, lanes,
				new VariableIntervalTimeVariantAttribute(),
				new VariableIntervalTimeVariantAttribute(),
				new VariableIntervalTimeVariantAttribute());
	}


	public static TimeVariantLinkImpl createLinkWithFixedIntervalAttributes(final Id<Link> id,
			final Node from, final Node to, final Network network, final double length,
			final double freespeed, final double capacity, final double lanes, final int interval,
			final int maxTime) {
		return new TimeVariantLinkImpl(id, from, to, network, length, freespeed, capacity, lanes,
				new FixedIntervalTimeVariantAttribute(interval, maxTime),
				new FixedIntervalTimeVariantAttribute(interval, maxTime),
				new FixedIntervalTimeVariantAttribute(interval, maxTime));
	}


	TimeVariantLinkImpl(final Id<Link> id, final Node from, final Node to, final Network network,
			final double length, final double freespeed, final double capacity, final double lanes,
			TimeVariantAttribute variableFreespeed, TimeVariantAttribute variableFlowCapacity,
			TimeVariantAttribute variableLanes) {
		super(id, from, to, network, length, freespeed, capacity, lanes);
		this.variableFreespeed = variableFreespeed;
		this.variableFlowCapacity = variableFlowCapacity;
		this.variableLanes = variableLanes;
	}


	/**
	 * Applies a new change event to the link.
	 *
	 * @param event a network change event.
	 */
	protected synchronized void applyEvent(final NetworkChangeEvent event) {
		if(this.changeEvents == null)
			this.changeEvents = new TreeMap<>();

		List<NetworkChangeEvent> atSameTime = this.changeEvents.computeIfAbsent(event.getStartTime(),
				k -> new ArrayList<>(1));

		// An attribute yields one value per distinct start time, however many events at that time change it. So an
		// attribute's counter is only incremented when this event is the first at this time to change it.
		boolean freespeedAlreadyChangedHere = hasChange(atSameTime, TimeVariantAttribute.FREESPEED_GETTER);
		boolean flowCapacityAlreadyChangedHere = hasChange(atSameTime, TimeVariantAttribute.FLOW_CAPACITY_GETTER);
		boolean lanesAlreadyChangedHere = hasChange(atSameTime, TimeVariantAttribute.LANES_GETTER);

		atSameTime.add(event);

		if (event.getFreespeedChange() != null && !freespeedAlreadyChangedHere) {
			this.variableFreespeed.incChangeEvents();
		}
		if (event.getFlowCapacityChange() != null && !flowCapacityAlreadyChangedHere) {
			this.variableFlowCapacity.incChangeEvents();
		}
		if (event.getLanesChange() != null && !lanesAlreadyChangedHere) {
			this.variableLanes.incChangeEvents();
		}
	}

	private static boolean hasChange(final List<NetworkChangeEvent> events,
			final TimeVariantAttribute.ChangeValueGetter valueGetter) {
		for (NetworkChangeEvent event : events) {
			if (valueGetter.getChangeValue(event) != null) {
				return true;
			}
		}
		return false;
	}



	/**
	 * Removes all NetworkChangeEvents so that the link's attributes will be
	 * reset to their initial values.
	 */
	synchronized void clearEvents() {
		if(this.changeEvents != null)
			this.changeEvents.clear();

		variableFreespeed.clearEvents();
		variableFlowCapacity.clearEvents();
		variableLanes.clearEvents();
	}

	/**
	 *
	 * @param time - the time in seconds.
	 * @return the freespeed at time <tt>time</tt>.
	 */
	@Override
	public double getFreespeed(final double time) {
		if (variableFreespeed.isRecalcRequired()) {
			recalcFreespeedIfRequired();
		}
		return variableFreespeed.getValue(time);
	}

	@Override
	public void setFreespeed(double freespeed) {
		super.setFreespeed(freespeed);
		this.recalcFreespeed();
	}

	// ---
	// The standard LinkImpl memorizes the raw capacity, and computes the capacity_per_sec when demanded.
	// The TimeVariantLinkImpl memorizes the capacity_per_sec, and computes the raw capacity when demanded.
	// The reason presumably is that the setters are so, and you don't want to return slightly changed numbers
	// because of rounding errors.  

	/**
	 * @param time - the time in seconds.
	 * @return the flow capacity at time <tt>time</tt>.
	 */
	@Override
	public double getFlowCapacityPerSec(final double time) {
		if (variableFlowCapacity.isRecalcRequired()) {
			recalcFlowCapacityIfRequired();
		}
		return variableFlowCapacity.getValue(time);
	}

	@Override
	public final void setCapacity(double capacityPerNetworkCapcityPeriod){
		super.setCapacity(capacityPerNetworkCapcityPeriod);
		this.recalcFlowCapacity();
	}


	/**
	 * This method returns the capacity as set in the xml defining the network. Be aware
	 * that this capacity is not normalized in time, it depends on the period set
	 * in the network file (the capperiod attribute).
	 * @param time - the current time
	 * @return the capacity per network's capperiod timestep
	 */
	@Override
	public double getCapacity(final double time) {
		return getFlowCapacityPerSec(time) * getCapacityPeriod();
	}

	private synchronized void recalcFlowCapacityIfRequired() {
		// checked again under the lock: another thread may have recalculated in the meantime
		if (variableFlowCapacity.isRecalcRequired()) {
			recalcFlowCapacity();
		}
	}

	private synchronized void recalcFlowCapacity() {
		double baseFlowCapacityPerSec = this.getCapacity() / getCapacityPeriod();
		variableFlowCapacity.recalc(changeEvents, TimeVariantAttribute.FLOW_CAPACITY_GETTER, baseFlowCapacityPerSec);
	}

	// ---

	/**
	 * @param time - the time in seconds.
	 * @return the number of lanes at time <tt>time</tt>.
	 */
	/*
	 * Under what circumstances do we have lanes that are not integers? joh
	 * 10may2008
	 * in the case of pedestrian simulation. We use the information of the double lanes to
	 * encode the (min) width of the link to calculate the flow capacity - [GL] 13may08
	 */
	@Override
	public double getNumberOfLanes(final double time) {
		if (variableLanes.isRecalcRequired()) {
			recalcLanesIfRequired();
		}
		return variableLanes.getValue(time);
	}

	@Override
	public void setNumberOfLanes(double lanes) {
		super.setNumberOfLanes(lanes);
		this.recalcLanes();
	}


	private synchronized void recalcFreespeedIfRequired() {
		if (variableFreespeed.isRecalcRequired()) {
			recalcFreespeed();
		}
	}

	private synchronized void recalcFreespeed() {
		variableFreespeed.recalc(changeEvents, TimeVariantAttribute.FREESPEED_GETTER, this.getFreespeed() );
	}

	private synchronized void recalcLanesIfRequired() {
		if (variableLanes.isRecalcRequired()) {
			recalcLanes();
		}
	}

	private synchronized void recalcLanes() {
		variableLanes.recalc(changeEvents, TimeVariantAttribute.LANES_GETTER, this.getNumberOfLanes() );
	}
}

