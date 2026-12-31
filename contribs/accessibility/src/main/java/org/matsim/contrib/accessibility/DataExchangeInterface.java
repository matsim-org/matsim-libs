package org.matsim.contrib.accessibility;

/**
 * Common parent of the listeners that receive computed accessibilities: {@link FacilityDataExchangeInterface} for
 * results per measure point (the default), {@link PersonDataExchangeInterface} for results per person
 * ({@link AccessibilityConfigGroup#isPersonBased()}).
 */
public interface DataExchangeInterface {

	/**
	 * Called after the accessibilities of one mode have been computed for all measure points and times of day.
	 */
	void finish();

}
