package org.matsim.contrib.ev.strategic.replanning.innovator;

import java.util.Map;
import java.util.Random;

import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.power.DefaultPowerStrategy;
import org.matsim.contrib.ev.strategic.power.PowerStrategy;

public class DefaultPowerStrategySelector implements RandomChargingPlanInnovator.PowerStrategySelector {
    static public final String PERSON_ATTRIBUTE = "sevc:powerStrategy";

    private final Map<String, PowerStrategy> strategies;
    private final PowerStrategy defaultStrategy;

    public DefaultPowerStrategySelector(Map<String, PowerStrategy> strategies, PowerStrategy defaultStrategy) {
        this.strategies = strategies;
        this.defaultStrategy = defaultStrategy;
    }

    @Override
    public PowerStrategy choosePowerStrategy(Person person, ChargingPlan chargingPlan, Random random) {
        String selectedStrategy = getPowerStrategy(person);

        if (selectedStrategy == null || DefaultPowerStrategy.NAME.equals(selectedStrategy)) {
            return defaultStrategy;
        }

        PowerStrategy powerStrategy = strategies.get(selectedStrategy);

        if (powerStrategy == null) {
            throw new IllegalStateException("Unknown power strategy " + selectedStrategy + " selected for person " + person.getId());
        }

        return powerStrategy;
    }

    static public void setPowerStrategy(Person person, String strategy) {
        person.getAttributes().putAttribute(PERSON_ATTRIBUTE, strategy);
    }

    static public String getPowerStrategy(Person person) {
        return (String) person.getAttributes().getAttribute(PERSON_ATTRIBUTE);
    }
}
