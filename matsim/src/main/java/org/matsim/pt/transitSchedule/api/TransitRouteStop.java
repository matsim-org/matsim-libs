/* *********************************************************************** *
 * project: org.matsim.*
 * TransitRouteStop.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2009 by the members listed in the COPYING,        *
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

package org.matsim.pt.transitSchedule.api;

import org.matsim.core.utils.misc.OptionalTime;

/**
 * Describes the stop within a route of a transit line. Specifies also at
 * what time a headway is expected at the stop as offset from the route start.
 *
 * @author mrieser
 */
public interface TransitRouteStop {

	public abstract TransitStopFacility getStopFacility();

	public abstract void setStopFacility(final TransitStopFacility stopFacility);

	public abstract OptionalTime getDepartureOffset();

	public abstract OptionalTime getArrivalOffset();

	/** @return <code>true</code> if agents are allowed to board the transit vehicle at this route stop. */
	boolean isAllowBoarding();

	void setAllowBoarding(boolean allowBoarding);

	/** @return <code>true</code> if agents are allowed to exit the transit vehicle at this route stop. */
	boolean isAllowAlighting();

	void setAllowAlighting(boolean allowAlighting);

	/**
	 * Specifies if a driver should wait until the specified departure time
	 * has come before departing, especially if the driver is too early at
	 * the stop. Requires that a departure offset is set for this stop.
	 *
	 * @param awaitDepartureTime <code>true</code> if the driver should wait if too early
	 * @see #getDepartureOffset()
	 */
	public abstract void setAwaitDepartureTime(final boolean awaitDepartureTime);

	/**
	 * Returns whether a driver should wait until the specified departure
	 * time has come before departing, especially if the driver is too
	 * early at the stop. Can only be interpreted if a departure offset
	 * is set for this stop.
	 *
	 * @return <code>true</code> if drivers should wait until the departure
	 * time has passed before departing, <code>false</code> otherwise.
	 * @see #getDepartureOffset()
	 */
	public abstract boolean isAwaitDepartureTime();

	/**
	 * Returns the minimum stop duration in seconds. If not specified, it defaults to zero.
	 * This is the minimum time a transit vehicle must wait at this stop.
	 *
	 * @return the minimum stop duration in seconds
	 */
	double getMinimumStopDuration();

	/**
	 * Sets the minimum stop duration in seconds.
	 *
	 * @param minimumStopDuration the minimum stop duration in seconds
	 */
	void setMinimumStopDuration(double minimumStopDuration);

	/**
	 * Returns whether this is a request stop: a stop that is only served if a passenger has requested it, e.g. by
	 * booking in advance or by notifying the driver. This corresponds to GTFS <code>pickup_type</code> /
	 * <code>drop_off_type</code> 2 ("must phone agency to arrange") and 3 ("must coordinate with driver to arrange").
	 * Whether boarding and alighting are possible at all is still defined by {@link #isAllowBoarding()} and
	 * {@link #isAllowAlighting()}.
	 * <p>
	 * The MATSim transit simulation does not evaluate this flag yet and serves request stops like regular stops.
	 * Demand-responsive services that follow a schedule (e.g. flexible line services built on DRT) can use it to
	 * decide which stops a vehicle only serves on demand. Defaults to <code>false</code>.
	 *
	 * @return <code>true</code> if the stop is only served on request
	 */
	boolean isRequestStop();

	void setRequestStop(boolean requestStop);

	/**
	 * Returns the earliest time, as offset from the route's departure time, at which a vehicle may depart from this
	 * stop. If defined, it should not be later than the departure offset. Together with the departure offset it forms a
	 * time window for the departure, e.g. to hold a connection or to keep the headway, while the departure offset
	 * remains the published (latest) departure time.
	 * <p>
	 * The MATSim transit simulation does not evaluate this value yet; there, {@link #isAwaitDepartureTime()} keeps its
	 * meaning. Undefined by default.
	 *
	 * @return the earliest departure offset in seconds, or undefined
	 */
	OptionalTime getEarliestDepartureOffset();

	interface Builder<B extends Builder<B>> {
		Builder<B> stop(TransitStopFacility val);

		Builder<B> departureOffset(double val);

		Builder<B> arrivalOffset(double val);

		Builder<B> awaitDepartureTime(boolean val);

		Builder<B> allowBoarding(boolean val);

		Builder<B> allowAlighting(boolean val);

		Builder<B> minimumStopDuration(double val);

		Builder<B> requestStop(boolean val);

		Builder<B> earliestDepartureOffset(double val);

		TransitRouteStop build();
	}
}
