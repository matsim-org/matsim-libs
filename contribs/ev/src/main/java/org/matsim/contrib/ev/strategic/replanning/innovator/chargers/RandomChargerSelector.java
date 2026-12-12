package org.matsim.contrib.ev.strategic.replanning.innovator.chargers;

import java.util.List;
import java.util.Random;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.strategic.replanning.innovator.ChargerWithTariff;
import org.matsim.contrib.ev.strategic.replanning.innovator.InnovationHelper;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder.ActivityBasedCandidate;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder.LegBasedCandidate;

public class RandomChargerSelector implements ChargerSelector {
    static public final String NAME = "Random";

    private final Person person;
    private final Random random;
    private final ChargingTariffRegistry tariffRegistry;

    private RandomChargerSelector(Person person, Random random, ChargingTariffRegistry tariffRegistry) {
        this.person = person;
        this.random = random;
        this.tariffRegistry = tariffRegistry;
    }

    @Override
    public ChargerWithTariff select(ActivityBasedCandidate slot, List<ChargerSpecification> chargers) {
        ChargerSpecification charger = chargers.get(random.nextInt(chargers.size()));

        List<ChargingTariff> tariffs = tariffRegistry.getAvailableTariffs(person.getId(), charger.getId());
        ChargingTariff tariff = tariffs.get(random.nextInt(tariffs.size()));

        return new ChargerWithTariff(charger, tariff);
    }

    @Override
    public ChargerWithTariff select(LegBasedCandidate slot, double duration, List<ChargerSpecification> chargers) {
        ChargerSpecification charger = chargers.get(random.nextInt(chargers.size()));

        List<ChargingTariff> tariffs = tariffRegistry.getAvailableTariffs(person.getId(), charger.getId());
        ChargingTariff tariff = tariffs.get(random.nextInt(tariffs.size()));

        return new ChargerWithTariff(charger, tariff);
    }

    static public class Factory implements ChargerSelector.Factory {
        private final ChargingTariffRegistry tariffRegistry;

        public Factory(ChargingTariffRegistry tariffRegistry) {
            this.tariffRegistry = tariffRegistry;
        }

        @Override
        public ChargerSelector create(Person person, Plan plan, Random random, InnovationHelper innovationHelper) {
            return new RandomChargerSelector(person, random, tariffRegistry);
        }
    }
}
