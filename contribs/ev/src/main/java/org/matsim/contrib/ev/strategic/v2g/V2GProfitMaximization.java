package org.matsim.contrib.ev.strategic.v2g;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.matsim.contrib.ev.EvUnits;
import org.ojalgo.optimisation.Expression;
import org.ojalgo.optimisation.ExpressionsBasedModel;
import org.ojalgo.optimisation.Variable;

import com.google.common.base.Preconditions;

/**
 * Maximizes one vehicle's profit
 * while reserving feasible charging trajectories for every other vehicle.
 * Previously selected trajectories are fixed, so successive solves implement
 * greedy priority rather than a joint fleet-profit objective. Unprocessed cars
 * may only charge (apart from mandatory first-step excess-energy feeding).
 * All energies are J, powers W, times seconds, and prices currency/kWh.
 */
public final class V2GProfitMaximization {
    private V2GProfitMaximization() {
    }

    public static Optional<Map<String, Plan>> run(List<Request> requests, List<Step> steps,
            String priorityVehicle, Map<String, Plan> fixed) {
        Preconditions.checkArgument(!steps.isEmpty());
        Preconditions.checkArgument(requests.stream().anyMatch(r -> r.id().equals(priorityVehicle)));
        Preconditions.checkArgument(requests.stream().map(Request::id).distinct().count() == requests.size(),
                "vehicle IDs must be unique");
        Map<Long, Step> budgets = new LinkedHashMap<>();
        for (int t = 0; t < steps.size(); t++) {
            Step step = steps.get(t);
            Preconditions.checkArgument(t == 0 || steps.get(t - 1).end() == step.start(),
                    "steps must be contiguous and chronological");
            Step previous = budgets.putIfAbsent(step.budgetInterval(), step);
            Preconditions.checkArgument(previous == null || (previous.chargingLimit() == step.chargingLimit()
                    && previous.feedingLimit() == step.feedingLimit()), "inconsistent shared interval limits");
        }
        for (var entry : fixed.entrySet()) {
            Preconditions.checkArgument(requests.stream().anyMatch(r -> r.id().equals(entry.getKey())),
                    "fixed plan has no matching vehicle");
            Preconditions.checkArgument(entry.getValue().chargingEnergy().size() == steps.size()
                    && entry.getValue().feedingEnergy().size() == steps.size(), "fixed plan has wrong length");
        }
        ExpressionsBasedModel model = new ExpressionsBasedModel();
        try {
            Map<Long, Expression> imports = new LinkedHashMap<>();
            Map<Long, Expression> exports = new LinkedHashMap<>();
            for (Step step : steps) {
                imports.computeIfAbsent(step.budgetInterval(), k -> {
                    Expression limit = model.addExpression();
                    if (Double.isFinite(step.chargingLimit())) {
                        limit.upper(step.chargingLimit() / EvUnits.J_PER_kWh);
                    }
                    return limit;
                });
                exports.computeIfAbsent(step.budgetInterval(), k -> {
                    Expression limit = model.addExpression();
                    if (Double.isFinite(step.feedingLimit())) {
                        limit.upper(step.feedingLimit() / EvUnits.J_PER_kWh);
                    }
                    return limit;
                });
            }
            Expression objective = model.addExpression().weight(1.0);
            Map<String, List<Variable>> charges = new LinkedHashMap<>();
            Map<String, List<Variable>> feeds = new LinkedHashMap<>();
            Map<String, List<Variable>> states = new LinkedHashMap<>();
            Map<String, List<Double>> chargeGains = new LinkedHashMap<>();
            Map<String, List<Double>> feedGains = new LinkedHashMap<>();

            for (Request request : requests) {
                List<Variable> charging = new ArrayList<>();
                List<Variable> feeding = new ArrayList<>();
                List<Variable> state = new ArrayList<>();
                List<Double> chargingGain = new ArrayList<>();
                List<Double> feedingGain = new ArrayList<>();
                charges.put(request.id(), charging);
                feeds.put(request.id(), feeding);
                states.put(request.id(), state);
                chargeGains.put(request.id(), chargingGain);
                feedGains.put(request.id(), feedingGain);
                Plan selected = fixed.get(request.id());
                Map<Long, Variable> directions = new LinkedHashMap<>();

                for (int t = 0; t < steps.size(); t++) {
                    Step step = steps.get(t);
                    double duration = Math.max(0.0, Math.min(step.end(), request.endTime()) - step.start());
                    // Keep the solver's state/energy coefficients in kWh to avoid
                    // poor MILP scaling between binary directions and large J values.
                    double chargeGain = duration * request.chargingPower() / EvUnits.J_PER_kWh;
                    double feedGain = duration * request.feedingPower() / EvUnits.J_PER_kWh;
                    Variable charge = model.addVariable().lower(0.0).upper(chargeGain == 0.0 ? 0.0 : 1.0);
                    Variable feed = model.addVariable().lower(0.0).upper(feedGain == 0.0 ? 0.0 : 1.0);
                    Variable endState = model.addVariable().lower(request.minimumEnergy() / EvUnits.J_PER_kWh)
                            .upper(request.maximumEnergy() / EvUnits.J_PER_kWh);
                    charging.add(charge);
                    feeding.add(feed);
                    state.add(endState);
                    chargingGain.add(chargeGain);
                    feedingGain.add(feedGain);

                    if (selected != null) {
                        model.addExpression().set(charge, chargeGain).level(selected.chargingEnergy().get(t) / EvUnits.J_PER_kWh);
                        model.addExpression().set(feed, feedGain).level(selected.feedingEnergy().get(t) / EvUnits.J_PER_kWh);
                    } else if (t == 0 && !Double.isNaN(request.firstEnergy())) {
                        Expression recovery = model.addExpression().set(charge, chargeGain);
                        if (request.firstEnergy() >= 0.0) {
                            recovery.lower(request.firstEnergy() / EvUnits.J_PER_kWh);
                        } else {
                            recovery.level(0.0);
                        }
                        model.addExpression().set(feed, feedGain).level(Math.max(0.0, -request.firstEnergy()) / EvUnits.J_PER_kWh);
                    } else if (!request.id().equals(priorityVehicle)) {
                        feed.level(0.0);
                    }

                    Variable direction = directions.computeIfAbsent(step.directionInterval(), k -> {
                        Variable mode = model.addVariable().binary();
                        if (k == steps.getFirst().directionInterval() && request.currentDirection() != 0) {
                            mode.level(request.currentDirection() > 0 ? 1.0 : 0.0);
                        }
                        return mode;
                    });
                    model.addExpression().set(charge, 1.0).set(direction, -1.0).upper(0.0);
                    model.addExpression().set(feed, 1.0).set(direction, 1.0).upper(1.0);
                    Expression balance = model.addExpression().set(endState, 1.0)
                            .set(charge, -chargeGain).set(feed, feedGain);
                    if (t == 0) {
                        balance.level(request.initialEnergy() / EvUnits.J_PER_kWh);
                    } else {
                        balance.set(state.get(t - 1), -1.0).level(0.0);
                    }
                    imports.get(step.budgetInterval()).set(charge, chargeGain);
                    exports.get(step.budgetInterval()).set(feed, feedGain);

                    if (request.id().equals(priorityVehicle)) {
                        objective.set(charge, -chargeGain * step.chargingPrice_kWh());
                        objective.set(feed, feedGain * step.feedingPrice_kWh());
                    }
                }
                // After departure both flows are zero, so the final state is also
                // the departure state even for vehicles leaving before the horizon.
                model.addExpression().set(state.getLast(), 1.0).lower(request.minimumEndEnergy() / EvUnits.J_PER_kWh);
            }

            var result = model.maximise();
            if (!result.getState().isFeasible()) {
                return Optional.empty();
            }
            Map<String, Plan> plans = new LinkedHashMap<>();
            for (Request request : requests) {
                plans.put(request.id(), new Plan(energies(charges.get(request.id()), chargeGains.get(request.id())),
                        energies(feeds.get(request.id()), feedGains.get(request.id())), values(states.get(request.id()))));
            }
            return Optional.of(Map.copyOf(plans));
        } finally {
            model.dispose();
        }
    }

    private static List<Double> values(List<Variable> variables) {
        return variables.stream().map(v -> v.getValue().doubleValue() * EvUnits.J_PER_kWh).toList();
    }

    private static List<Double> energies(List<Variable> variables, List<Double> gains) {
        List<Double> energies = new ArrayList<>();
        for (int t = 0; t < variables.size(); t++) {
            energies.add(variables.get(t).getValue().doubleValue() * gains.get(t) * EvUnits.J_PER_kWh);
        }
        return energies;
    }

    /**
     * Limits are J. Energy budgets and vehicle direction intervals can be shared
     * independently, so power-derived step budgets need not relax direction locks.
     */
    public record Step(double start, double end, double chargingLimit, double feedingLimit,
            double chargingPrice_kWh, double feedingPrice_kWh, long budgetInterval, long directionInterval) {
        public Step {
            Preconditions.checkArgument(Double.isFinite(start) && Double.isFinite(end) && end > start);
            Preconditions.checkArgument(chargingLimit >= 0.0);
            Preconditions.checkArgument(feedingLimit >= 0.0);
            Preconditions.checkArgument(Double.isFinite(chargingPrice_kWh) && Double.isFinite(feedingPrice_kWh));
        }

        public Step(double start, double end, double chargingLimit, double feedingLimit,
                double chargingPrice_kWh, double feedingPrice_kWh, long budgetInterval) {
            this(start, end, chargingLimit, feedingLimit, chargingPrice_kWh, feedingPrice_kWh,
                    budgetInterval, budgetInterval);
        }

        public Step(double start, double end, double chargingLimit, double feedingLimit,
                double chargingPrice_kWh, double feedingPrice_kWh) {
            this(start, end, chargingLimit, feedingLimit, chargingPrice_kWh, feedingPrice_kWh,
                    Double.doubleToLongBits(start));
        }
    }

    /**
     * firstEnergy is signed mandatory first-step recovery, or NaN for no override.
     * Positive recovery is a minimum charge, permitting additional charging toward
     * the departure target in that same step; negative recovery fixes feeding.
     * currentDirection locks the first direction interval: +1 charging, -1 feeding,
     * 0 unconstrained. Initial energy may be outside the post-first-step bounds
     * when firstEnergy mandates recovery.
     */
    public record Request(String id, double initialEnergy, double minimumEnergy, double maximumEnergy,
            double minimumEndEnergy, double chargingPower, double feedingPower, double endTime, double firstEnergy,
            int currentDirection) {
        public Request {
            Preconditions.checkNotNull(id);
            Preconditions.checkArgument(Double.isFinite(initialEnergy) && initialEnergy >= 0.0);
            Preconditions.checkArgument(Double.isFinite(minimumEnergy) && minimumEnergy >= 0.0);
            Preconditions.checkArgument(Double.isFinite(maximumEnergy) && maximumEnergy >= minimumEnergy);
            Preconditions.checkArgument(Double.isFinite(minimumEndEnergy) && minimumEndEnergy >= 0.0);
            Preconditions.checkArgument(Double.isFinite(chargingPower) && chargingPower >= 0.0);
            Preconditions.checkArgument(Double.isFinite(feedingPower) && feedingPower >= 0.0);
            Preconditions.checkArgument(Double.isFinite(endTime));
            Preconditions.checkArgument(Double.isNaN(firstEnergy) || Double.isFinite(firstEnergy));
            Preconditions.checkArgument(currentDirection >= -1 && currentDirection <= 1);
        }

        public Request(String id, double initialEnergy, double minimumEnergy, double maximumEnergy,
                double minimumEndEnergy, double chargingPower, double feedingPower, double endTime, double firstEnergy) {
            this(id, initialEnergy, minimumEnergy, maximumEnergy, minimumEndEnergy,
                    chargingPower, feedingPower, endTime, firstEnergy, 0);
        }
    }

    public record Plan(List<Double> chargingEnergy, List<Double> feedingEnergy, List<Double> endEnergy) {
        public Plan {
            chargingEnergy = List.copyOf(chargingEnergy);
            feedingEnergy = List.copyOf(feedingEnergy);
            endEnergy = List.copyOf(endEnergy);
        }
    }
}
