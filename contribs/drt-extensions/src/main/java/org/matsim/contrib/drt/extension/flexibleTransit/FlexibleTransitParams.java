/* *********************************************************************** *
 * project: org.matsim.*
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

package org.matsim.contrib.drt.extension.flexibleTransit;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.contrib.common.util.ReflectiveConfigGroupWithConfigurableParameterSets;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.core.config.Config;

import java.util.Objects;

/**
 * Turns a drt mode into a flexible transit service: its vehicles run the lines of {@link #getLineScheduleFile()} and serve
 * requests along them. The presence of this parameter set in a drt mode enables flexible transit for that mode; such a
 * mode serves line requests only (no mixed operation with ordinary drt).
 */
public class FlexibleTransitParams extends ReflectiveConfigGroupWithConfigurableParameterSets {

	private static final Logger log = LogManager.getLogger(FlexibleTransitParams.class);

	public static final String SET_NAME = "flexibleTransit";

	/**
	 * Seconds before its departure at which a line service (chain) is scheduled on a vehicle. A chain whose departure is already
	 * closer at the first simulation step is scheduled at that step. Requests can only be made to line services that are already
	 * scheduled.
	 */
	public static final double DEFAULT_LINE_SERVICE_LEAD_TIME = 1800;

	/** Where passengers may board and alight, from a fixed line to a flexible one. */
	public enum StopFlexibility {
		/** Only at the mandatory stops of the line; a request joins an existing stop task there. */
		none,
		/**
		 * At any stop of the line schedule; at a mandatory stop only without detour. A stop on no segment may be used anywhere
		 * along the line.
		 */
		stopNetwork,
		/** At the mandatory stops and at the on-demand stops of a segment, within that segment; other stops are refused. */
		segments
	}

	@Parameter
	@Comment("Transit schedule with the lines the vehicles of this mode run. Required. Keep it separate from the transit"
		+ " schedule of the scenario (transit.transitScheduleFile), otherwise the pt simulation runs these lines as well.")
	private String lineScheduleFile;

	@Parameter
	@Comment("Where passengers may board and alight. Required. none: only at the mandatory stops of the line."
		+ " stopNetwork: at any stop of the line schedule, at a mandatory stop only without detour; stops on no segment anywhere"
		+ " along the line. segments: only at mandatory stops and at the on-demand stops of a segment, within that segment.")
	private StopFlexibility stopFlexibility;

	@Parameter
	@Comment("Seconds before its departure at which a line service is scheduled onto a vehicle.")
	private double lineServiceLeadTime = DEFAULT_LINE_SERVICE_LEAD_TIME;

	@Parameter
	@Comment("If true, an insertion whose pickup is later than the latest start time of the request is infeasible."
		+ " Transitional: to be replaced by the drt optimization constraints.")
	private boolean enforceMaxWait = true;

	@Parameter
	@Comment("If true, the maximum travel time (maxTravelTimeAlpha, maxTravelTimeBeta) and the maximum ride duration (maxDetour...)"
		+ " of the drt optimization constraints bound the insertion as in drt, at mandatory and on-demand stops alike and for new"
		+ " requests. If false (default), both are ignored: they refer to the direct car route, while a line takes detours by"
		+ " design; the schedule bounds the ride instead. The drt route keeps the maximum travel time as its travel time"
		+ " estimate either way, so it should stay a plausible value.")
	private boolean limitTravelTime = false;

	@Parameter
	@Comment("Capacity a vehicle needs to run a line service, in the load format of the mode (e.g. \"1\" or \"passengers=1\")."
		+ " Optional; without it, any vehicle may run a line service.")
	private String requiredCapacity;

	public FlexibleTransitParams() {
		super(SET_NAME);
	}

	@Override
	protected void checkConsistency(Config config) {
		super.checkConsistency(config);
		if (lineScheduleFile == null || lineScheduleFile.isBlank()) {
			throw new IllegalArgumentException(SET_NAME + ": lineScheduleFile is required");
		}
		if (stopFlexibility == null) {
			throw new IllegalArgumentException(SET_NAME + ": stopFlexibility is required");
		}
		if (lineServiceLeadTime < 0) {
			throw new IllegalArgumentException(SET_NAME + ": lineServiceLeadTime must not be negative, is " + lineServiceLeadTime);
		}
		if (config.transit().isUseTransit() && Objects.equals(lineScheduleFile, config.transit().getTransitScheduleFile())) {
			log.warn("{}: lineScheduleFile is the transit schedule of the scenario; the pt simulation will run these lines as well", SET_NAME);
		}
	}

	public String getLineScheduleFile() {
		return lineScheduleFile;
	}

	public FlexibleTransitParams setLineScheduleFile(String lineScheduleFile) {
		this.lineScheduleFile = lineScheduleFile;
		return this;
	}

	public StopFlexibility getStopFlexibility() {
		return stopFlexibility;
	}

	public FlexibleTransitParams setStopFlexibility(StopFlexibility stopFlexibility) {
		this.stopFlexibility = stopFlexibility;
		return this;
	}

	public double getLineServiceLeadTime() {
		return lineServiceLeadTime;
	}

	public FlexibleTransitParams setLineServiceLeadTime(double lineServiceLeadTime) {
		this.lineServiceLeadTime = lineServiceLeadTime;
		return this;
	}

	public boolean isEnforceMaxWait() {
		return enforceMaxWait;
	}

	public FlexibleTransitParams setEnforceMaxWait(boolean enforceMaxWait) {
		this.enforceMaxWait = enforceMaxWait;
		return this;
	}

	public boolean isLimitTravelTime() {
		return limitTravelTime;
	}

	public FlexibleTransitParams setLimitTravelTime(boolean limitTravelTime) {
		this.limitTravelTime = limitTravelTime;
		return this;
	}

	public String getRequiredCapacity() {
		return requiredCapacity;
	}

	/** The required capacity read with the load type of the mode; the empty load if none is set. */
	public DvrpLoad getRequiredCapacity(DvrpLoadType loadType) {
		return requiredCapacity == null || requiredCapacity.isBlank() ? loadType.getEmptyLoad()
			: loadType.deserialize(requiredCapacity);
	}

	public FlexibleTransitParams setRequiredCapacity(String requiredCapacity) {
		this.requiredCapacity = requiredCapacity;
		return this;
	}
}
