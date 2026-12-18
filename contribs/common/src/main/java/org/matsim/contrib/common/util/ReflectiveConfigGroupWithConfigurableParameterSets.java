/*
 * *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2020 by the members listed in the COPYING,        *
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
 * *********************************************************************** *
 */

package org.matsim.contrib.common.util;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ReflectiveConfigGroup;

import com.google.common.base.Preconditions;
import com.google.common.base.Verify;

/**
 * Provides additional functionality for handling parameter sets according to definitions.
 * <p>
 * Handles one-of-many cases where a parameter set has different implementation classes (e.g.
 * taxi/drt config groups contain exactly one optimiser-specific parameter set, but that set can be a subclass of a
 * common parent class)
 *
 * @author Michal Maciejewski (michalm)
 */
public abstract class ReflectiveConfigGroupWithConfigurableParameterSets extends ReflectiveConfigGroup {
	private static class Definition<T extends ConfigGroup> {
		private final Supplier<T> creator;
		private final Supplier<ConfigGroup> getter;
		private final Consumer<ConfigGroup> setter;

		public Definition(Supplier<T> creator, Supplier<ConfigGroup> getter, Consumer<ConfigGroup> setter) {
			this.creator = creator;
			this.getter = getter;
			this.setter = setter;
		}
	}

	private final Map<String, Definition<? extends ConfigGroup>> singleDefinitions = new HashMap<>();
	private final Map<String, Supplier<? extends ConfigGroup>> multiDefinitions = new HashMap<>();

	public ReflectiveConfigGroupWithConfigurableParameterSets(String name) {
		super(name);
	}

	protected <T extends ConfigGroup> void addDefinition(String type, Supplier<T> creator, Supplier<ConfigGroup> getter,
			Consumer<ConfigGroup> setter) {
		Preconditions.checkState(!singleDefinitions.containsKey(type), "Parameter set type '%s' already defined as single", type);
		Preconditions.checkState(!multiDefinitions.containsKey(type), "Parameter set type '%s' already defined as multi", type);
		singleDefinitions.put(type, new Definition<>(creator, getter, setter));
	}

	protected <T extends ConfigGroup> void addMultiDefinition(String type, Supplier<T> creator) {
		Preconditions.checkState(!singleDefinitions.containsKey(type), "Parameter set type '%s' already defined as single", type);
		Preconditions.checkState(!multiDefinitions.containsKey(type), "Parameter set type '%s' already defined as multi", type);
		multiDefinitions.put(type, creator);
	}

	@Override
	public final ConfigGroup createParameterSet( String type ) {
		Supplier<? extends  ConfigGroup> creator = null;

		if (singleDefinitions.containsKey(type)) {
			creator = singleDefinitions.get(type).creator;
		} else if (multiDefinitions.containsKey(type)) {
			creator = multiDefinitions.get(type);
		}

		Preconditions.checkNotNull(creator, "Unsupported parameter set type (%s)", type);

		ConfigGroup params = Preconditions.checkNotNull(creator.get());
		Verify.verify(params.getName().equals(type), "The created parameter set has type (%s) instead of (%s)",
				params.getName(), type);
		return params;
	}

	@Override
	public final void addParameterSet( ConfigGroup set ) {
		testForLocked() ;

		if (multiDefinitions.containsKey(set.getName())) {
			super.addParameterSet(set);
			return;
		}

		Definition<?> definition = definition(set.getName());
		ConfigGroup existingParams = definition.getter.get();
		if (existingParams != null) {
			throw new IllegalStateException(
					String.format("Remove the existing parameter set of type (%s) before adding a new one of type (%s)",
							existingParams.getName(), set.getName()));
		}

		definition.setter.accept(set);
		super.addParameterSet(set);
	}

	@Override
	public final boolean removeParameterSet( ConfigGroup set ) {
		if (multiDefinitions.containsKey(set.getName())) {
			return super.removeParameterSet(set);
		}

		Definition<?> definition = definition(set.getName());
		ConfigGroup existingParams = definition.getter.get();
		if (existingParams == null || !existingParams.equals(set)) {
			return false;
		}

		definition.setter.accept(null);
		Verify.verify(super.removeParameterSet(set));
		return true;
	}

	private Definition<?> definition(String type) {
		return Preconditions.checkNotNull(singleDefinitions.get(type), "Unsupported parameter set type (%s)", type);
	}
}
