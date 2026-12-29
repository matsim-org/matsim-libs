package org.matsim.contrib.roadpricing;

import java.net.URL;

import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.costcalculators.RandomizingTimeDistanceTravelDisutilityFactory;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;

import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;

/**
 * Simulates the tolls of the {@link RoadPricingSchemes} in the scenario. If there are none, they are read from the file specified in the
 * {@link RoadPricingConfigGroup}. Use {@link RoadPricingUtils#setTollCosts} to customize the tolls.
 * <p>
 * It is also possible to pass the schemes to the constructor. This is an error if the scenario contains different ones, as those would
 * be ignored.
 * <p>
 * The tolls have to be paid by all vehicles, except transit vehicles (see {@link RoadPricingConfigGroup}). Therefore, this module replaces the travel disutility for the routing of all network modes.
 * Custom travel disutilities bound by modules that are added earlier have no effect for these modes.
 * <p>
 * Use the strategy "ReRouteAreaToll" to let agents choose between paying an area toll and avoiding the area. All other strategies
 * avoid the area.
 */
public final class RoadPricingModule extends AbstractModule {

	static final String RE_ROUTE_AREA_TOLL = "ReRouteAreaToll";

	private RoadPricingScheme scheme;
	private RoadPricingSchemes schemes;

	public RoadPricingModule() {	}

	/** @deprecated since 2026.12, use {@link RoadPricingUtils#setTollCosts} to customize the tolls. */
	@Deprecated(since = "2026.12")
	public RoadPricingModule( RoadPricingScheme scheme ) {
		this.scheme = scheme;
	}

	public RoadPricingModule( RoadPricingSchemes schemes ) {
		this.schemes = schemes;
	}

	@Override
	public void install() {
		ConfigUtils.addOrGetModule(getConfig(), RoadPricingConfigGroup.class);

		bind(RoadPricingSchemes.class).toProvider(new SchemesProvider(this.scheme, this.schemes)).in(Singleton.class);
		bind(TollCosts.class).toProvider(new TollCostsProvider(this.scheme, this.schemes)).in(Singleton.class);

		for (String mode : getConfig().routing().getNetworkModes()) {
			// add the toll to the routing disutility.  also includes "randomizing":
			addTravelDisutilityFactoryBinding(mode).toProvider(new TravelDisutilityFactoryProvider(mode, true));

			// the alternative for ReRouteAreaToll, where the area toll is paid
			String modeWithPaidToll = PlansCalcRouteWithTollOrNot.getModeWithPaidToll(mode);
			addTravelDisutilityFactoryBinding(modeWithPaidToll).toProvider(new TravelDisutilityFactoryProvider(mode, false));
			addRoutingModuleBinding(modeWithPaidToll).toProvider(new RoadPricingNetworkRouting(mode));
		}
		addPlanStrategyBinding(RE_ROUTE_AREA_TOLL).toProvider(ReRouteAreaToll.class);

		// this is what makes the mobsim compute tolls and generate money events
		addControllerListenerBinding().to(RoadPricingControllerListener.class);
	}

	private static final class SchemesProvider implements Provider<RoadPricingSchemes> {
		private final RoadPricingScheme scheme;
		private final RoadPricingSchemes schemes;
		@Inject
		private Scenario scenario;

		private SchemesProvider(RoadPricingScheme scheme, RoadPricingSchemes schemes) {
			this.scheme = scheme;
			this.schemes = schemes;
		}

		@Override
		public RoadPricingSchemes get() {
			RoadPricingSchemes scenarioSchemes = RoadPricingUtils.addOrGetRoadPricingSchemes(this.scenario);
			boolean hasCustomTollCosts = RoadPricingUtils.hasCustomTollCosts(this.scenario);
			if (this.schemes != null || this.scheme != null) {
				boolean isSame = this.schemes == scenarioSchemes || !hasCustomTollCosts
					&& scenarioSchemes.getTollSchemes().values().stream().allMatch(s -> this.scheme != null && isSameOrBasedOn(this.scheme, s));
				if (!isSame) {
					throw new IllegalStateException("The tolls of the scenario would be ignored, because different road pricing schemes were passed"
						+ " to the RoadPricingModule. Please add all toll schemes to RoadPricingUtils.addOrGetRoadPricingSchemes(scenario) and use"
						+ " the RoadPricingModule without arguments. Toll schemes of the scenario: " + scenarioSchemes.getTollSchemes().keySet());
				}
				return this.schemes != null ? this.schemes : scenarioSchemes;
			}
			if (scenarioSchemes.getTollSchemes().isEmpty() && !hasCustomTollCosts) {
				String filename = ConfigUtils.addOrGetModule(this.scenario.getConfig(), RoadPricingConfigGroup.class).getTollLinksFile();
				if (filename == null) {
					throw new RuntimeException("Road pricing inserted but neither toll links file nor RoadPricingSchemes given.  "
							+ "Such an execution path is not allowed.  If you want a base case without toll, "
							+ "construct a zero toll file and insert that. ");
				}
				URL url = ConfigGroup.getInputFileURL(this.scenario.getConfig().getContext(), filename);
				new MatsimRoadPricingReader(scenarioSchemes).readURL(url);
			}
			return scenarioSchemes;
		}

		/** Custom schemes, e.g. {@link RoadPricingSchemeUsingTollFactor}, have the same name as the scheme they are based on. */
		private static boolean isSameOrBasedOn(RoadPricingScheme scheme, RoadPricingScheme scenarioScheme) {
			return scheme == scenarioScheme
				|| !(scheme instanceof RoadPricingSchemes.TollScheme) && String.valueOf(scheme.getName()).equals(scenarioScheme.getName());
		}
	}

	private static final class TollCostsProvider implements Provider<TollCosts> {
		private final RoadPricingScheme scheme;
		private final RoadPricingSchemes schemes;
		@Inject
		private Scenario scenario;
		@Inject
		private RoadPricingSchemes loadedSchemes; // makes sure that the schemes are checked and loaded first

		private TollCostsProvider(RoadPricingScheme scheme, RoadPricingSchemes schemes) {
			this.scheme = scheme;
			this.schemes = schemes;
		}

		@Override
		public TollCosts get() {
			if (this.scheme != null) {
				return RoadPricingUtils.asTollCosts(this.scheme);
			}
			return this.schemes != null && !RoadPricingUtils.hasCustomTollCosts(this.scenario)
				? new SchemeTollCosts(this.schemes) : RoadPricingUtils.getTollCosts(this.scenario);
		}
	}

	/** Adds the tolls to the default travel disutility of the given mode. */
	private static final class TravelDisutilityFactoryProvider implements Provider<TravelDisutilityFactory> {
		private final String mode;
		private final boolean avoidAreaTolls;
		@Inject
		private Config config;
		@Inject
		private TollCosts tollCosts;

		private TravelDisutilityFactoryProvider(String mode, boolean avoidAreaTolls) {
			this.mode = mode;
			this.avoidAreaTolls = avoidAreaTolls;
		}

		@Override
		public TravelDisutilityFactory get() {
			TravelDisutilityFactory defaultFactory = new RandomizingTimeDistanceTravelDisutilityFactory(this.mode, this.config);
			return new RoadPricingTravelDisutilityFactory(defaultFactory, this.tollCosts, this.config, this.avoidAreaTolls);
		}
	}
}
