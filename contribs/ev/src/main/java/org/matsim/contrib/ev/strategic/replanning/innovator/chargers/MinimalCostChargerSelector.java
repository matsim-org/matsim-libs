package org.matsim.contrib.ev.strategic.replanning.innovator.chargers;

import java.util.List;
import java.util.Random;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.strategic.replanning.innovator.ChargerWithTariff;
import org.matsim.contrib.ev.strategic.replanning.innovator.InnovationHelper;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder.ActivityBasedCandidate;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder.LegBasedCandidate;

public class MinimalCostChargerSelector implements ChargerSelector {
    static public final String NAME = "MinimalCost";

    private final Person person;
    private final InnovationHelper innovationHelper;
    private final EnergyHelper energyHelper;
    private final ChargingTariffRegistry tariffRegistry;

    public MinimalCostChargerSelector(Person person, InnovationHelper innovationHelper, EnergyHelper energyHelper,
            ChargingTariffRegistry tariffRegistry) {
        this.person = person;
        this.innovationHelper = innovationHelper;
        this.energyHelper = energyHelper;
        this.tariffRegistry = tariffRegistry;
    }

    @Override
    public ChargerWithTariff select(ActivityBasedCandidate slot, List<ChargerSpecification> chargers) {
        double startTime = innovationHelper.startTime(slot);
        double duration = innovationHelper.duration(slot);

        double bestObjective = Double.POSITIVE_INFINITY;
        ChargerWithTariff best = null;

        for (ChargerSpecification charger : chargers) {
            double chargedEnergy_J = energyHelper.charge(slot, charger);

            for (ChargingTariff tariff : tariffRegistry.getAvailableTariffs(person.getId(), charger.getId())) {
                double cost = tariff.calculateChargingCost(person.getId(), charger.getId(), startTime,
                        startTime + duration, TimeSequence.of(chargedEnergy_J / duration));

                if (best == null || cost < bestObjective) {
                    bestObjective = cost;
                    best = new ChargerWithTariff(charger, tariff);
                }
            }
        }

        return best;
    }

    @Override
    public ChargerWithTariff select(LegBasedCandidate slot, double duration, List<ChargerSpecification> chargers) {
        double startTime = innovationHelper.startTime(slot);
        double endTime = innovationHelper.endTime(slot);
        double referenceTime = 0.5 * (startTime + endTime);

        double bestObjective = Double.POSITIVE_INFINITY;
        ChargerWithTariff best = null;

        for (ChargerSpecification charger : chargers) {
            double chargedEnergy_J = energyHelper.charge(slot, duration, charger);

            for (ChargingTariff tariff : tariffRegistry.getAvailableTariffs(person.getId(), charger.getId())) {
                double cost = tariff.calculateChargingCost(person.getId(), charger.getId(), referenceTime,
                        referenceTime + duration, TimeSequence.of(chargedEnergy_J / duration));

                if (best == null || cost < bestObjective) {
                    bestObjective = cost;
                    best = new ChargerWithTariff(charger, tariff);
                }
            }
        }

        return best;
    }

    static public class Factory implements ChargerSelector.Factory {
        private final EnergyHelper.Factory energyFactory;
        private final ChargingTariffRegistry tariffRegistry;

        public Factory(EnergyHelper.Factory energyFactory, ChargingTariffRegistry tariffRegistry) {
            this.energyFactory = energyFactory;
            this.tariffRegistry = tariffRegistry;
        }

        @Override
        public ChargerSelector create(Person person, Plan plan, Random random, InnovationHelper innovationHelper) {
            return new MinimalCostChargerSelector(person, innovationHelper, energyFactory.build(plan, innovationHelper),
                    tariffRegistry);
        }
    }
}
