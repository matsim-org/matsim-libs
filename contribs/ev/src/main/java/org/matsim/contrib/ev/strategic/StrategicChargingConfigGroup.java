package org.matsim.contrib.ev.strategic;

import java.util.stream.Stream;

import org.matsim.contrib.common.util.ReflectiveConfigGroupWithConfigurableParameterSets;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.strategic.estimation.ChargerEstimationParameters;
import org.matsim.contrib.ev.strategic.replanning.innovator.ChargingInnovationParameters;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.RandomChargerSelector;
import org.matsim.contrib.ev.strategic.scoring.ChargingPlanScoringParameters;
import org.matsim.contrib.ev.strategic.tariff.config_based.ConfigBasedChargingTariffParameters;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.v2g.V2GOperatorParameters;
import org.matsim.core.config.Config;
import org.matsim.core.config.groups.QSimConfigGroup;

import com.google.common.base.Preconditions;
import com.google.common.base.Verify;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Configuration for the Strategic Electric Vehicle Charging package (SEVC).
 * 
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class StrategicChargingConfigGroup extends ReflectiveConfigGroupWithConfigurableParameterSets {
	public static final String GROUP_NAME = "strategic_charging";

	public static StrategicChargingConfigGroup get(Config config, boolean create) {
		if (!config.getModules().containsKey(GROUP_NAME)) {
			config.addModule(new StrategicChargingConfigGroup());
		}

		return (StrategicChargingConfigGroup) config.getModules().get(GROUP_NAME);
	}

	public static StrategicChargingConfigGroup get(Config config) {
		return get(config, false);
	}

	public StrategicChargingConfigGroup() {
		super(GROUP_NAME);

		addDefinition(ChargingPlanScoringParameters.GROUP_NAME, //
				ChargingPlanScoringParameters::new, //
				() -> scoring, //
				s -> {
					scoring = (ChargingPlanScoringParameters) s;
				});

		addDefinition(UniformChargingTariffParameters.SET_NAME, //
				UniformChargingTariffParameters::new, //
				() -> (UniformChargingTariffParameters) uniformTariff, //
				c -> {
					uniformTariff = (UniformChargingTariffParameters) c;
				});

		addDefinition(RandomChargingPlanInnovator.Parameters.SET_NAME, //
				RandomChargingPlanInnovator.Parameters::new, //
				() -> (RandomChargingPlanInnovator.Parameters) innovation, //
				i -> {
					innovation = (RandomChargingPlanInnovator.Parameters) i;
				});

		addDefinition(ChargerEstimationParameters.SET_NAME, //
				ChargerEstimationParameters::new, //
				() -> (ChargerEstimationParameters) estimation, //
				e -> {
					estimation = (ChargerEstimationParameters) e;
				});

		addMultiDefinition(ConfigBasedChargingTariffParameters.SET_NAME, //
				ConfigBasedChargingTariffParameters::new);

		addMultiDefinition(V2GOperatorParameters.SET_NAME, //
				V2GOperatorParameters::new);
	}

	private ChargingPlanScoringParameters scoring;
	private UniformChargingTariffParameters uniformTariff;
	private ChargingInnovationParameters innovation;
	private ChargerEstimationParameters estimation;

	@Parameter
	@Comment("Minimum duration of the activity-based charging slots")
	@PositiveOrZero
	private double minimumActivityChargingDuration = 900.0;

	@Parameter
	@Comment("Maximum duration of the activity-based charging slots")
	@PositiveOrZero
	private double maximumActivityChargingDuration = Double.POSITIVE_INFINITY;

	@Parameter
	@Comment("Minimum drive duration at which charging along the route is considered")
	@PositiveOrZero
	private double minimumEnrouteDriveTime = 3600.0;;

	@Parameter
	@Comment("Minimum duration of enroute charging. A random value between the minimum and this value is sampled.")
	@PositiveOrZero
	private double minimumEnrouteChargingDuration = 3600.0;

	@Parameter
	@Comment("Maximum duration of enroute charging. A random value between the minimum and this value is sampled.")
	@PositiveOrZero
	private double maximumEnrouteChargingDuration = 3600.0;

	@Parameter
	@Comment("Euclidean search radius to find candidates for activity-based charging")
	@PositiveOrZero
	private double activityBasedChargerSearchRadius = 1000.0;

	@Parameter
	@Comment("Euclidean search radius to find candidates for leg-based charging")
	@PositiveOrZero
	private double legBasedChargerSearchRadius = 1000.0;

	@Parameter
	@Comment("Defines the probability with which a charging plan is selected among the existing ones versus creating a new charging plan")
	@DecimalMin("0.0")
	@DecimalMax("1.0")
	/**
	 * I think we should phase out selection for strategic charging and just rely on
	 * the standard selection mechanisms. / sebhoerl oct 2025
	 */
	private double selectionProbability = 0.8;

	@Parameter
	@Comment("Defines how many charging plans per regular plan can exist")
	@Positive
	private int maximumChargingPlans = 4;

	@Parameter
	@Comment("Defines the weight with which the charging score is added to the standard plan score")
	private double chargingScoreWeight = 0.0;

	public enum SelectionStrategy {
		Best, Exponential, Random
	}

	@Parameter
	@Comment("Defines the selection strategy for the charging plans")
	private SelectionStrategy selectionStrategy = SelectionStrategy.Exponential;

	public enum AlternativeSearchStrategy {
		Naive, OccupancyBased, ReservationBased
	}

	@Parameter
	@Comment("Defines the scaling factor for the exponential charging plan selection strategy")
	private double exponentialSelectionBeta = 0.1;

	@Parameter
	@Comment("Defines what to do when planned charger is not available. Naive: Select any other eligible charger nearby. Occupancy: Check whether there is at least a free spot upon departure. Reservation: Select among chargers that can be prebooked for the planned charging slot.")
	private AlternativeSearchStrategy onlineSearchStrategy = AlternativeSearchStrategy.Naive;

	@Parameter
	@Comment("Defines whether online search is applied proactively (when approaching a planned charging activity)")
	private boolean useProactiveOnlineSearch = true;

	@Parameter
	@Comment("Defines how often to write out detailed information about charging scoring")
	private int scoreTrackingInterval = 0;

	@Parameter
	@Comment("Interval in seconds for tariff and V2G cost analysis. Must be a positive, finite multiple of the EV chargeTimeStep.")
	@Positive
	private double analysisInterval = 900.0;

	@Parameter
	@Comment("Maximum attempts (excluding the initial one) that an agent tries to find a charger before the search is aborted")
	private int maximumAlternatives = 2;

	@Parameter
	@Comment("Defines whether to precompute viable charger alternatives for each charging activity planned in an agent's plan. A value of -1 means no caching.")
	private int alternativeCacheSize = -1;

	@Parameter
	@Comment("Defines the charger selector that is used in the innovation strategy")
	private String chargerSelector = RandomChargerSelector.NAME;

	@Parameter
	@Comment("End time in seconds used for strategic charging planning and optimization only when the QSim end time is undefined. Defaults to 30 hours. If the simulation runs beyond this fallback horizon, charging plans and power schedules may no longer cover it; a warning is logged once per iteration.")
	private double fallbackEndTime = 30.0 * 3600.0;

	@Parameter
	@Comment("Defines whether a person's power strategy that doesn't exist anymore falls back to the default strategy or throws an error")
	private boolean ignoreMissingPowerStrategy = true;

	@Parameter
	@Comment("Continue eligible plugged vehicles at the same charger and tariff in the next iteration, after location/access/compatibility checks. QSim only; requires ev.initialSocBehavior = UpdateAfterIteration.")
	private boolean propagateChargingState = false;

	@Override
	protected void checkConsistency(Config config) {
		super.checkConsistency(config);
		checkAnalysisInterval(EvConfigGroup.get(config).getChargeTimeStep());

		Verify.verify(maximumEnrouteChargingDuration >= minimumEnrouteChargingDuration);
		Verify.verifyNotNull(scoring, "Charging scoring parameters not found");

		if (alternativeCacheSize > -1) {
			Verify.verify(maximumAlternatives == 1,
					"When using alternative caching, only one alternative can be chosen, so maximumAlternatives must be set to 1!");
		}

		if (propagateChargingState) {
			Preconditions.checkArgument(config.controller().getMobsim().equals("qsim"),
					"Charging state persistence currently supports QSim only");
			Preconditions.checkArgument(EvConfigGroup.get(config).getInitialSocBehavior()
					== EvConfigGroup.InitialSocBehavior.UpdateAfterIteration,
					"Session persistence requires ev.initialSocBehavior = UpdateAfterIteration");
		}
	}

	public ChargingPlanScoringParameters getScoringParameters() {
		return scoring;
	}

	public UniformChargingTariffParameters getUniformTariffParameters() {
		return uniformTariff;
	}

	public ChargingInnovationParameters getInnovationParameters() {
		return innovation;
	}

	public ChargerEstimationParameters getEstimationParameters() {
		return estimation;
	}

	public double getMinimumActivityChargingDuration() {
		return minimumActivityChargingDuration;
	}

	public void setMinimumActivityChargingDuration(double minimumActivityChargingDuration) {
		this.minimumActivityChargingDuration = minimumActivityChargingDuration;
	}

	public double getMaximumActivityChargingDuration() {
		return maximumActivityChargingDuration;
	}

	public void setMaximumActivityChargingDuration(double maximumActivityChargingDuration) {
		this.maximumActivityChargingDuration = maximumActivityChargingDuration;
	}

	public double getMinimumEnrouteDriveTime() {
		return minimumEnrouteDriveTime;
	}

	public void setMinimumEnrouteDriveTime(double minimumEnrouteDriveTime) {
		this.minimumEnrouteDriveTime = minimumEnrouteDriveTime;
	}

	public double getMinimumEnrouteChargingDuration() {
		return minimumEnrouteChargingDuration;
	}

	public void setMinimumEnrouteChargingDuration(double minimumEnrouteChargingDuration) {
		this.minimumEnrouteChargingDuration = minimumEnrouteChargingDuration;
	}

	public double getMaximumEnrouteChargingDuration() {
		return maximumEnrouteChargingDuration;
	}

	public void setMaximumEnrouteChargingDuration(double maximumEnrouteChargingDuration) {
		this.maximumEnrouteChargingDuration = maximumEnrouteChargingDuration;
	}

	public double getActivityBasedChargerSearchRadius() {
		return activityBasedChargerSearchRadius;
	}

	public void setActivityBasedChargerSearchRadius(double activityBasedChargerSearchRadius) {
		this.activityBasedChargerSearchRadius = activityBasedChargerSearchRadius;
	}

	public double getLegBasedChargerSearchRadius() {
		return legBasedChargerSearchRadius;
	}

	public void setLegBasedChargerSearchRadius(double legBasedChargerSearchRadius) {
		this.legBasedChargerSearchRadius = legBasedChargerSearchRadius;
	}

	public double getSelectionProbability() {
		return selectionProbability;
	}

	public void setSelectionProbability(double selectionProbability) {
		this.selectionProbability = selectionProbability;
	}

	public int getMaximumChargingPlans() {
		return maximumChargingPlans;
	}

	public void setMaximumChargingPlans(int maximumChargingPlans) {
		this.maximumChargingPlans = maximumChargingPlans;
	}

	public double getChargingScoreWeight() {
		return chargingScoreWeight;
	}

	public void setChargingScoreWeight(double chargingScoreWeight) {
		this.chargingScoreWeight = chargingScoreWeight;
	}

	public SelectionStrategy getSelectionStrategy() {
		return selectionStrategy;
	}

	public void setSelectionStrategy(SelectionStrategy selectionStrategy) {
		this.selectionStrategy = selectionStrategy;
	}

	public double getExponentialSelectionBeta() {
		return exponentialSelectionBeta;
	}

	public void setExponentialSelectionBeta(double exponentialSelectionBeta) {
		this.exponentialSelectionBeta = exponentialSelectionBeta;
	}

	public AlternativeSearchStrategy getOnlineSearchStrategy() {
		return onlineSearchStrategy;
	}

	public void setOnlineSearchStrategy(AlternativeSearchStrategy onlineSearchStrategy) {
		this.onlineSearchStrategy = onlineSearchStrategy;
	}

	public boolean isUseProactiveOnlineSearch() {
		return useProactiveOnlineSearch;
	}

	public void setUseProactiveOnlineSearch(boolean useProactiveOnlineSearch) {
		this.useProactiveOnlineSearch = useProactiveOnlineSearch;
	}

	public int getScoreTrackingInterval() {
		return scoreTrackingInterval;
	}

	public void setScoreTrackingInterval(int scoreTrackingInterval) {
		this.scoreTrackingInterval = scoreTrackingInterval;
	}

	public double getAnalysisInterval() {
		return analysisInterval;
	}

	public void setAnalysisInterval(double analysisInterval) {
		this.analysisInterval = analysisInterval;
	}

	public void checkAnalysisInterval(double chargeTimeStep) {
		Verify.verify(Double.isFinite(analysisInterval) && analysisInterval > 0.0
				&& Double.isFinite(chargeTimeStep) && chargeTimeStep > 0.0
				&& analysisInterval % chargeTimeStep == 0.0,
				"analysisInterval must be a positive, finite multiple of EV chargeTimeStep");
	}

	public int getMaximumAlternatives() {
		return maximumAlternatives;
	}

	public void setMaximumAlternatives(int maximumAlternatives) {
		this.maximumAlternatives = maximumAlternatives;
	}

	public int getAlternativeCacheSize() {
		return alternativeCacheSize;
	}

	public void setAlternativeCacheSize(int alternativeCacheSize) {
		this.alternativeCacheSize = alternativeCacheSize;
	}

	public String getChargerSelector() {
		return chargerSelector;
	}

	public void setChargerSelector(String val) {
		this.chargerSelector = val;
	}

	public void addChargingTariff(ConfigBasedChargingTariffParameters tariff) {
		addParameterSet(tariff);
	}

	public void removeChargingTariff(ConfigBasedChargingTariffParameters tariff) {
		removeParameterSet(tariff);
	}

	public Stream<ConfigBasedChargingTariffParameters> getTariffs() {
		return getParameterSets(ConfigBasedChargingTariffParameters.SET_NAME).stream().map(
				ConfigBasedChargingTariffParameters.class::cast);
	}

	public void clearChargingTariffs() {
		clearParameterSetsForType(ConfigBasedChargingTariffParameters.SET_NAME);
	}

	public double getFallbackEndTime() {
		return fallbackEndTime;
	}

	public void setFallbackEndTime(double val) {
		this.fallbackEndTime = val;
	}

	/**
	 * Planning horizon: the explicit QSim end time takes precedence over the
	 * fallback.
	 */
	public double getPlanningEndTime(QSimConfigGroup qsimConfig) {
		return qsimConfig.getEndTime().orElse(fallbackEndTime);
	}

	public boolean getIgnoreMissingPowerStrategy() {
		return ignoreMissingPowerStrategy;
	}

	public void setIgnoreMissingPowerStrategy(boolean val) {
		this.ignoreMissingPowerStrategy = val;
	}

	public boolean getPropagateChargingState() {
		return propagateChargingState;
	}

	public void setPropagateChargingState(boolean val) {
		this.propagateChargingState = val;
	}
}
