package org.matsim.contrib.roadpricing;

import java.util.Map;

import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.router.DefaultRoutingModules;
import org.matsim.core.router.MultimodalLinkChooser;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.SingleModeNetworksCache;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.timing.TimeInterpretation;

import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.name.Named;

/**
 * Custom router which routes on the network of the given mode, but uses a custom
 * {@link TravelDisutility} which does *not* contain area tolls.
 * The *regular* router of the mode gets a {@link TravelDisutility} which makes
 * links with area tolls prohibitively expensive, and {@link PlansCalcRouteWithTollOrNot} uses
 * this setup to calculate a best response plan (with paid toll or not).
 * <p>
 * TODO I'm sure this can be made easier and more flexible (michaz 2016)
 */
class RoadPricingNetworkRouting implements Provider<RoutingModule> {

	@Inject
	Map<String, TravelTime> travelTimes;

	@Inject
	Map<String, TravelDisutilityFactory> travelDisutilityFactory;

	@Inject
	SingleModeNetworksCache singleModeNetworksCache;

	@Inject
	RoutingConfigGroup routingConfigGroup;

	@Inject
	Scenario scenario;

	@Inject
	LeastCostPathCalculatorFactory leastCostPathCalculatorFactory;

	@Inject
	@Named(TransportMode.walk)
	Provider<RoutingModule> walkRouter;

	@Inject
	TimeInterpretation timeInterpretation;

	@Inject
	MultimodalLinkChooser multimodalLinkChooser;

	private final String mode;

	RoadPricingNetworkRouting(String mode) {
		this.mode = mode;
	}

	@Override
	public RoutingModule get() {
		Network network = this.singleModeNetworksCache.getOrCreateSingleModeNetwork(this.mode);
		TravelDisutilityFactory disutilityFactory = this.travelDisutilityFactory.get(PlansCalcRouteWithTollOrNot.getModeWithPaidToll(this.mode));
		TravelTime travelTime = this.travelTimes.get(this.mode);
		LeastCostPathCalculator routeAlgo = this.leastCostPathCalculatorFactory.createPathCalculator(
			network, disutilityFactory.createTravelDisutility(travelTime), travelTime);
		if (this.routingConfigGroup.getAccessEgressType().equals(RoutingConfigGroup.AccessEgressType.none)) {
			return DefaultRoutingModules.createPureNetworkRouter(this.mode, this.scenario.getPopulation().getFactory(), this.scenario, network, routeAlgo);
		}
		// walk does not need another router for access and egress
		RoutingModule accessEgressRouter = this.mode.equals(TransportMode.walk) ? null : this.walkRouter.get();
		return DefaultRoutingModules.createAccessEgressNetworkRouter(this.mode, routeAlgo, this.scenario, network, accessEgressRouter,
			this.timeInterpretation, this.multimodalLinkChooser);
	}
}
