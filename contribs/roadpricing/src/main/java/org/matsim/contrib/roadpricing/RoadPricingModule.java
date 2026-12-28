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
 * Simulates the tolls of {@link RoadPricingSchemes}, or of a custom implementation of {@link RoadPricingScheme}. They are taken from
 * the first of the following sources that is available:
 * <ol>
 *   <li>the constructor</li>
 *   <li>the {@link RoadPricingSchemes} of the scenario (see {@link RoadPricingUtils#addOrGetRoadPricingSchemes})</li>
 *   <li>the file specified in the {@link RoadPricingConfigGroup}</li>
 * </ol>
 * It is an error to pass schemes to the constructor if the scenario contains different ones, as those would be ignored.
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

	/* For the time being this has to be public, otherwise the roadpricing TollFactor
	cannot be considered, rendering integration tests useless, JWJ Jan'20 */
	public RoadPricingModule( RoadPricingScheme scheme ) {
		this.scheme = scheme;
	}

	public RoadPricingModule( RoadPricingSchemes schemes ) {
		this.schemes = schemes;
	}

	@Override
	public void install() {
		ConfigUtils.addOrGetModule(getConfig(), RoadPricingConfigGroup.class);

		bind(LinkTolls.class).toProvider(new LinkTollsProvider(scheme, schemes)).in(Singleton.class);
		// not used by this module, but custom code can get the schemes by injection
		bind(RoadPricingSchemes.class).toProvider(RoadPricingSchemesProvider.class);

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

	private static final class LinkTollsProvider implements Provider<LinkTolls> {
		private final RoadPricingScheme scheme;
		private final RoadPricingSchemes schemes;
		@Inject
		private Config config;
		@Inject
		private Scenario scenario;

		private LinkTollsProvider(RoadPricingScheme scheme, RoadPricingSchemes schemes) {
			this.scheme = scheme;
			this.schemes = schemes;
		}

		@Override
		public LinkTolls get() {
			checkForConflictingSchemes();
			if (this.schemes != null) {
				return new LinkTolls(this.schemes);
			}
			if (this.scheme != null) {
				return LinkTolls.of(this.scheme);
			}
			RoadPricingSchemes scenarioSchemes = RoadPricingUtils.addOrGetRoadPricingSchemes(this.scenario);
			if (scenarioSchemes.getTollSchemes().isEmpty()) {
				String filename = ConfigUtils.addOrGetModule(this.config, RoadPricingConfigGroup.class).getTollLinksFile();
				if (filename == null) {
					throw new RuntimeException("Road pricing inserted but neither toll links file nor RoadPricingScheme given.  "
							+ "Such an execution path is not allowed.  If you want a base case without toll, "
							+ "construct a zero toll file and insert that. ");
				}
				URL url = ConfigGroup.getInputFileURL(this.config.getContext(), filename);
				new MatsimRoadPricingReader(scenarioSchemes).readURL(url);
			}
			return new LinkTolls(scenarioSchemes);
		}

		/** Makes sure that no toll schemes of the scenario are ignored because of the ones passed to the constructor. */
		private void checkForConflictingSchemes() {
			if (this.schemes == null && this.scheme == null) {
				return;
			}
			RoadPricingSchemes scenarioSchemes = (RoadPricingSchemes) this.scenario.getScenarioElement(RoadPricingSchemes.ELEMENT_NAME);
			if (scenarioSchemes == null || scenarioSchemes == this.schemes) {
				return;
			}
			for (RoadPricingScheme scenarioScheme : scenarioSchemes.getTollSchemes().values()) {
				if (this.schemes != null || !isSameOrBasedOn(this.scheme, scenarioScheme)) {
					throw new IllegalStateException("The toll scheme \"" + scenarioScheme.getName() + "\" of the scenario would be ignored, because different"
						+ " road pricing schemes were passed to the RoadPricingModule. Please add all toll schemes to"
						+ " RoadPricingUtils.addOrGetRoadPricingSchemes(scenario) and use the RoadPricingModule without arguments.");
				}
			}
		}

		/** Custom schemes, e.g. {@link RoadPricingSchemeUsingTollFactor}, have the same name as the scheme they are based on. */
		private static boolean isSameOrBasedOn(RoadPricingScheme scheme, RoadPricingScheme scenarioScheme) {
			return scheme == scenarioScheme
				|| !(scheme instanceof RoadPricingSchemes.TollScheme) && String.valueOf(scheme.getName()).equals(scenarioScheme.getName());
		}
	}

	private static final class RoadPricingSchemesProvider implements Provider<RoadPricingSchemes> {
		@Inject
		private LinkTolls linkTolls;

		@Override
		public RoadPricingSchemes get() {
			return this.linkTolls.getSchemes();
		}
	}

	/** Adds the tolls to the default travel disutility of the given mode. */
	private static final class TravelDisutilityFactoryProvider implements Provider<TravelDisutilityFactory> {
		private final String mode;
		private final boolean avoidAreaTolls;
		@Inject
		private Config config;
		@Inject
		private LinkTolls linkTolls;

		private TravelDisutilityFactoryProvider(String mode, boolean avoidAreaTolls) {
			this.mode = mode;
			this.avoidAreaTolls = avoidAreaTolls;
		}

		@Override
		public TravelDisutilityFactory get() {
			TravelDisutilityFactory defaultFactory = new RandomizingTimeDistanceTravelDisutilityFactory(this.mode, this.config);
			return new RoadPricingTravelDisutilityFactory(defaultFactory, this.linkTolls, this.config, this.avoidAreaTolls);
		}
	}
}
