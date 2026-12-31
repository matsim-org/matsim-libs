package org.matsim.contrib.ev.strategic.power;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.ojalgo.optimisation.Expression;
import org.ojalgo.optimisation.ExpressionsBasedModel;
import org.ojalgo.optimisation.Optimisation.Result;
import org.ojalgo.optimisation.Variable;

import com.google.common.base.Preconditions;

public class DailyCostMinimization {
    static public Optional<Solution> run(
            int numberOfActivities,
            int numberOfTimesteps,

            List<Double> price, // price for each time step
            List<Double> gain, // energy that is added for each time step

            List<Double> consumption,

            double initialEnergy,
            double minimumEnergy,
            double maximumEnergy,
            double minimumEndEnergy,

            List<List<Integer>> membership) {
        return run(numberOfActivities, numberOfTimesteps, price, gain, consumption, initialEnergy, minimumEnergy,
                maximumEnergy, minimumEndEnergy, membership, java.util.Collections.nCopies(numberOfTimesteps, 1.0));
    }

    /** Per-timestep upper fractions represent advertised service power limits. */
    static public Optional<Solution> run(int numberOfActivities, int numberOfTimesteps,
            List<Double> price, List<Double> gain, List<Double> consumption,
            double initialEnergy, double minimumEnergy, double maximumEnergy, double minimumEndEnergy,
            List<List<Integer>> membership, List<Double> maximumFractions) {
        // verify inputs
        Preconditions.checkArgument(numberOfActivities > 0, "need at least one activity");
        Preconditions.checkArgument(numberOfTimesteps >= 0, "number of time steps cannot be negative");

        Preconditions.checkArgument(price.size() == numberOfTimesteps, "price should be given per time step");
        Preconditions.checkArgument(maximumFractions.size() == numberOfTimesteps);
        Preconditions.checkArgument(gain.size() == numberOfActivities, "energy gain should be given per activity");
        Preconditions.checkArgument(consumption.size() == numberOfActivities + 1,
                "consumption should be before each activity plus after the last one");

        Preconditions.checkArgument(initialEnergy >= 0.0);
        Preconditions.checkArgument(maximumEnergy >= minimumEnergy);

        Preconditions.checkArgument(membership.size() == numberOfActivities, "need one membership list per activity");

        for (int activityIndex = 0; activityIndex < numberOfActivities; activityIndex++) {
            for (int timestep : membership.get(activityIndex)) {
                Preconditions.checkArgument(timestep >= 0 && timestep < numberOfTimesteps,
                        "a time step is out of bounds for activity " + activityIndex);
            }
        }

        // initialize the model
        ExpressionsBasedModel model = new ExpressionsBasedModel();

        // Each decision is a fraction of the full-power energy gain and cost.
        List<Variable> active = new ArrayList<>(numberOfTimesteps);
        for (int t = 0; t < numberOfTimesteps; t++) {
            double upper = maximumFractions.get(t);
            Preconditions.checkArgument(Double.isFinite(upper) && upper >= 0.0 && upper <= 1.0);
            active.add(model.addVariable().lower(0.0).upper(upper));
        }

        // initialize the added energy and state variables
        List<Variable> added = new ArrayList<>(numberOfActivities);
        List<Variable> state = new ArrayList<>(numberOfActivities);
        for (int k = 0; k < numberOfActivities; k++) {
            added.add(model.addVariable());
            state.add(model.addVariable());
        }

        Variable finalState = model.addVariable();

        // added energy calculation
        for (int k = 0; k < numberOfActivities; k++) {
            Expression balance = model.addExpression();
            balance.set(added.get(k), -1.0);

            for (int t : membership.get(k)) {
                // contribution from the time steps
                balance.set(active.get(t), gain.get(k));
            }

            balance.level(0.0);
        }

        // state calculation
        for (int k = 1; k < numberOfActivities; k++) {
            Expression balance = model.addExpression();
            balance.set(state.get(k), -1.0);

            // previous state
            balance.set(state.get(k - 1), 1.0);

            // previously added energy
            balance.set(added.get(k - 1), 1.0);

            // consumption
            balance.level(consumption.get(k));
        }

        // first state calculation
        Expression firstStateBalance = model.addExpression();
        firstStateBalance.set(state.get(0), 1.0);
        firstStateBalance.level(initialEnergy - consumption.get(0));

        // last state calculation
        Expression lastStateBalance = model.addExpression();
        lastStateBalance.set(finalState, -1.0);
        lastStateBalance.set(state.get(numberOfActivities - 1), 1.0);
        lastStateBalance.set(added.get(numberOfActivities - 1), 1.0);
        lastStateBalance.level(consumption.get(numberOfActivities));

        // energy contraints (deliberately ignoring initial state!)
        List<Variable> constrainedState = new ArrayList<>(numberOfActivities + 1);
        constrainedState.addAll(state);
        constrainedState.add(finalState);

        for (Variable s : constrainedState) {
            // lower bound
            if (minimumEnergy > Double.NEGATIVE_INFINITY) {
                Expression minimumEnergyConstraint = model.addExpression();
                minimumEnergyConstraint.set(s, 1.0);
                minimumEnergyConstraint.lower(minimumEnergy);
            }

            // upper bound
            if (maximumEnergy < Double.POSITIVE_INFINITY) {
                Expression maximumEnergyConstraint = model.addExpression();
                maximumEnergyConstraint.set(s, 1.0);
                maximumEnergyConstraint.upper(maximumEnergy);
            }
        }

        // energy charged at each slot is bounded
        if (maximumEnergy < Double.POSITIVE_INFINITY) {
            for (int k = 0; k < numberOfActivities; k++) {
                model.addExpression().set(state.get(k), 1.0).set(added.get(k), 1.0).upper(maximumEnergy);
            }
        }

        // end of day constraint
        if (minimumEndEnergy > Double.NEGATIVE_INFINITY) {
            Expression endOfDayContraint = model.addExpression();
            endOfDayContraint.set(finalState, 1.0);
            endOfDayContraint.lower(minimumEndEnergy);
        }

        // objective
        Expression objective = model.addExpression();
        objective.weight(1.0);

        for (int t = 0; t < numberOfTimesteps; t++) {
            objective.set(active.get(t), price.get(t));
        }

        // solve
        Result result = model.minimise();

        if (result.getState().isFeasible()) {
            double cost = result.getValue();

            List<Double> chargedEnergy = added.stream().map(v -> v.getValue().doubleValue())
                    .collect(Collectors.toList());

            List<Double> endEnergy = new ArrayList<>(numberOfActivities);
            for (int k = 0; k < numberOfActivities; k++) {
                endEnergy.add(state.get(k).getValue().doubleValue() + chargedEnergy.get(k));
            }

            List<Double> activeTimesteps = active.stream().map(v -> v.getValue().doubleValue())
                    .collect(Collectors.toList());

            return Optional.of(new Solution(cost, endEnergy, chargedEnergy, activeTimesteps));
        } else {
            return Optional.empty();
        }
    }

    /** The active values are charging-power fractions of the maximum power, in [0, 1]. */
    static public record Solution(double cost, List<Double> endEnergy, List<Double> chargedEnergy,
            List<Double> active) {
    };
}
