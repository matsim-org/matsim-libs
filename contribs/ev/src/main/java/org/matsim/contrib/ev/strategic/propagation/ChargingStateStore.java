package org.matsim.contrib.ev.strategic.propagation;

import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.facilities.ActivityFacility;
import org.matsim.vehicles.Vehicle;

/**
 * Controller-scoped, in-memory snapshot of eligible plugged sessions from the
 * preceding iteration. Contains IDs only, never live QSim objects or plans; it is
 * not a restart/checkpoint format. Battery SoC is propagated separately by the EV
 * fleet. Each capture replaces the snapshot rather than accumulating sessions.
 */
public final class ChargingStateStore {
    /** Saved identity and activity location, keyed by vehicle ID in the snapshot. */
    public record Session(Id<Person> personId, Id<Charger> chargerId, Id<ChargingTariff> tariffId,
            Id<Link> activityLinkId, Id<ActivityFacility> activityFacilityId) {
    }

    private Map<Id<Vehicle>, Session> sessions = Map.of();

    public Session getSession(Id<Vehicle> vehicleId) {
        return sessions.get(vehicleId);
    }

    public Map<Id<Vehicle>, Session> getSessions() {
        return sessions;
    }

    public void replaceSessions(Map<Id<Vehicle>, Session> sessions) {
        this.sessions = Map.copyOf(sessions);
    }

    public void clear() {
        sessions = Map.of();
    }
}
