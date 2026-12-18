package org.matsim.contrib.accessibility;

import org.matsim.facilities.ActivityFacility;

/**
 * Receives the accessibility per measure point, time of day and mode. Used when {@link AccessibilityConfigGroup#isPersonBased()} is false.
 */
public interface FacilityDataExchangeInterface extends DataExchangeInterface {

	void setFacilityAccessibilities(ActivityFacility measurePoint, Double timeOfDay, String mode, double accessibility);

}
