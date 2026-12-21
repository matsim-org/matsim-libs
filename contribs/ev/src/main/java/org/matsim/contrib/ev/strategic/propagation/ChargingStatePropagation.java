package org.matsim.contrib.ev.strategic.propagation;

import java.util.HashMap;
import java.util.Map;
import java.util.List;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructure;
import org.matsim.contrib.ev.strategic.access.ChargerAccess;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.HasChargingTariff;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.framework.events.MobsimBeforeCleanupEvent;
import org.matsim.core.mobsim.framework.listeners.MobsimBeforeCleanupListener;
import org.matsim.core.mobsim.qsim.QSim;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.vehicles.Vehicle;

import com.google.inject.Inject;
import com.google.common.base.Preconditions;

/**
 * Optional QSim-scoped collaborator for strategic charging's session restoration
 * and capture. The normal slot provider restores eligible first-opportunity slots;
 * the strategy provider records live attempts, including online alternatives.
 * Before cleanup, only actually plugged vehicles with matching attempt metadata
 * and a person performing a non-stage activity enter the controller-scoped store.
 * No live charging strategy, bill, reservation or queue state is propagated.
 */
public final class ChargingStatePropagation implements MobsimBeforeCleanupListener {
    private record Attempt(Id<Person> personId, ChargingSlot slot) {
    }

    private final ChargingStateStore store;
    private final ChargingInfrastructure infrastructure;
    private final QSim qsim;
    private final ChargerAccess access;
    private final ChargingTariffRegistry tariffs;
    private final Map<Id<Vehicle>, Attempt> attempts = new HashMap<>();

    @Inject
    public ChargingStatePropagation(ChargingStateStore store,
            ChargingInfrastructure infrastructure, QSim qsim, ChargerAccess access, ChargingTariffRegistry tariffs) {
        this.store = store;
        this.infrastructure = infrastructure;
        this.qsim = qsim;
        this.access = access;
        this.tariffs = tariffs;
    }

    /** Called by the normal strategy provider for the live attempt, including online alternatives. */
    public void recordAttempt(Person person, ElectricVehicle vehicle, ChargingSlot slot) {
        attempts.put(vehicle.getId(), new Attempt(person.getId(), slot));
    }

    /**
     * Restores the saved charger and tariff only for the same person, matching
     * activity location, compatible vehicle, and currently valid access/tariff.
     * Replaces slots starting at or before the first opportunity's end without
     * changing charging-plan memory. Reserved plans are rejected when restoration
     * would otherwise apply.
     */
    public void restoreSession(Person person, Plan plan, ElectricVehicle vehicle, List<ChargingSlot> slots,
            ChargingSlotFinder candidateFinder) {
        var session = store.getSession(vehicle.getId());
        if (session == null || !session.personId().equals(person.getId())) {
            return;
        }

        var first = candidateFinder.findActivityBased(person, plan).getFirst();
        var activity = first.startActivity();
        // Prefer facility identity: different facilities can share a network link.
        boolean sameLocation = session.activityFacilityId() != null || activity.getFacilityId() != null
                ? session.activityFacilityId() != null
                        && session.activityFacilityId().equals(activity.getFacilityId())
                : session.activityLinkId() != null && session.activityLinkId().equals(activity.getLinkId());
        var charger = infrastructure.getChargers().get(session.chargerId());
        var tariff = tariffs.getTariff(session.tariffId());
        if (!sameLocation || charger == null || !vehicle.getChargerTypes().contains(charger.getChargerType())
                || !access.hasAccess(person, charger) || tariff == null
                || !tariff.checkAvailability(person.getId(), charger.getId())) {
            return;
        }

        var selected = ChargingPlans.get(plan).getSelectedPlan();
        Preconditions.checkArgument(selected == null || selected.getChargingActivities().stream()
                .noneMatch(ChargingPlanActivity::isReserved),
                "Session persistence does not yet support reserved charging plans");

        // Replace the first opportunity, even if its planned charger changed.
        int endIndex = plan.getPlanElements().indexOf(first.endActivity());
        slots.removeIf(slot -> plan.getPlanElements().indexOf(
                slot.isLegBased() ? slot.getLeg() : slot.getStartActivity()) <= endIndex);
        var activities = TripStructureUtils.getActivities(plan,
                TripStructureUtils.StageActivityHandling.ExcludeStageActivities);
        var chargingActivity = new ChargingPlanActivity(0, activities.indexOf(first.endActivity()),
                charger.getId(), session.tariffId(), false);
        slots.add(new ContinuedSlot(first.startActivity(), first.endActivity(), charger, chargingActivity));
    }

    @Override
    public void notifyMobsimBeforeCleanup(MobsimBeforeCleanupEvent event) {
        Map<Id<Vehicle>, ChargingStateStore.Session> sessions = new HashMap<>();
        for (var charger : infrastructure.getChargers().values()) {
            for (var plugged : charger.getLogic().getPluggedVehicles()) {
                var attempt = attempts.get(plugged.ev().getId());
                if (attempt != null && attempt.slot().getCharger().getId().equals(charger.getId())
                        && qsim.getAgents().get(attempt.personId()) instanceof PlanAgent agent
                        && agent.getCurrentPlanElement() instanceof Activity activity
                        && !TripStructureUtils.isStageActivityType(activity.getType())) {
                    sessions.put(plugged.ev().getId(), new ChargingStateStore.Session(attempt.personId(),
                            charger.getId(), ((HasChargingTariff) attempt.slot()).getTariffId(),
                            activity.getLinkId(), activity.getFacilityId()));
                }
            }
        }
        store.replaceSessions(sessions);
    }
}
