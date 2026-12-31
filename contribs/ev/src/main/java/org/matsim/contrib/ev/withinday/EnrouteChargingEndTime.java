package org.matsim.contrib.ev.withinday;

/** Estimates the remaining en-route window across charging lifecycle boundaries. */
final class EnrouteChargingEndTime {
    private EnrouteChargingEndTime() {
    }

    static double estimate(double now, String activityType, double activityEndTime,
            double requestedDuration, String personId) {
        if (WithinDayEvEngine.WAIT_ACTIVITY_TYPE.equals(activityType)) {
            return activityEndTime;
        }
        if (WithinDayEvEngine.PLUG_ACTIVITY_TYPE.equals(activityType)) {
            if (!Double.isFinite(now) || !Double.isFinite(requestedDuration) || requestedDuration <= 0) {
                throw new IllegalArgumentException("Invalid en-route duration for " + personId);
            }
            // The waiting activity may not have been inserted at the first power query.
            // Do not use the plugging activity's open-ended activity end time.
            return now + requestedDuration;
        }
        if (WithinDayEvEngine.UNPLUG_ACTIVITY_TYPE.equals(activityType)) {
            // No future charging window once unplugging has begun.
            return now;
        }
        throw new IllegalStateException("Unexpected en-route charging activity '" + activityType
                + "' for " + personId + " at " + now);
    }
}
