package org.matsim.contrib.ev.withinday.utils;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import jakarta.annotation.Nullable;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructure;
import org.matsim.contrib.ev.withinday.ChargingAlternative;
import org.matsim.contrib.ev.withinday.ChargingAlternativeProvider;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.DefaultChargingAlternative;

import java.util.List;

@Singleton
public class SwitchEnrouteChargerAlternativeProvider implements ChargingAlternativeProvider {
	@Inject
	ChargingInfrastructure infrastructure;

	@SuppressWarnings("null")
	@Override
	@Nullable
	public ChargingAlternative findEnrouteAlternative(double now, Person person, Plan plan,
	                                                  ElectricVehicle vehicle, @Nullable ChargingSlot initialSlot) {
		for (Charger charger : infrastructure.getChargers().values()) {
			if (charger != initialSlot.getCharger()) {
				return new DefaultChargingAlternative(charger.getId(), initialSlot.getDuration());
			}
		}

		return null;
	}

	@Override
	@Nullable
	public ChargingAlternative findAlternative(double now, Person person, Plan plan, ElectricVehicle vehicle,
	                                           ChargingSlot slot, List<ChargingAlternative> trace) {
		return null;
	}
}
