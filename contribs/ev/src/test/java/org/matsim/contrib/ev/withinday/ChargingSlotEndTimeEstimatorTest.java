package org.matsim.contrib.ev.withinday;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.qsim.agents.HasModifiablePlan;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.utils.timing.TimeInterpretation;

class ChargingSlotEndTimeEstimatorTest {
    @Test
    void underwayActivityUsesItsStartAndDepartureIsReevaluated() {
        var plan = PopulationUtils.createPlan();
        var activity = PopulationUtils.createActivityFromCoord("work", new Coord(0, 0));
        activity.setStartTime(100);
        activity.setMaximumDuration(300);
        plan.addActivity(activity);
        var agent = mock(MobsimAgent.class, withSettings().extraInterfaces(HasModifiablePlan.class));
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(plan);
        var slot = mock(ChargingSlot.class);
        when(slot.getStartActivity()).thenReturn(activity);
        when(slot.getEndActivity()).thenReturn(activity);
        var context = ChargingAgentContext.forAgent(agent, slot, TimeInterpretation.create(ConfigUtils.createConfig()));
        assertSame(plan, context.getPlan());
        assertEquals(400, context.estimateDepartureTime(200).seconds());
        activity.setMaximumDuration(600);
        assertEquals(700, context.estimateDepartureTime(250).seconds());
    }

    @Test
    void undefinedDepartureIsLeftToTheCaller() {
        var plan = PopulationUtils.createPlan();
        var activity = PopulationUtils.createActivityFromCoord("home", new Coord(0, 0));
        plan.addActivity(activity);
        var agent = mock(MobsimAgent.class, withSettings().extraInterfaces(HasModifiablePlan.class));
        when(((HasModifiablePlan) agent).getModifiablePlan()).thenReturn(plan);
        var slot = mock(ChargingSlot.class);
        when(slot.getStartActivity()).thenReturn(activity);
        when(slot.getEndActivity()).thenReturn(activity);
        var context = ChargingAgentContext.forAgent(agent, slot, TimeInterpretation.create(ConfigUtils.createConfig()));
        assertFalse(context.estimateDepartureTime(200).isDefined());
    }

    @Test
    void planContextReevaluatesActivityDepartureWithoutASimulationAgent() {
        var plan = PopulationUtils.createPlan();
        var activity = PopulationUtils.createActivityFromCoord("home", new Coord(0, 0));
        activity.setStartTime(100);
        activity.setMaximumDuration(300);
        plan.addActivity(activity);
        var slot = new DefaultActivityBasedChargingSlot(activity, activity, null);
        var context = ChargingAgentContext.forPlan(plan, slot, TimeInterpretation.create(ConfigUtils.createConfig()));
        assertSame(plan, context.getPlan());
        assertEquals(400, context.estimateDepartureTime(200).seconds());
        activity.setMaximumDuration(600);
        assertEquals(700, context.estimateDepartureTime(250).seconds());
        activity.setMaximumDurationUndefined();
        assertFalse(context.estimateDepartureTime(300).isDefined());
    }

    @Test
    void planContextRejectsLegBasedSlotsAtConstruction() {
        var slot = new DefaultLegBasedChargingSlot(PopulationUtils.createLeg("car"), 300, null);
        assertThrows(IllegalArgumentException.class,
                () -> ChargingAgentContext.forPlan(PopulationUtils.createPlan(), slot,
                        TimeInterpretation.create(ConfigUtils.createConfig())));
    }
}
