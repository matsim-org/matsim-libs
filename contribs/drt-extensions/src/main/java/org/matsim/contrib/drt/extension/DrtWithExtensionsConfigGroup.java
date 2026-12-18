/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2022 by the members listed in the COPYING,        *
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

package org.matsim.contrib.drt.extension;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.contrib.drt.extension.companions.DrtCompanionParams;
import org.matsim.contrib.drt.extension.flexibleTransit.FlexibleTransitParams;
import org.matsim.contrib.drt.extension.insertion.spatialFilter.DrtSpatialRequestFleetFilterParams;
import org.matsim.contrib.drt.extension.operations.DrtOperationsParams;
import org.matsim.contrib.drt.extension.preemptive_rejection.PreemptiveRejectionParams;
import org.matsim.contrib.drt.extension.services.services.params.DrtServicesParams;
import org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsSet;
import org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsSetImpl;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.core.config.Config;

import jakarta.annotation.Nullable;

/**
 * @author Steffen Axer
 * <p>
 * This class summarizes all optional drt parametersets and should be used while creating MultiModeDrtConfigGroup instances
 */
public class DrtWithExtensionsConfigGroup extends DrtConfigGroup {

	private static final Logger log = LogManager.getLogger(DrtWithExtensionsConfigGroup.class);

	@Nullable
	private DrtCompanionParams drtCompanionParams;

	@Nullable
	private DrtOperationsParams drtOperationsParams;

	@Nullable
	private DrtServicesParams drtServicesParams;

	@Nullable
	private DrtSpatialRequestFleetFilterParams drtSpatialRequestFleetFilterParams;

	@Nullable
	private PreemptiveRejectionParams preemptiveRejectionParams;

	@Nullable
	private FlexibleTransitParams flexibleTransitParams;

	public DrtWithExtensionsConfigGroup() {
		this(DrtOptimizationConstraintsSetImpl::new);
	}

	public DrtWithExtensionsConfigGroup(Supplier<DrtOptimizationConstraintsSet> drtOptimizationConstraintsSetSupplier) {
		super(drtOptimizationConstraintsSetSupplier);
		// Optional
		addDefinition(DrtCompanionParams.SET_NAME, DrtCompanionParams::new, () -> drtCompanionParams,
			params -> drtCompanionParams = (DrtCompanionParams) params);

		// Optional
		addDefinition(DrtOperationsParams.SET_NAME, DrtOperationsParams::new, () -> drtOperationsParams,
			params -> drtOperationsParams = (DrtOperationsParams) params);

		// Optional
		addDefinition(DrtServicesParams.SET_TYPE, DrtServicesParams::new, () -> drtServicesParams,
			params -> drtServicesParams = (DrtServicesParams) params);

		// Optional
		addDefinition(DrtSpatialRequestFleetFilterParams.SET_NAME, DrtSpatialRequestFleetFilterParams::new, () -> drtSpatialRequestFleetFilterParams,
			params -> drtSpatialRequestFleetFilterParams = (DrtSpatialRequestFleetFilterParams) params);

		// Optional
		addDefinition(PreemptiveRejectionParams.SET_NAME, PreemptiveRejectionParams::new, 
			() -> preemptiveRejectionParams, params -> preemptiveRejectionParams = (PreemptiveRejectionParams) params);

		// Optional: makes this mode a flexible transit service
		addDefinition(FlexibleTransitParams.SET_NAME, FlexibleTransitParams::new,
			() -> flexibleTransitParams, params -> flexibleTransitParams = (FlexibleTransitParams) params);
	}

	@Override
	protected void checkConsistency(Config config) {
		// before the drt checks, so that the scheme is reported first (e.g. a missing service area of serviceAreaBased)
		if (flexibleTransitParams != null) {
			// the lines and their stops come from the transitStopFile, which only stopbased drt reads
			if (getOperationalScheme() != OperationalScheme.stopbased) {
				throw new IllegalArgumentException("drt mode " + getMode() + ": " + FlexibleTransitParams.SET_NAME
					+ " needs operationalScheme stopbased (its lines are read from transitStopFile), not " + getOperationalScheme());
			}
			if (config.transit().isUseTransit() && Objects.equals(getTransitStopFile(), config.transit().getTransitScheduleFile())) {
				log.warn("drt mode {}: transitStopFile with the flexible lines is the transit schedule of the scenario; the pt"
					+ " simulation will run these lines as well", getMode());
			}
		}
		super.checkConsistency(config);
	}

	public Optional<DrtCompanionParams> getDrtCompanionParams() {
		return Optional.ofNullable(drtCompanionParams);
	}

	public Optional<DrtOperationsParams> getDrtOperationsParams() {
		return Optional.ofNullable(drtOperationsParams);
	}

	public Optional<DrtServicesParams> getServicesParams() {
		return Optional.ofNullable(drtServicesParams);
	}

	public Optional<DrtSpatialRequestFleetFilterParams> getSpatialRequestFleetFilterParams() {
		return Optional.ofNullable(drtSpatialRequestFleetFilterParams);
	}

	public Optional<PreemptiveRejectionParams> getPreemptiveRejectionParams() {
		return Optional.ofNullable(preemptiveRejectionParams);
	}

	/** Present if this mode is a flexible transit service. */
	public Optional<FlexibleTransitParams> getFlexibleTransitParams() {
		return Optional.ofNullable(flexibleTransitParams);
	}
}
