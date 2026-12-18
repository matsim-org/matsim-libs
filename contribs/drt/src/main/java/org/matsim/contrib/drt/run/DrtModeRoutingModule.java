/*
 * *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2022 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** *
 */

package org.matsim.contrib.drt.run;

import java.net.URL;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Population;
import org.matsim.contrib.drt.estimator.DrtEstimator;
import org.matsim.contrib.drt.estimator.EstimationRoutingModuleProvider;
import org.matsim.contrib.drt.optimizer.constraints.ConstraintSetChooser;
import org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsParams;
import org.matsim.contrib.drt.optimizer.constraints.SpatialConstraintSetChooser;
import org.matsim.contrib.drt.optimizer.constraints.DrtOptimizationConstraintsSet;
import org.matsim.contrib.drt.routing.DefaultDrtRouteConstraintsCalculator;
import org.matsim.contrib.drt.routing.DefaultDrtRouteUpdater;
import org.matsim.contrib.drt.routing.DrtRouteConstraintsCalculator;
import org.matsim.contrib.drt.routing.DrtRouteCreator;
import org.matsim.contrib.drt.routing.DrtRouteUpdater;
import org.matsim.contrib.drt.routing.DrtStopFacility;
import org.matsim.contrib.drt.routing.DrtStopFacilityImpl;
import org.matsim.contrib.drt.routing.DrtStopNetwork;
import org.matsim.contrib.drt.routing.MinimumTripDistanceAccessEgressFacilityFinder;
import org.matsim.contrib.drt.routing.DrtPickupDropoffRestriction;
import org.matsim.contrib.drt.routing.PickupDropoffRestrictionAccessEgressFacilityFinder;
import org.matsim.contrib.drt.util.DumpDrtStopsAtEnd;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.contrib.dvrp.passenger.DvrpLoadFromTrip;
import org.matsim.contrib.dvrp.router.ClosestAccessEgressFacilityFinder;
import org.matsim.contrib.dvrp.router.DecideOnLinkAccessEgressFacilityFinder;
import org.matsim.contrib.dvrp.router.DefaultMainLegRouter;
import org.matsim.contrib.dvrp.router.DvrpModeRoutingModule.DefaultMainLegRouterProvider;
import org.matsim.contrib.dvrp.router.DvrpRoutingModule.AccessEgressFacilityFinder;
import org.matsim.contrib.dvrp.router.DvrpRoutingModuleProvider;
import org.matsim.contrib.dvrp.router.TimeDependentAccessEgressFacilityFinder;
import org.matsim.contrib.dvrp.run.AbstractDvrpModeModule;
import org.matsim.contrib.dvrp.run.DvrpMode;
import org.matsim.contrib.dvrp.run.DvrpModes;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.modal.ModalProviders;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.collections.QuadTrees;
import org.matsim.pt.transitSchedule.api.TransitScheduleReader;
import org.matsim.utils.gis.shp2matsim.ShpGeometryUtils;

import com.google.common.collect.ImmutableMap;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.google.inject.TypeLiteral;
import com.google.inject.multibindings.OptionalBinder;

/**
 * This is a DRT-customised version of DvrpModeRoutingModule
 *
 * @author Michal Maciejewski (michalm)
 */
public class DrtModeRoutingModule extends AbstractDvrpModeModule {
	// AbstractDvrpModeModule AbstractModalModule, which provides bindModal et al.  AbstractDvrpModeModule gets rid of the generics of AbstractModalModule.

	private final DrtConfigGroup drtCfg;

	public DrtModeRoutingModule(DrtConfigGroup drtCfg) {
		super(drtCfg.getMode());
		this.drtCfg = drtCfg;
	}

	@Override
	public void install() {

		switch (drtCfg.getSimulationType()){
			case fullSimulation -> addRoutingModuleBinding(getMode()).toProvider(new DvrpRoutingModuleProvider(getMode()));// not singleton
			case estimateAndTeleport -> addRoutingModuleBinding(getMode()).toProvider(new EstimationRoutingModuleProvider(getMode()));// not singleton
		}
		// (this is the normal routing module binding)

		modalMapBinder(DvrpRoutingModuleProvider.Stage.class, RoutingModule.class).addBinding(
						DvrpRoutingModuleProvider.Stage.MAIN)
				.toProvider(new DefaultMainLegRouterProvider(getMode()));// not singleton
		// this seems to bind an enum.  maybe more heavyweight than necessary?

		bindModal(DefaultMainLegRouter.RouteCreator.class).toProvider(
				new DrtRouteCreatorProvider(drtCfg));// not singleton
		// this is used in DvrpModeRoutingModule (recruited by the DvrpRoutingModuleProvider above)

		// the GIS file is read once here and shared with everything that needs the served area (the stop network, the
		// request validator and the analysis and rebalancing zone systems)
		OptionalBinder<DrtServiceAreas> serviceAreasBinder = OptionalBinder.newOptionalBinder(binder(),
				modalKey(DrtServiceAreas.class));
		DrtServiceAreas.createIfConfigured(getConfig(), drtCfg)
				.ifPresent(serviceAreas -> serviceAreasBinder.setBinding().toInstance(serviceAreas));

		// shared by the routing (finder), the QSim (request validator) and the rebalancing zone system, so the GIS file
		// is read only once
		OptionalBinder<DrtPickupDropoffRestriction> pickupDropoffRestrictionBinder = OptionalBinder.newOptionalBinder(
				binder(), modalKey(DrtPickupDropoffRestriction.class));
		Optional<DrtPickupDropoffRestriction> pickupDropoffRestriction = drtCfg.getPickupDropoffRestrictionParams()
				.map(params -> DrtPickupDropoffRestriction.create(getConfig(), params));
		pickupDropoffRestriction.ifPresent(
				restriction -> pickupDropoffRestrictionBinder.setBinding().toInstance(restriction));

		bindModal(DrtStopNetwork.class).toProvider(new DrtStopNetworkProvider(getConfig(), drtCfg)).asEagerSingleton();
		// yyyy possibly not used for door2door; try to move inside the corresponding switch statement below.  kai, feb'24

		// with service area polygons the stops (and their stop networks) are derived, so they are worth dumping as well
		if(drtCfg.getOperationalScheme() == DrtConfigGroup.OperationalScheme.stopbased || DrtServiceAreas.isConfigured(drtCfg)) {
			bindModal(DumpDrtStopsAtEnd.class).toProvider(modalProvider(
					getter -> new DumpDrtStopsAtEnd(
							this.getMode(),
							getter.getModal(DrtStopNetwork.class),
							getter.get(OutputDirectoryHierarchy.class)
					))
			).asEagerSingleton();

			addControllerListenerBinding().toProvider(modalProvider(
					getter -> getter.getModal(DumpDrtStopsAtEnd.class)
			));
		}

		bindModal(DrtRouteConstraintsCalculator.class).toProvider(modalProvider(getter -> new DefaultDrtRouteConstraintsCalculator(
				drtCfg, getter.getModal(ConstraintSetChooser.class)))).in(Singleton.class);
		DrtOptimizationConstraintsParams constraintsParams = drtCfg.addOrGetDrtOptimizationConstraintsParams();
		DrtOptimizationConstraintsSet optimizationConstraintsSet = constraintsParams.addOrGetDefaultDrtOptimizationConstraintsSet();
		constraintsParams.getSpatialConstraintSetChooserParams().ifPresentOrElse(
				spatialParams -> bindModal(ConstraintSetChooser.class).toProvider(modalProvider(
						getter -> SpatialConstraintSetChooser.create(spatialParams, constraintsParams,
								getter.getModal(Network.class), getConfig().getContext(),
								getConfig().global().getCoordinateSystem()))).in(Singleton.class),
				() -> bindModal(ConstraintSetChooser.class).toProvider(
						() -> (departureTime, accessActLink, egressActLink, person, tripAttributes)
								-> Optional.of(optimizationConstraintsSet)
				).in(Singleton.class));

		if (drtCfg.getServiceRegimesParams().isPresent()) {
			bindModal(DrtServiceRegimes.class).toProvider(modalProvider(
					getter -> new DrtServiceRegimes(drtCfg.getServiceRegimesParams().orElseThrow(),
							getter.getModal(DrtStopNetwork.class)))).asEagerSingleton();

			// the service time is enforced by the composite finder, hence the delegates stay unaware of time
			bindModal(AccessEgressFacilityFinder.class).toProvider(modalProvider(getter -> {
				Network network = getter.get(Network.class);
				Function<DrtServiceRegimes.Regime, AccessEgressFacilityFinder> delegateFactory;
				if (drtCfg.getOperationalScheme() == DrtConfigGroup.OperationalScheme.door2door) {
					// door2door has no stops, so all regimes share one delegate and only the time restricts
					var door2doorFinder = new DecideOnLinkAccessEgressFacilityFinder(network);
					delegateFactory = regime -> door2doorFinder;
				} else {
					var maxWalkDistance = maxWalkDistance(getter.getModal(ConstraintSetChooser.class),
							optimizationConstraintsSet, network);
					var maxStopCandidates = maxStopCandidates(getter.getModal(ConstraintSetChooser.class),
							optimizationConstraintsSet, network);
					delegateFactory = regime -> new ClosestAccessEgressFacilityFinder(maxWalkDistance,
							maxStopCandidates, optimizationConstraintsSet.getMaxWalkDistance(), network,
							QuadTrees.createQuadTree(regime.stops()));
				}
				List<TimeDependentAccessEgressFacilityFinder.TimeWindow> timeWindows = getter.getModal(
								DrtServiceRegimes.class)
						.getRegimes()
						.stream()
						.map(regime -> new TimeDependentAccessEgressFacilityFinder.TimeWindow(
								regime.startTime().orElse(Double.NEGATIVE_INFINITY),
								regime.endTime().orElse(Double.POSITIVE_INFINITY), delegateFactory.apply(regime)))
						.toList();
				return withPickupDropoffRestriction(withMinimumTripDistance(new TimeDependentAccessEgressFacilityFinder(timeWindows),
						getter.getModal(ConstraintSetChooser.class), optimizationConstraintsSet, network),
						pickupDropoffRestriction, network);
			})).asEagerSingleton();
		} else {
			switch(drtCfg.getOperationalScheme()){
				case door2door -> bindModal( AccessEgressFacilityFinder.class ).toProvider(
													       modalProvider( getter -> withPickupDropoffRestriction( withMinimumTripDistance(
															       new DecideOnLinkAccessEgressFacilityFinder( getter.getModal( Network.class ) ),
															       getter.getModal( ConstraintSetChooser.class ), optimizationConstraintsSet,
															       getter.getModal( Network.class ) ),
															       pickupDropoffRestriction, getter.get( Network.class ) ) ) )
											       .asEagerSingleton();
				case stopbased, serviceAreaBased -> {
					bindModal( AccessEgressFacilityFinder.class ).toProvider( modalProvider(
							getter -> {
								Network network = getter.get( Network.class );
								ConstraintSetChooser constraintSetChooser = getter.getModal( ConstraintSetChooser.class );
								return withPickupDropoffRestriction( withMinimumTripDistance( new ClosestAccessEgressFacilityFinder(
										// maxWalkDistance is a property of the constraints set, and which constraints set applies
										// is decided per trip by the ConstraintSetChooser (as in DefaultDrtRouteConstraintsCalculator)
										maxWalkDistance( constraintSetChooser, optimizationConstraintsSet, network ),
										maxStopCandidates( constraintSetChooser, optimizationConstraintsSet, network ),
										optimizationConstraintsSet.getMaxWalkDistance(),
															     network,
															     QuadTrees.createQuadTree( getter.getModal( DrtStopNetwork.class ).getDrtStops().values() ) ),
										constraintSetChooser, optimizationConstraintsSet, network ),
										pickupDropoffRestriction, network );
							} ) )
										     .asEagerSingleton();
				}
				default -> throw new IllegalStateException( "Unexpected value: " + drtCfg.getOperationalScheme());
			}
		}

		// this is, we think, updating the max travel time based on congested travel time and the alpha-beta thing:
		// (yyyy have same problem in Ride mode but do not address it there)
		bindModal(DrtRouteUpdater.class).toProvider(new ModalProviders.AbstractProvider<>(getMode(), DvrpModes::mode) {
			@Inject
			private Population population;

			@Inject
			private Config config;

			@Override
			public DefaultDrtRouteUpdater get() {
				var network = getModalInstance(Network.class);
				var routeCreatorProvider = getModalProvider(DefaultMainLegRouter.RouteCreator.class);
				DrtEstimator drtEstimator = drtCfg.getSimulationType() == DrtConfigGroup.SimulationType.estimateAndTeleport?
					getModalInstance(DrtEstimator.class) : null;
				return new DefaultDrtRouteUpdater(drtCfg, network, population, config, routeCreatorProvider::get, drtEstimator);
			}
		}).asEagerSingleton();

		// this binds the above as a controler listener:
		addControllerListenerBinding().to(modalKey(DrtRouteUpdater.class));

	}

	/**
	 * Asks the {@link ConstraintSetChooser} which constraints set applies to the trip at hand and returns its
	 * {@code maxWalkDistance}. The chooser is asked with the access and egress <b>stop</b> links, which is consistent
	 * with {@link DrtRouteCreator}, where the chooser also sees the stop links and not the activity links.
	 */
	public static ClosestAccessEgressFacilityFinder.MaxAccessEgressDistance maxWalkDistance(
			ConstraintSetChooser constraintSetChooser, DrtOptimizationConstraintsSet defaultConstraintsSet,
			Network network) {
		return (request, accessFacility, egressFacility) -> constraintSetChooser.chooseConstraintSet(
						request.getDepartureTime(), network.getLinks().get(accessFacility.getLinkId()),
						network.getLinks().get(egressFacility.getLinkId()), request.getPerson(), request.getAttributes())
				.orElse(defaultConstraintsSet)
				.getMaxWalkDistance();
	}

	/**
	 * Asks the {@link ConstraintSetChooser} which constraints set applies to the trip at hand and returns its
	 * {@code minimumTripDistance}. As in {@link #maxWalkDistance}, the chooser is asked with the access and egress
	 * <b>stop</b> links.
	 */
	public static MinimumTripDistanceAccessEgressFacilityFinder.MinimumTripDistance minimumTripDistance(
			ConstraintSetChooser constraintSetChooser, DrtOptimizationConstraintsSet defaultConstraintsSet,
			Network network) {
		return (request, accessFacility, egressFacility) -> constraintSetChooser.chooseConstraintSet(
						request.getDepartureTime(), network.getLinks().get(accessFacility.getLinkId()),
						network.getLinks().get(egressFacility.getLinkId()), request.getPerson(), request.getAttributes())
				.orElse(defaultConstraintsSet)
				.getMinimumTripDistance();
	}

	/**
	 * @return true if any constraints set of the mode defines a positive minimum trip distance
	 */
	public static boolean isMinimumTripDistanceConfigured(DrtConfigGroup drtCfg) {
		return drtCfg.addOrGetDrtOptimizationConstraintsParams()
				.getDrtOptimizationConstraintsSets()
				.stream()
				.anyMatch(constraintsSet -> constraintsSet.getMinimumTripDistance() > 0);
	}

	/**
	 * Wraps the finder so that it refuses too short trips. Without a positive minimum trip distance in any constraints
	 * set, the finder is returned unchanged, so the default behaviour is not affected.
	 */
	private AccessEgressFacilityFinder withMinimumTripDistance(AccessEgressFacilityFinder finder,
			ConstraintSetChooser constraintSetChooser, DrtOptimizationConstraintsSet defaultConstraintsSet,
			Network network) {
		if (!isMinimumTripDistanceConfigured(drtCfg)) {
			return finder;
		}
		return new MinimumTripDistanceAccessEgressFacilityFinder(finder,
				minimumTripDistance(constraintSetChooser, defaultConstraintsSet, network), network);
	}

	/**
	 * The maximum number of stop candidates, taken from the constraints set chosen for the trip (like
	 * {@link #maxWalkDistance}).
	 */
	public static ClosestAccessEgressFacilityFinder.MaxStopCandidates maxStopCandidates(
			ConstraintSetChooser constraintSetChooser, DrtOptimizationConstraintsSet defaultConstraintsSet,
			Network network) {
		return (request, accessFacility, egressFacility) -> constraintSetChooser.chooseConstraintSet(
						request.getDepartureTime(), network.getLinks().get(accessFacility.getLinkId()),
						network.getLinks().get(egressFacility.getLinkId()), request.getPerson(), request.getAttributes())
				.orElse(defaultConstraintsSet)
				.getMaxStopCandidates();
	}

	/**
	 * Wraps the finder so that it refuses trips violating the pickup/dropoff restriction. Without a
	 * {@link DrtPickupDropoffRestrictionParams}, the finder is returned unchanged, so the default behaviour is not
	 * affected.
	 */
	private static AccessEgressFacilityFinder withPickupDropoffRestriction(AccessEgressFacilityFinder finder,
			Optional<DrtPickupDropoffRestriction> restriction, Network network) {
		return restriction.<AccessEgressFacilityFinder>map(
				r -> new PickupDropoffRestrictionAccessEgressFacilityFinder(finder, r, network)).orElse(finder);
	}

	private static class DrtRouteCreatorProvider extends ModalProviders.AbstractProvider<DvrpMode, DrtRouteCreator> {
		private final LeastCostPathCalculatorFactory leastCostPathCalculatorFactory;

		private final DrtConfigGroup drtCfg;

		private DrtRouteCreatorProvider(DrtConfigGroup drtCfg) {
			super(drtCfg.getMode(), DvrpModes::mode);
			this.drtCfg = drtCfg;
			leastCostPathCalculatorFactory = new SpeedyALTFactory();
		}

		@Override
		public DrtRouteCreator get() {
			var travelTime = getModalInstance(TravelTime.class);
			return new DrtRouteCreator(drtCfg, getModalInstance(Network.class), leastCostPathCalculatorFactory,
					travelTime, getModalInstance(TravelDisutilityFactory.class),
					getModalInstance(DrtRouteConstraintsCalculator.class),
					getModalInstance(DvrpLoadFromTrip.class), getModalInstance(DvrpLoadType.class));
		}
	}

	private static class DrtStopNetworkProvider extends ModalProviders.AbstractProvider<DvrpMode, DrtStopNetwork> {

		private final DrtConfigGroup drtCfg;
		private final Config config;

		private DrtStopNetworkProvider(Config config, DrtConfigGroup drtCfg) {
			super(drtCfg.getMode(), DvrpModes::mode);
			this.drtCfg = drtCfg;
			this.config = config;
		}

		@Override
		public DrtStopNetwork get() {
			Optional<DrtServiceAreas> serviceAreas = getModalInstance(new TypeLiteral<Optional<DrtServiceAreas>>() {
			});
			switch (drtCfg.getOperationalScheme()) {
				case door2door:
					return ImmutableMap::of;
				case stopbased: {
					// the polygons only tag the transit stops, the inventory stays the one of the transit stop file
					DrtStopNetwork stopNetwork = createDrtStopNetworkFromTransitSchedule(config, drtCfg);
					return serviceAreas.map(areas -> areas.tag(stopNetwork)).orElse(stopNetwork);
				}
				case serviceAreaBased:
					// exactly one of the two area sources is set, see DrtConfigGroup.checkConsistency
					return serviceAreas.map(areas -> areas.createStopNetwork(getModalInstance(Network.class)))
							.orElseGet(() -> createDrtStopNetworkFromServiceArea(config, drtCfg,
									getModalInstance(Network.class)));
				default:
					throw new RuntimeException("Unsupported operational scheme: " + drtCfg.getOperationalScheme());
			}
		}
	}

	private static DrtStopNetwork createDrtStopNetworkFromServiceArea(Config config, DrtConfigGroup drtCfg,
			Network drtNetwork) {
		final List<PreparedGeometry> preparedGeometries = ShpGeometryUtils.loadPreparedGeometries(
				ConfigGroup.getInputFileURL(config.getContext(), drtCfg.getDrtServiceAreaShapeFile()));
		ImmutableMap<Id<DrtStopFacility>, DrtStopFacility> drtStops = drtNetwork.getLinks()
				.values()
				.stream()
				.filter(link -> ShpGeometryUtils.isCoordInPreparedGeometries(link.getToNode().getCoord(),
						preparedGeometries))
				.map(DrtStopFacilityImpl::createFromLink)
				.collect(ImmutableMap.toImmutableMap(DrtStopFacility::getId, f -> f));
		return () -> drtStops;
	}

	private static DrtStopNetwork createDrtStopNetworkFromTransitSchedule(Config config, DrtConfigGroup drtCfg) {
		URL url = ConfigGroup.getInputFileURL(config.getContext(), drtCfg.getTransitStopFile());
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new TransitScheduleReader(scenario).readURL(url);
		ImmutableMap<Id<DrtStopFacility>, DrtStopFacility> drtStops = scenario.getTransitSchedule()
				.getFacilities()
				.values()
				.stream()
				.map(DrtStopFacilityImpl::createFromFacility)
				.collect(ImmutableMap.toImmutableMap(DrtStopFacility::getId, f -> f));
		return () -> drtStops;
	}
}
