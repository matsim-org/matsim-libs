package org.matsim.contrib.ev.withinday;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.WithinDayEvEngine;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.qsim.agents.HasModifiablePlan;
import org.matsim.core.population.PopulationUtils;

/** Synthesizes estimator lifecycle states; does not reproduce QSim event ordering. */
class EnrouteEndTimeRegressionTest {
    @Test
    void sharedEstimatorHandlesChargingLifecycleBoundaries() {
        assertEquals(4200, estimate(WithinDayEvEngine.WAIT_ACTIVITY_TYPE, 4200, 600));
        assertEquals(4200, estimate(WithinDayEvEngine.PLUG_ACTIVITY_TYPE,
                Double.POSITIVE_INFINITY, 600));
        assertEquals(3600, estimate(WithinDayEvEngine.UNPLUG_ACTIVITY_TYPE,
                Double.POSITIVE_INFINITY, 600));
        assertThrows(IllegalStateException.class, () -> estimate("home", 4200, 600));
        for (double invalid : new double[] { 0, -1, Double.NaN, Double.POSITIVE_INFINITY }) {
            assertThrows(IllegalArgumentException.class, () -> estimate(
                    WithinDayEvEngine.PLUG_ACTIVITY_TYPE, Double.POSITIVE_INFINITY, invalid));
        }
    }

    private static double estimate(String type, double end, double duration) {
        var plan = PopulationUtils.createPlan();
        var activity = PopulationUtils.createActivityFromCoord(type, new Coord(0, 0));
        plan.addActivity(activity);
        var agent = (MobsimAgent) Proxy.newProxyInstance(MobsimAgent.class.getClassLoader(),
                new Class<?>[] { MobsimAgent.class, PlanAgent.class, HasModifiablePlan.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getModifiablePlan", "getCurrentPlan" -> plan;
                    case "getCurrentPlanElement" -> activity;
                    case "getActivityEndTime" -> end;
                    case "getId" -> Id.createPersonId("minimal-reproducer");
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var slot = (ChargingSlot) Proxy.newProxyInstance(ChargingSlot.class.getClassLoader(),
                new Class<?>[] { ChargingSlot.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "isLegBased" -> true;
                    case "getDuration" -> duration;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return ChargingAgentContext.forAgent(agent, slot, null).estimateDepartureTime(3600.0).seconds();
    }
}
