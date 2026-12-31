package org.matsim.contrib.ev.strategic.v2g;

import java.util.Set;
import java.util.stream.Collectors;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;

public final class V2GMembership {
    private final Set<Id<Person>> persons;
    private final Set<Id<Charger>> chargers;

    public V2GMembership(String operatorId, Population population, ChargingInfrastructureSpecification infrastructure) {
        persons = population.getPersons().values().stream()
                .filter(p -> operatorId.equals(V2GAttributes.getOperator(p)))
                .map(Person::getId).collect(Collectors.toUnmodifiableSet());
        chargers = infrastructure.getChargerSpecifications().values().stream()
                .filter(c -> operatorId.equals(V2GAttributes.getOperator(c)))
                .map(ChargerSpecification::getId).collect(Collectors.toUnmodifiableSet());
    }

    public boolean contains(Id<Person> person, Id<Charger> charger) {
        return persons.contains(person) && chargers.contains(charger);
    }
}
