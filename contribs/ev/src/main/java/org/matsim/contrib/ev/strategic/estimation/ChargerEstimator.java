package org.matsim.contrib.ev.strategic.estimation;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;

/**
 * Charger- and time-bin-specific congestion forecasts. The default implementation
 * publishes updates at iteration end and returns zero for unknown chargers.
 * Installing estimation does not automatically change charging decisions.
 */
public interface ChargerEstimator {
	/**
	 * Returns the estimated mean wait in seconds among successful starts. 
	 * {@code time} is in simulation seconds.
	 */
	double estimateWaitingTime(Id<Charger> chargerId, double time);

	/**
	 * Returns the estimated queue-abandonment probability in [0, 1]. 
	 * {@code time} is in simulation seconds.
	 */
	double estimateFailureProbability(Id<Charger> chargerId, double time);
}
