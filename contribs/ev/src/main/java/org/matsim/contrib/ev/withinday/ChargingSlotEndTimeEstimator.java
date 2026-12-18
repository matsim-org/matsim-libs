package org.matsim.contrib.ev.withinday;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.qsim.agents.WithinDayAgentUtils;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.utils.timing.TimeTracker;

import com.google.common.base.Preconditions;

/** Estimates live departures without imposing a customer's planning horizon. */
final class ChargingSlotEndTimeEstimator {
    private final TimeInterpretation timeInterpretation;

    ChargingSlotEndTimeEstimator(TimeInterpretation timeInterpretation) {
        this.timeInterpretation = timeInterpretation;
    }

    OptionalTime estimate(double now, MobsimAgent agent, ChargingSlot slot) {
        if (slot.isLegBased()) {
            PlanElement element = WithinDayAgentUtils.getCurrentPlanElement(agent);
            Preconditions.checkState(element instanceof Activity);
            Activity activity = (Activity) element;
            return OptionalTime.defined(EnrouteChargingEndTime.estimate(now, activity.getType(),
                    agent.getActivityEndTime(), slot.getDuration(), agent.getId().toString()));
        }

        return estimate(now, WithinDayAgentUtils.getModifiablePlan(agent), slot);
    }

    OptionalTime estimate(double now, Plan plan, ChargingSlot slot) {
        TimeTracker tracker = new TimeTracker(timeInterpretation);
        // The activity may already be underway at the first executable charging tick.
        tracker.setTime(slot.getStartActivity().getStartTime().orElse(now));
        boolean tracking = false;
        for (PlanElement element : plan.getPlanElements()) {
            if (element == slot.getStartActivity()) {
                tracking = true;
            }
            if (tracking) {
                tracker.addElement(element);
            }
            if (element == slot.getEndActivity()) {
                Preconditions.checkState(tracking);
                return tracker.getTime();
            }
        }
        throw new IllegalStateException("Couldn't find the activities indicated in the charging slot for " + plan.getPerson().getId());
    }
}
