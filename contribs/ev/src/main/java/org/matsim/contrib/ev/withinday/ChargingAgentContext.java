package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.qsim.agents.WithinDayAgentUtils;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.core.utils.timing.TimeInterpretation;

import com.google.common.base.Preconditions;

/** The plan and departure estimate needed by a charging policy, not a simulation agent. */
public interface ChargingAgentContext {
    Plan getPlan();

    /** Reevaluate the departure at dispatch time, without applying a planning horizon. */
    OptionalTime estimateDepartureTime(double now);

    /** Live context for activity-based or enroute charging; estimates are not cached. */
    static ChargingAgentContext forAgent(MobsimAgent agent, ChargingSlot slot, TimeInterpretation timeInterpretation) {
        var estimator = new ChargingSlotEndTimeEstimator(timeInterpretation);
        return new ChargingAgentContext() {
            @Override public Plan getPlan() { return WithinDayAgentUtils.getModifiablePlan(agent); }
            @Override public OptionalTime estimateDepartureTime(double now) {
                return estimator.estimate(now, agent, slot);
            }
        };
    }

    /**
     * Planning context for an already-connected activity-based session, for example
     * when the driver is on another partition. This is not a synchronized view of
     * a remote live agent. Leg-based slots require {@link #forAgent} instead.
     *
     * @throws IllegalArgumentException if the slot is leg-based
     */
    static ChargingAgentContext forPlan(Plan plan, ChargingSlot slot, TimeInterpretation timeInterpretation) {
        Preconditions.checkArgument(!slot.isLegBased(), "A leg-based charging slot requires live agent context");
        var estimator = new ChargingSlotEndTimeEstimator(timeInterpretation);
        return new ChargingAgentContext() {
            @Override public Plan getPlan() { return plan; }
            @Override public OptionalTime estimateDepartureTime(double now) {
                return estimator.estimate(now, plan, slot);
            }
        };
    }
}
