package org.matsim.contrib.ev.strategic.chargerwaitingtime;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;

/**
 * Estimates wait times and failure probability for a charger
 */
public interface ChargerEstimator {
	double estimateWaitingTime(Id<Charger> chargerId, double time);

	double estimateFailureProbability(Id<Charger> chargerId, double time);
}
