package org.matsim.contrib.ev.strategic.tariff.config_based;

import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdSet;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.base.ParameterBasedChargingTariff;

import com.google.common.collect.Sets;

/**
 * This is the base tariff that is defined in the configuration.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class ConfigBasedChargingTariff extends ParameterBasedChargingTariff {
	static public final String CHARGER_ATTRIBUTE = "sevc:tariffs";

	private final Id<ChargingTariff> id;

	private final IdSet<Charger> matchingChargers;
	private final IdSet<Person> matchingPersons;

	// TODO: Populize these lists!

	public ConfigBasedChargingTariff(ConfigBasedChargingTariffParameters parameters, ChargingInfrastructureSpecification infrastructure, Population population) {
		super(parameters);

		// create an id based on tariff name
		this.id = Id.create(parameters.getTariffName(), ChargingTariff.class);

		// initialize lookups
		this.matchingChargers = initializeChargers(parameters.getTariffName(), infrastructure);
		this.matchingPersons = initializePersons(parameters.getSubscriptions(), population);
	}

	private IdSet<Charger> initializeChargers(String name, ChargingInfrastructureSpecification infrastructure) {
		IdSet<Charger> chargers = new IdSet<>(Charger.class);

		for (ChargerSpecification charger : infrastructure.getChargerSpecifications().values()) {
			for (String tariff : getTariffs(charger)) {
				if (tariff.equals(name)) {
					chargers.add(charger.getId());
				}
			}
		}

		return chargers;
	}

	private IdSet<Person> initializePersons(Set<String> subscriptions, Population population) {
		if (subscriptions.size() == 0) {
			return null; // no restriction
		}

		IdSet<Person> persons = new IdSet<>(Person.class);

		for (Person person : population.getPersons().values()) {
			if (Sets.intersection(subscriptions, StrategicChargingUtils.getSubscriptions(person)).size() > 0) {
				persons.add(person.getId());
			}
		}

		return persons;
	}

	@Override
	public Id<ChargingTariff> getId() {
		return id;
	}

	@Override
	public boolean checkAvailability(Id<Person> personId, Id<Charger> chargerId) {
		return matchingChargers.contains(chargerId) && (matchingPersons == null || matchingPersons.contains(personId));
	}

	/**
	 * Adds a tariff to a charger.
	 */
	static public void addTariff(ChargerSpecification charger, String tariff) {
		Set<String> tariffs = StrategicChargingUtils.readList(charger, CHARGER_ATTRIBUTE);
		tariffs.add(tariff);
		StrategicChargingUtils.writeList(charger, CHARGER_ATTRIBUTE, tariffs);
	}

	/**
	 * Remove a tariff from a charger.
	 */
	static public void removeTariff(ChargerSpecification charger, String tariff) {
		Set<String> tariffs = StrategicChargingUtils.readList(charger, CHARGER_ATTRIBUTE);
		tariffs.remove(tariff);
		StrategicChargingUtils.writeList(charger, CHARGER_ATTRIBUTE, tariffs);
	}

	/**
	 * Remove a tariff from a charger.
	 */
	static public void clearTariffs(ChargerSpecification charger) {
		charger.getAttributes().removeAttribute(CHARGER_ATTRIBUTE);
	}

	/**
	 * Retrieve the list of tariffs for a charger.
	 */
	static public Set<String> getTariffs(ChargerSpecification charger) {
		return StrategicChargingUtils.readList(charger, CHARGER_ATTRIBUTE);
	}
}
