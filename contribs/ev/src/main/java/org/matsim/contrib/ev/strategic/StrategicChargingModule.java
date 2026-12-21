package org.matsim.contrib.ev.strategic;

import java.util.HashMap;
import java.util.Map;

import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.charging.ChargingPower;
import org.matsim.contrib.ev.discharging.DriveEnergyConsumption;
import org.matsim.contrib.ev.fleet.ElectricFleetSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.reservation.ChargerReservability;
import org.matsim.contrib.ev.reservation.ChargerReservationModule;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup.AlternativeSearchStrategy;
import org.matsim.contrib.ev.strategic.access.AnyChargerAccess;
import org.matsim.contrib.ev.strategic.access.AttributeBasedChargerAccess;
import org.matsim.contrib.ev.strategic.access.ChargerAccess;
import org.matsim.contrib.ev.strategic.access.SubscriptionRegistry;
import org.matsim.contrib.ev.strategic.analysis.ChargerTypeAnalysisListener;
import org.matsim.contrib.ev.strategic.analysis.ChargingPlanScoringListener;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysis;
import org.matsim.contrib.ev.strategic.analysis.ChargingTariffAnalysisListener;
import org.matsim.contrib.ev.strategic.analysis.PersonSocWriter;
import org.matsim.contrib.ev.strategic.estimation.ChargerWaitingTimeModule;
import org.matsim.contrib.ev.strategic.infrastructure.ChargerProvider;
import org.matsim.contrib.ev.strategic.infrastructure.DefaultChargerProvidersModule;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlansConverter;
import org.matsim.contrib.ev.strategic.power.DefaultPowerStrategy;
import org.matsim.contrib.ev.strategic.power.PowerInformation;
import org.matsim.contrib.ev.strategic.power.PowerStrategiesModule;
import org.matsim.contrib.ev.strategic.power.PowerStrategy;
import org.matsim.contrib.ev.strategic.propagation.ChargingStateStore;
import org.matsim.contrib.ev.strategic.replanning.StrategicChargingReplanningAlgorithm;
import org.matsim.contrib.ev.strategic.replanning.StrategicChargingReplanningStrategy;
import org.matsim.contrib.ev.strategic.replanning.innovator.ChargingInnovationParameters;
import org.matsim.contrib.ev.strategic.replanning.innovator.ChargingPlanCalculatorFactory;
import org.matsim.contrib.ev.strategic.replanning.innovator.ChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.ConstrainedChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.DefaultPowerStrategySelector;
import org.matsim.contrib.ev.strategic.replanning.innovator.EmptyChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.ChargerSelector;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.EnergyHelper;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.MinimalCostChargerSelector;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.RandomChargerSelector;
import org.matsim.contrib.ev.strategic.replanning.selector.BestChargingPlanSelector;
import org.matsim.contrib.ev.strategic.replanning.selector.ChargingPlanSelector;
import org.matsim.contrib.ev.strategic.replanning.selector.ExponentialChargingPlanSelector;
import org.matsim.contrib.ev.strategic.replanning.selector.RandomChargingPlanSelector;
import org.matsim.contrib.ev.strategic.scoring.ChargingPlanScoring;
import org.matsim.contrib.ev.strategic.scoring.ScoringTracker;
import org.matsim.contrib.ev.strategic.scoring.StrategicChargingScoringFunction;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffsModule;
import org.matsim.contrib.ev.strategic.v2g.V2GModule;
import org.matsim.contrib.ev.withinday.ChargingSlotFactory;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.contrib.ev.withinday.analysis.WithinDayChargingAnalysisHandler;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scoring.ScoringFunctionFactory;
import org.matsim.core.scoring.functions.CharyparNagelScoringFunctionFactory;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.Vehicles;

import com.google.inject.Key;
import com.google.inject.Provider;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.name.Named;
import com.google.inject.name.Names;

/**
 * Main entry-point for startegic electric vehicle charging.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class StrategicChargingModule extends AbstractModule {
	static public final String MODE_BINDING = "ev:strategic";

	static public final String ACTIVE_INNOVATOR = "active_innovator";

	@Override
	public void install() {
		WithinDayEvConfigGroup withinDayConfig = WithinDayEvConfigGroup.get(getConfig());

		install(new DefaultChargerProvidersModule());
		
		StrategicChargingQSimModule qsimModule = new StrategicChargingQSimModule();
		qsimModule.setConfig(getConfig());
		installOverridingQSimModule(qsimModule);
		
		bind(FallbackEndTimeWarning.class).in(Singleton.class);

		addPlanStrategyBinding(StrategicChargingReplanningStrategy.STRATEGY)
			.toProvider(StrategicChargingReplanningStrategy.class);

		addControllerListenerBinding().to(ChargerTypeAnalysisListener.class);
		addEventHandlerBinding().to(ChargerTypeAnalysisListener.class);

		bind(Key.get(TravelTime.class, Names.named(MODE_BINDING)))
			.to(Key.get(TravelTime.class, Names.named(withinDayConfig.getCarMode())));

		StrategicChargingConfigGroup chargingConfig = StrategicChargingConfigGroup.get(getConfig());
		
		if (chargingConfig.getPropagateChargingState()) {
			bind(ChargingStateStore.class).in(Singleton.class);
		}

		switch (chargingConfig.getSelectionStrategy()) {
			case Best:
				bind(ChargingPlanSelector.class).to(BestChargingPlanSelector.class);
				break;
			case Random:
				bind(ChargingPlanSelector.class).to(RandomChargingPlanSelector.class);
				break;
			case Exponential:
				bind(ChargingPlanSelector.class).to(ExponentialChargingPlanSelector.class);
				break;
			default:
				throw new IllegalStateException();
		}

		ChargingInnovationParameters innovation = chargingConfig.getInnovationParameters();

		if (innovation instanceof RandomChargingPlanInnovator.Parameters) {
			bind(ChargingPlanInnovator.class).to(RandomChargingPlanInnovator.class);
		} else if (innovation == null) {
			bind(ChargingPlanInnovator.class).to(EmptyChargingPlanInnovator.class);
		} else {
			throw new IllegalStateException("Unknown innovation parameters: " + innovation.getClass());
		}

		if (innovation.getConstraintIterations() > 0) {
			bind(Key.get(ChargingPlanInnovator.class, Names.named(ACTIVE_INNOVATOR)))
				.to(ConstrainedChargingPlanInnovator.class);
		} else {
			bind(Key.get(ChargingPlanInnovator.class, Names.named(ACTIVE_INNOVATOR)))
				.to(ChargingPlanInnovator.class);
		}

		addControllerListenerBinding().to(ChargingPlanScoring.class);
		addControllerListenerBinding().to(ChargingPlanScoringListener.class);
		bind(ChargingTariffAnalysisListener.class).in(Singleton.class);
		addControllerListenerBinding().to(ChargingTariffAnalysisListener.class);

		if (chargingConfig.getChargerSelector().equals(RandomChargerSelector.NAME)) {
			bind(ChargerSelector.Factory.class).to(RandomChargerSelector.Factory.class);
		} else if (chargingConfig.getChargerSelector().equals(MinimalCostChargerSelector.NAME)) {
			bind(ChargerSelector.Factory.class).to(MinimalCostChargerSelector.Factory.class);
		}

		if (chargingConfig.getChargingScoreWeight() != 0.0) {
			bind(ScoringFunctionFactory.class).to(StrategicChargingScoringFunction.Factory.class).in(Singleton.class);
		}

		addAttributeConverterBinding(ChargingPlans.class).to(ChargingPlansConverter.class);

		bind(ChargerAccess.class).to(AttributeBasedChargerAccess.class);

		install(new ChargerReservationModule(
			chargingConfig.getOnlineSearchStrategy().equals(AlternativeSearchStrategy.ReservationBased)));

		addControllerListenerBinding().to(PersonSocWriter.class);

		install(new PowerStrategiesModule());
		install(new ChargingTariffsModule());

		bind(RandomChargingPlanInnovator.PowerStrategySelector.class).to(DefaultPowerStrategySelector.class);

		bind(ChargingSlotFactory.class).to(StrategicChargingSlotFactory.class);

		install(new V2GModule());

		install(new ChargerWaitingTimeModule());
	}

	@Provides
	@Singleton
	ChargingPlansConverter provideChargingPlansConverter(
			Map<String, Class<? extends PowerInformation>> powerInformationTypes) {
		return new ChargingPlansConverter(powerInformationTypes);
	}

	@Provides
	@Singleton
	ChargingPlanScoring provideChargingPlanScoring(EventsManager eventsManager, Population population, Network network,
	                                               TimeInterpretation timeInterpretation, ElectricFleetSpecification fleet,
	                                               ChargingInfrastructureSpecification infrastructure,
	                                               ChargingTariffRegistry tariffRegistry,
	                                               StrategicChargingConfigGroup scConfig, WithinDayEvConfigGroup withinConfig, ScoringTracker tracker, EvConfigGroup evConfig,
	                                               ChargingTariffAnalysis analysis) {
		return new ChargingPlanScoring(eventsManager, population, network, timeInterpretation, fleet, infrastructure,
			tariffRegistry,
			scConfig.getScoringParameters(),
			withinConfig.getCarMode(), tracker, evConfig.getChargeTimeStep(), analysis);
	}

	@Provides
	@Singleton
	ChargingTariffAnalysis provideChargingTariffAnalysis(StrategicChargingConfigGroup config, EvConfigGroup evConfig) {
		return new ChargingTariffAnalysis(config, evConfig.getChargeTimeStep());
	}

	@Provides
	@Singleton
	ScoringTracker provideScoringTracker(OutputDirectoryHierarchy outputHierarchy,
	                                     StrategicChargingConfigGroup config) {
		return new ScoringTracker(outputHierarchy, config.getScoreTrackingInterval());
	}

	@Provides
	StrategicChargingReplanningStrategy provideChargingPlanStrategy(
		Provider<StrategicChargingReplanningAlgorithm> algorithmProvider) {
		return new StrategicChargingReplanningStrategy(getConfig().global(), algorithmProvider);
	}

	@Provides
	StrategicChargingReplanningAlgorithm provideStrategicReplanningAlgorithm(ChargingPlanSelector selector,
	                                                                         @Named(ACTIVE_INNOVATOR) ChargingPlanInnovator creator, StrategicChargingConfigGroup config) {
		return new StrategicChargingReplanningAlgorithm(selector, creator, config.getSelectionProbability(),
			config.getMaximumChargingPlans());
	}

	@Provides
	BestChargingPlanSelector provideBestChargingPlanSelector() {
		return new BestChargingPlanSelector();
	}

	@Provides
	RandomChargingPlanSelector provideRandomChargingPlanSelector() {
		return new RandomChargingPlanSelector();
	}

	@Provides
	EmptyChargingPlanInnovator provideEmptyChargingPlanCreator() {
		return new EmptyChargingPlanInnovator();
	}

	@Provides
	ExponentialChargingPlanSelector provideExponentialPlanSelector(StrategicChargingConfigGroup config) {
		return new ExponentialChargingPlanSelector(config.getExponentialSelectionBeta());
	}

	@Provides
	RandomChargingPlanInnovator provideRandomChargingPlanCreator(ChargerProvider chargerProvider,
	                                                             Scenario scenario, StrategicChargingConfigGroup config, WithinDayEvConfigGroup withinConfig,
	                                                             TimeInterpretation timeInterpretation, ChargerSelector.Factory selectorFactory,
	                                                             ChargerReservability chargerReservability, ChargingInfrastructureSpecification infrastructure,
	                                                             ChargerAccess chargerAccess, RandomChargingPlanInnovator.PowerStrategySelector powerStrategySelector,
																 ChargingTariffRegistry tariffRegistry) {
		ChargingSlotFinder candidateFinder = new ChargingSlotFinder(scenario, withinConfig.getCarMode());
		return new RandomChargingPlanInnovator(chargerProvider, candidateFinder, timeInterpretation, config,
			(RandomChargingPlanInnovator.Parameters) config.getInnovationParameters(), selectorFactory,
			chargerReservability, infrastructure, chargerAccess, tariffRegistry, powerStrategySelector);
	}

	@Provides
	DefaultPowerStrategySelector provideDefaultPowerStrategySelector(Map<String, PowerStrategy> strategies, DefaultPowerStrategy defaultStrategy) {
		return new DefaultPowerStrategySelector(strategies, defaultStrategy);
	}

	@Provides
	ConstrainedChargingPlanInnovator provideConstrainedChargingPlanInnovator(
		ChargingPlanInnovator innovator,
		ElectricFleetSpecification electricFleetSpecification, ChargingPlanCalculatorFactory calculatorFactory,
		StrategicChargingConfigGroup sevcConfig,
		WithinDayEvConfigGroup wevcConfig) {
		ChargingInnovationParameters parameters = sevcConfig
			.getInnovationParameters();
		return new ConstrainedChargingPlanInnovator(innovator,
			electricFleetSpecification, calculatorFactory,
			parameters.getConstraintIterations(), wevcConfig.getCarMode(), parameters.getConstraintErrorMode(),
			parameters.getConstraintFallbackBehavior());
	}

	@Provides
	@Singleton
	ChargingPlanCalculatorFactory provideChargingPlanCalculatorFactory(TimeInterpretation timeInterpretation,
	                                                                   Network network, @Named(MODE_BINDING) TravelTime travelTime,
	                                                                   ElectricFleetSpecification electricFleetSpecification,
	                                                                   ChargingInfrastructureSpecification chargingInfrastructureSpecification,
	                                                                   DriveEnergyConsumption.Factory driveEnergyConsumptionFactory, ChargingPower.Factory chargingPowerFactory,
	                                                                   StrategicChargingConfigGroup sevcConfig, WithinDayEvConfigGroup wevcConfig,
	                                                                   QSimConfigGroup qsimConfig) {
		return new ChargingPlanCalculatorFactory(timeInterpretation, network, travelTime, electricFleetSpecification,
			chargingInfrastructureSpecification, driveEnergyConsumptionFactory, chargingPowerFactory,
			1.0, sevcConfig.getPlanningEndTime(qsimConfig), wevcConfig.getCarMode());
	}

	@Provides
	@Singleton
	ChargerTypeAnalysisListener provideChargerTypeAnalysisListener(OutputDirectoryHierarchy outputHierarchy,
	                                                               ChargingInfrastructureSpecification infrastructure, EventsManager eventsManager,
	                                                               WithinDayChargingAnalysisHandler analysisHandler) {
		return new ChargerTypeAnalysisListener(outputHierarchy, infrastructure, analysisHandler, eventsManager);
	}

	@Provides
	@Singleton
	ChargingPlanScoringListener provideChargingPlanScoringListener(Population population,
	                                                               OutputDirectoryHierarchy outputHierarchy) {
		return new ChargingPlanScoringListener(population, outputHierarchy);
	}

	@Provides
	@Singleton
	StrategicChargingScoringFunction.Factory provideStrategicChargingScoringFunction(Scenario scenario,
	                                                                                  WithinDayEvConfigGroup withinDayConfig, StrategicChargingConfigGroup chargingConfig,
	                                                                                  ChargingPlanScoring chargingScoring) {
		CharyparNagelScoringFunctionFactory delegate = new CharyparNagelScoringFunctionFactory(scenario);
		return new StrategicChargingScoringFunction.Factory(delegate, chargingScoring,
			chargingConfig.getChargingScoreWeight());
	}

	@Provides
	@Singleton
	AnyChargerAccess provideAnyChargerAccess() {
		return new AnyChargerAccess();
	}

	@Provides
	@Singleton
	AttributeBasedChargerAccess provideAttributeBasedChargerAccess(SubscriptionRegistry subscriptionRegistry) {
		return new AttributeBasedChargerAccess(subscriptionRegistry);
	}

	@Provides
	@Singleton
	SubscriptionRegistry provideSubscriptionRegistry() {
		return new SubscriptionRegistry();
	}

	@Provides
	@Singleton
	RandomChargerSelector.Factory provideRandomChargerSelectorFactory(ChargingTariffRegistry tariffRegistry) {
		return new RandomChargerSelector.Factory(tariffRegistry);
	}

	@Provides
	@Singleton
	MinimalCostChargerSelector.Factory provideMinimalCostChargerSelectorFactory(ChargingTariffRegistry tariffRegistry,
	                                                                            WithinDayEvConfigGroup config, TimeInterpretation timeInterpretation,
	                                                                            @Named(MODE_BINDING) TravelTime travelTime, Network network,
	                                                                            DriveEnergyConsumption.Factory driveFactory,
	                                                                            ChargingPower.Factory chargingFactory,
	                                                                            Vehicles vehicles, ElectricFleetSpecification fleet) {
		EnergyHelper.Factory energyFactory = new EnergyHelper.Factory(timeInterpretation, travelTime, network,
			driveFactory, chargingFactory, vehicles, fleet, config.getCarMode());
		return new MinimalCostChargerSelector.Factory(energyFactory, tariffRegistry);
	}

	@Provides
	@Singleton
	PersonSocWriter providePersonSocWriter(Population population, OutputDirectoryHierarchy outputDirectoryHierarchy,
	                                      ControllerConfigGroup controllerConfig) {
		return new PersonSocWriter(population, outputDirectoryHierarchy, controllerConfig.getCompressionType());
	}

	@Provides
	@Singleton
	StrategicChargingSlotFactory provideStrategicChargingSlotFactory() {
		return new StrategicChargingSlotFactory();
	}
}
