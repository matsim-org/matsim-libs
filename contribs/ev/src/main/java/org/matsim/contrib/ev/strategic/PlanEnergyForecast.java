package org.matsim.contrib.ev.strategic;

import java.util.ArrayList;
import java.util.List;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.contrib.ev.discharging.DriveEnergyConsumption;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.utils.timing.TimeTracker;
import org.matsim.vehicles.Vehicle;

/** Customer-side timing and cumulative driving-energy estimates, indexed by main activity. */
public record PlanEnergyForecast(List<Double> startTimes, List<Double> endTimes,
        List<Double> consumptionBeforeActivity, double totalConsumption) {

    /**
     * The horizon limits link entry times for consumption estimates only. Undefined
     * activity ends remain infinite; callers impose their own charging horizon.
     * Like DriveDischargingHandler, skip the departure link and do not traverse a
     * same-link route without intermediate links.
     */
    public static PlanEnergyForecast calculate(Plan plan, String chargingMode, Network network,
            TravelTime travelTime, TimeInterpretation timeInterpretation, Vehicle vehicle,
            DriveEnergyConsumption consumption, double estimationFactor, double consumptionEndTime) {
        List<Double> starts = new ArrayList<>();
        List<Double> ends = new ArrayList<>();
        List<Double> cumulative = new ArrayList<>();
        TimeTracker tracker = new TimeTracker(timeInterpretation);
        double energy = 0.0;
        for (PlanElement element : plan.getPlanElements()) {
            if (element instanceof Activity activity && !TripStructureUtils.isStageActivityType(activity.getType())) {
                starts.add(tracker.getTime().seconds());
                cumulative.add(energy);
                tracker.addActivity(activity);
                ends.add(tracker.getTime().orElse(Double.POSITIVE_INFINITY));
            } else {
                if (element instanceof Leg leg && leg.getMode().equals(chargingMode)) {
                    NetworkRoute route = (NetworkRoute) leg.getRoute();
                    double enterTime = tracker.getTime().seconds();
                    // Visit intermediate links directly, without allocating a route copy.
                    for (var linkId : route.getLinkIds()) {
                        if (enterTime >= consumptionEndTime) {
                            break;
                        }
                        Link link = network.getLinks().get(linkId);
                        double duration = travelTime.getLinkTravelTime(link, enterTime, plan.getPerson(), vehicle);
                        energy += estimationFactor * consumption.calcEnergyConsumption(link, duration, enterTime);
                        enterTime += duration;
                    }
                    if (enterTime < consumptionEndTime && (!route.getLinkIds().isEmpty()
                            || !route.getStartLinkId().equals(route.getEndLinkId()))) {
                        Link link = network.getLinks().get(route.getEndLinkId());
                        double duration = travelTime.getLinkTravelTime(link, enterTime, plan.getPerson(), vehicle);
                        energy += estimationFactor * consumption.calcEnergyConsumption(link, duration, enterTime);
                    }
                }
                // Include stage activities and other-mode legs in the timing forecast.
                tracker.addElement(element);
            }
        }
        return new PlanEnergyForecast(starts, ends, cumulative, energy);
    }
}
