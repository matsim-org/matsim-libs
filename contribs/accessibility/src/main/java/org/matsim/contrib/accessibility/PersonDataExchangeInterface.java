package org.matsim.contrib.accessibility;

import org.matsim.api.core.v01.population.Person;

/**
 * Receives the accessibility per person, time of day and mode. Used when {@link AccessibilityConfigGroup#isPersonBased()} is true,
 * which requires {@link AccessibilityConfigGroup.AreaOfAccesssibilityComputation#fromPopulation}: the accessibility of a person is
 * the one computed at their home location.
 */
public interface PersonDataExchangeInterface extends DataExchangeInterface {

	void setPersonAccessibilities(Person person, Double timeOfDay, String mode, double accessibility);

}
