package org.matsim.contrib.ev.strategic.replanning.innovator;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.core.population.PopulationUtils;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.power.DefaultPowerStrategy;
import org.matsim.contrib.ev.strategic.power.MyopicSmartPowerStrategy;
import org.matsim.contrib.ev.strategic.power.PowerStrategy;

class DefaultPowerStrategySelectorTest {
    @Test
    void absentAndExplicitDefaultSelectConventionalStrategy() {
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        var fallback = new DefaultPowerStrategy();
        var selector = new DefaultPowerStrategySelector(Map.of(), fallback);
        assertSame(fallback, selector.choosePowerStrategy(person, new ChargingPlan(), new Random(0)));
        StrategicChargingUtils.setPowerStrategy(person, DefaultPowerStrategy.NAME);
        assertEquals(DefaultPowerStrategy.NAME, StrategicChargingUtils.getPowerStrategy(person));
        assertSame(fallback, selector.choosePowerStrategy(person, new ChargingPlan(), new Random(0)));
    }

    @Test
    void registeredPreferenceSelectsThatStrategy() {
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        PowerStrategy myopic = new MyopicSmartPowerStrategy(60.0, null);
        var selector = new DefaultPowerStrategySelector(Map.of(MyopicSmartPowerStrategy.NAME, myopic), new DefaultPowerStrategy());
        StrategicChargingUtils.setPowerStrategy(person, MyopicSmartPowerStrategy.NAME);
        assertEquals(MyopicSmartPowerStrategy.NAME, StrategicChargingUtils.getPowerStrategy(person));
        assertSame(myopic, selector.choosePowerStrategy(person, new ChargingPlan(), new Random(0)));
    }

    @Test
    void unknownPreferenceFailsWithPersonAndStrategyInMessage() {
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        var selector = new DefaultPowerStrategySelector(Map.of(), new DefaultPowerStrategy());
        StrategicChargingUtils.setPowerStrategy(person, "unknown");
        var exception = assertThrows(IllegalStateException.class,
                () -> selector.choosePowerStrategy(person, new ChargingPlan(), new Random(0)));
        assertTrue(exception.getMessage().contains("person"));
        assertTrue(exception.getMessage().contains("unknown"));
    }
}
