package org.matsim.contrib.accessibility;

import org.matsim.api.core.v01.TransportMode;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.scoring.functions.ModeUtilityParameters;
import org.matsim.core.scoring.functions.ScoringParameters;
import org.matsim.core.scoring.functions.ScoringParametersForPerson;
import org.matsim.facilities.ActivityFacility;

/**
 * Utility parameters of one mode in the units the contribution calculators use.
 * <p>
 * For person-based accessibility they are taken from the person's {@link ScoringParameters} (see {@link ScoringParametersForPerson}),
 * which {@link AccessibilityModule} attaches to each measuring point. This makes e.g. an income-dependent marginal utility of money
 * or person-specific mode constants part of the accessibility. Otherwise, they are taken from the default scoring parameters of the config,
 * exactly as the calculators did before.
 *
 * @param betaTravelTime_h utility of travel time per hour, net of the marginal utility of performing [utils/h]
 * @param betaDistance_m   utility of distance per meter [utils/m]; for persons, this includes the monetary distance rate
 * @param constant         mode constant (ASC) [utils]
 * @param fixedUtility     daily monetary constant weighted by the marginal utility of money, if
 *                         {@link AccessibilityConfigGroup#isIncludeDailyMonetaryConstant()}, otherwise 0 [utils]
 */
record ModeUtilityParams(double betaTravelTime_h, double betaDistance_m, double constant, double fixedUtility) {

	/**
	 * Key of the measuring point attribute that holds the {@link ScoringParameters} of the measuring point's person.
	 */
	static final String SCORING_PARAMETERS_ATTRIBUTE = "scoringParameters";

	/**
	 * From the default scoring parameters of the config, as the leg scoring uses them: the monetary distance rate and the daily monetary
	 * constant are converted to utils with the default marginal utility of money.
	 */
	static ModeUtilityParams fromConfig(ScoringConfigGroup scoring, String mode, boolean includeDailyMonetaryConstant) {
		ScoringConfigGroup.ModeParams modeParams = scoring.getOrCreateDefaultModeParams(scoringMode(mode));
		double fixedUtility = includeDailyMonetaryConstant ?
			modeParams.getDailyMonetaryConstant() * scoring.getDefaultMarginalUtilityOfMoney() : 0.;
		return new ModeUtilityParams(modeParams.getMarginalUtilityOfTraveling() - scoring.getDefaultPerforming_utils_hr(),
			modeParams.getMarginalUtilityOfDistance() + modeParams.getMonetaryDistanceRate() * scoring.getDefaultMarginalUtilityOfMoney(),
			modeParams.getConstant(), fixedUtility);
	}

	/**
	 * From a person's scoring parameters, as the leg scoring uses them: the monetary distance rate and the daily monetary constant are
	 * converted to utils with the person's marginal utility of money.
	 */
	static ModeUtilityParams fromPerson(ScoringParameters params, String mode, boolean includeDailyMonetaryConstant) {
		ModeUtilityParameters modeParams = params.modeParams.get(scoringMode(mode));
		if (modeParams == null) {
			throw new IllegalStateException("No scoring parameters for mode " + scoringMode(mode) + " in the person's scoring parameters.");
		}
		double fixedUtility = includeDailyMonetaryConstant ? modeParams.dailyMoneyConstant * params.marginalUtilityOfMoney : 0.;
		return new ModeUtilityParams((modeParams.marginalUtilityOfTraveling_s - params.marginalUtilityOfPerforming_s) * 3600.,
			modeParams.marginalUtilityOfDistance_m + modeParams.monetaryDistanceCostRate * params.marginalUtilityOfMoney,
			modeParams.constant, fixedUtility);
	}

	/**
	 * Person-specific parameters if the measuring point carries scoring parameters (person-based accessibility), otherwise the given
	 * defaults.
	 */
	static ModeUtilityParams forOrigin(ActivityFacility origin, String mode, ModeUtilityParams defaults, boolean includeDailyMonetaryConstant) {
		ScoringParameters params = getScoringParameters(origin);
		return params == null ? defaults : fromPerson(params, mode, includeDailyMonetaryConstant);
	}

	/**
	 * @return the scoring parameters of the measuring point's person, or null if the measuring point does not represent a person
	 */
	static ScoringParameters getScoringParameters(ActivityFacility origin) {
		return (ScoringParameters) origin.getAttributes().getAttribute(SCORING_PARAMETERS_ATTRIBUTE);
	}

	/**
	 * Accessibility modes that are scored as another mode.
	 */
	static String scoringMode(String mode) {
		if (Modes4Accessibility.freespeed.name().equals(mode)) {
			return TransportMode.car;
		}
		if (Modes4Accessibility.teleportedWalk.name().equals(mode)) {
			return TransportMode.walk;
		}
		if (Modes4Accessibility.estimatedDrt.name().equals(mode)) {
			return TransportMode.drt;
		}
		return mode;
	}
}
