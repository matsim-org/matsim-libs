/* *********************************************************************** *
 * project: org.matsim.*                                                   *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2013 by the members listed in the COPYING,        *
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
 * *********************************************************************** */

package org.matsim.contrib.accessibility;

import com.google.inject.Inject;
import com.google.inject.multibindings.MapBinder;
import com.google.inject.multibindings.OptionalBinder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.scoring.functions.ScoringParametersForPerson;
import org.matsim.core.scoring.functions.SubpopulationScoringParameters;
import org.matsim.contrib.accessibility.AccessibilityConfigGroup.AreaOfAccesssibilityComputation;
import org.matsim.contrib.accessibility.AccessibilityConfigGroup.MeasurePointGeometryProvision;
import org.matsim.contrib.accessibility.utils.GeoserverUpdater;
import org.matsim.contrib.drt.estimator.DrtEstimator;
import org.matsim.contrib.dvrp.router.DvrpRoutingModule;
import org.matsim.contrib.matrixbasedptrouter.utils.BoundingBox;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.listener.ControllerListener;
import org.matsim.core.gbl.Gbl;
import org.matsim.core.router.TripRouter;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacilitiesImpl;
import org.matsim.facilities.ActivityFacility;
import org.matsim.facilities.FacilitiesUtils;
import org.matsim.facilities.MatsimFacilitiesReader;

import com.google.inject.Provider;
import java.util.*;

/**
 * @author dziemke
 */
public final class AccessibilityModule extends AbstractModule {
	public static final String CONFIG_FILENAME_ACCESSIBILITY = "configUsedForAccessibilityComputation.xml";

	private static final Logger LOG = LogManager.getLogger(AccessibilityModule.class);

	private final List<DataExchangeInterface> dataListeners = new ArrayList<>() ;
	private ActivityFacilities measuringPoints;
	private Map<String, ActivityFacilities> additionalFacs = new TreeMap<>() ;
	private String activityType;
	private boolean pushing2Geoserver = false;
	private boolean createQGisOutput = false;

	@Override
	public void install() {

		OptionalBinder.newOptionalBinder(binder(), DrtEstimator.class);

		MapBinder.newMapBinder(binder(), String.class, DvrpRoutingModule.AccessEgressFacilityFinder.class);
		addControllerListenerBinding().toProvider(new AccessibilityControllerListenerProvider());
	}

	public final void setPushing2Geoserver(boolean pushing2Geoserver) {
		this.pushing2Geoserver = pushing2Geoserver;
	}

	public final void setCreateQGisOutput(boolean createQGisOutput) {
		this.createQGisOutput = createQGisOutput;
	}

	/**
	 * Adds a listener for the computed accessibilities. Despite the name, this also takes a {@link PersonDataExchangeInterface}:
	 * with {@link AccessibilityConfigGroup#isPersonBased()} all listeners must be {@link PersonDataExchangeInterface}s, otherwise
	 * all must be {@link FacilityDataExchangeInterface}s.
	 */
	public final void addFacilityDataExchangeListener(DataExchangeInterface listener) {
		this.dataListeners.add(listener) ;
	}

	/**
	 * Add additional facility data that will generate an additional column for each (x,y,t)-Entry. The facilities are aggregated to
	 * the measurement points in downstream code.
	 */
	public void addAdditionalFacilityData(ActivityFacilities facilities) {
		if (facilities.getName() == null || facilities.getName().equals("")) {
			throw new RuntimeException("Cannot add unnamed facility containers here. A key is required to identify them.") ;
		}
		for (ActivityFacilities existingFacilities : this.additionalFacs.values()) {
			if (existingFacilities.getName().equals(facilities.getName())) {
				throw new RuntimeException("Additional facilities under the name of + " + facilities.getName() +
						" already exist. Cannot add additional facilities under the same name twice.") ;
			}
		}
		this.additionalFacs.put(facilities.getName(), facilities);
	}

	public void setConsideredActivityType(String activityType) {
		this.activityType = activityType ;
	}

	private class AccessibilityControllerListenerProvider implements Provider<ControllerListener> {
		// yy not sure if this truly needs to be a provider.  kai, dec'16

		@Inject private Config config ;
		@Inject private Network network ;
		@Inject private Scenario scenario;

//			@Inject (optional = true) PtMatrix ptMatrix = null; // Downstream code knows how to handle a null PtMatrix
		// not consistent with guice-grapher, but also a result of garbled design: There should rather be a routing-mode that uses PtMatrix.
		// Commenting it out for the time being.  kai, sep'19

		@Inject private Map<String, TravelDisutilityFactory> travelDisutilityFactories ;
		@Inject private Map<String, TravelTime> travelTimes ;

		@Inject TripRouter tripRouter;

		@Inject Map<String, DvrpRoutingModule.AccessEgressFacilityFinder> map;

		@Inject Optional<DrtEstimator> drtEstimator;

		// Bound by the scoring module in a controller run; AccessibilityFromEvents binds it, too. Falls back to the default parameters per subpopulation.
		@Inject(optional = true) ScoringParametersForPerson scoringParametersForPerson;

		@Override
			public ControllerListener get() {
			AccessibilityConfigGroup acg = ConfigUtils.addOrGetModule(scenario.getConfig(), AccessibilityConfigGroup.class);
			ActivityFacilities opportunities = AccessibilityUtils.collectActivityFacilitiesWithOptionOfType(scenario, activityType);
			final BoundingBox boundingBox;

			int tileSize_m = acg.getTileSize();
			if (tileSize_m <= 0) { LOG.error("Tile Size must be assigned a value greater than zero."); }

			final boolean measuringPointsFromPopulation = acg.getAreaOfAccessibilityComputation() == AreaOfAccesssibilityComputation.fromPopulation;
			if (acg.isPersonBased() && !measuringPointsFromPopulation) {
				throw new IllegalArgumentException("personBased=true requires areaOfAccessibilityComputation=fromPopulation " +
					"(found " + acg.getAreaOfAccessibilityComputation() + "), since results are reported per person.");
			}
			if ((measuringPointsFromPopulation || acg.isPersonBased()) && (pushing2Geoserver || createQGisOutput || !additionalFacs.isEmpty())) {
				throw new IllegalArgumentException("Person-based accessibility (personBased=true or areaOfAccessibilityComputation=fromPopulation) " +
					"does not support Geoserver/QGis output or additional facility data, since there are no measure-point geometries.");
			}
			for (DataExchangeInterface listener : dataListeners) {
				if (acg.isPersonBased() && !(listener instanceof PersonDataExchangeInterface)) {
					throw new IllegalArgumentException("personBased=true requires all data listeners to implement PersonDataExchangeInterface, but "
						+ listener.getClass().getName() + " does not.");
				}
				if (!acg.isPersonBased() && !(listener instanceof FacilityDataExchangeInterface)) {
					throw new IllegalArgumentException("personBased=false requires all data listeners to implement FacilityDataExchangeInterface, but "
						+ listener.getClass().getName() + " does not.");
				}
			}

			if (acg.getAreaOfAccessibilityComputation() == AreaOfAccesssibilityComputation.fromShapeFile) {
				Geometry boundary = GridUtils.getBoundary(acg.getShapeFileCellBasedAccessibility());
				Envelope envelope = boundary.getEnvelopeInternal();
				boundingBox = BoundingBox.createBoundingBox(envelope.getMinX(), envelope.getMinY(), envelope.getMaxX(), envelope.getMaxY());
				measuringPoints = GridUtils.createGridLayerByGridSizeByShapeFileV2(boundary, tileSize_m);
				LOG.info("Using shape file to determine the area for accessibility computation.");

			} else if (acg.getAreaOfAccessibilityComputation() == AreaOfAccesssibilityComputation.fromBoundingBox) {
				boundingBox = BoundingBox.createBoundingBox(acg.getBoundingBoxLeft(), acg.getBoundingBoxBottom(), acg.getBoundingBoxRight(), acg.getBoundingBoxTop());
				measuringPoints = GridUtils.createGridLayerByGridSizeByBoundingBoxV2(boundingBox, tileSize_m);
				LOG.info("Using custom bounding box to determine the area for accessibility computation, which is resolved in squares.");

			} else if (acg.getAreaOfAccessibilityComputation() == AreaOfAccesssibilityComputation.fromBoundingBoxHexagons) {
				boundingBox = BoundingBox.createBoundingBox(acg.getBoundingBoxLeft(), acg.getBoundingBoxBottom(), acg.getBoundingBoxRight(), acg.getBoundingBoxTop());
				measuringPoints = GridUtils.createHexagonLayer(boundingBox, tileSize_m);
				LOG.info("Using custom bounding box to determine the area for accessibility computation, whichs is resolved in hexagons.");

			} else if (acg.getAreaOfAccessibilityComputation() == AreaOfAccesssibilityComputation.fromFacilitiesFile) {
				boundingBox = BoundingBox.createBoundingBox(acg.getBoundingBoxLeft(), acg.getBoundingBoxBottom(), acg.getBoundingBoxRight(), acg.getBoundingBoxTop());
				Scenario measuringPointsSc = ScenarioUtils.createScenario(ConfigUtils.createConfig());
				String measuringPointsFile = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class ).getMeasuringPointsFile();
				new MatsimFacilitiesReader(measuringPointsSc).readFile(measuringPointsFile);
				measuringPoints = (ActivityFacilitiesImpl) AccessibilityUtils.collectActivityFacilitiesWithOptionOfType(measuringPointsSc, null);
				LOG.info("Using measuring points from file: " + measuringPointsFile);

			} else if (acg.getAreaOfAccessibilityComputation() == AreaOfAccesssibilityComputation.fromFacilitiesObject) {
				boundingBox = BoundingBox.createBoundingBox(acg.getBoundingBoxLeft(), acg.getBoundingBoxBottom(), acg.getBoundingBoxRight(), acg.getBoundingBoxTop());
				measuringPoints = ConfigUtils.addOrGetModule(config, AccessibilityConfigGroup.class ).getMeasuringPointsFacilities();
				LOG.warn("Number of measuringPoints = " +  measuringPoints.getFacilities().size());
				if (measuringPoints == null) {
					throw new RuntimeException("Measuring points should have been set direclty if from-facilities-object mode is used.");
				}
				LOG.info("Using measuring points from facilities object.");

			} else if (acg.getAreaOfAccessibilityComputation() == AreaOfAccesssibilityComputation.fromPopulation) {
				boundingBox = BoundingBox.createBoundingBox(acg.getBoundingBoxLeft(), acg.getBoundingBoxBottom(), acg.getBoundingBoxRight(), acg.getBoundingBoxTop());
				measuringPoints = FacilitiesUtils.createActivityFacilities();

				// Person-based accessibility uses each person's scoring parameters. They are looked up here, in one thread, so that the
				// (usually caching, not thread-safe) ScoringParametersForPerson is not called from the computing threads.
				ScoringParametersForPerson personParams = null;
				if (acg.isPersonBased()) {
					personParams = scoringParametersForPerson != null ? scoringParametersForPerson : new SubpopulationScoringParameters(scenario);
					LOG.info("Person-based accessibility uses scoring parameters per person from " + personParams.getClass().getName());
				}

				List<Id<Person>> skippedPersons = new ArrayList<>();
				for (Person person : scenario.getPopulation().getPersons().values()) {
					Object homeXAttr = person.getAttributes().getAttribute("home_x");
					Object homeYAttr = person.getAttributes().getAttribute("home_y");
					if (homeXAttr == null || homeYAttr == null) {
						skippedPersons.add(person.getId());
						continue;
					}
					if (!(homeXAttr instanceof Number) || !(homeYAttr instanceof Number)) {
						throw new IllegalArgumentException("Person " + person.getId() + " needs numeric attributes home_x and home_y " +
							"when areaOfAccessibilityComputation=fromPopulation (found home_x=" + homeXAttr + ", home_y=" + homeYAttr + ").");
					}
					double homeX = ((Number) homeXAttr).doubleValue();
					double homeY = ((Number) homeYAttr).doubleValue();
					ActivityFacility facility = scenario.getActivityFacilities().getFactory().createActivityFacility(
						Id.create(person.getId().toString(), ActivityFacility.class),
						new Coord(homeX, homeY),
						null
					);

					facility.getAttributes().putAttribute("person", person);
					if (personParams != null) {
						facility.getAttributes().putAttribute(ModeUtilityParams.SCORING_PARAMETERS_ATTRIBUTE, personParams.getScoringParameters(person));
					}

					measuringPoints.addActivityFacility(facility);
				}
				if (measuringPoints.getFacilities().isEmpty()) {
					throw new IllegalArgumentException("areaOfAccessibilityComputation=fromPopulation, but none of the "
						+ skippedPersons.size() + " persons has the attributes home_x and home_y.");
				}
				if (!skippedPersons.isEmpty()) {
					LOG.warn("Skipped " + skippedPersons.size() + " of " + scenario.getPopulation().getPersons().size()
						+ " persons without attributes home_x and home_y; no accessibility is computed for them. First ids: "
						+ skippedPersons.subList(0, Math.min(10, skippedPersons.size())));
				}
				LOG.info("Using " + measuringPoints.getFacilities().size() + " home locations from the population as measuring points.");
			} else { // This covers also the "fromNetwork" case
				LOG.info("Using the boundary of the network file to determine the area for accessibility computation.");
				LOG.warn("This can lead to memory issues when the network is large and/or the cell size is too fine!");
				boundingBox = BoundingBox.createBoundingBox(scenario.getNetwork());
				measuringPoints = GridUtils.createGridLayerByGridSizeByBoundingBoxV2(boundingBox, tileSize_m);
			}

			Map<Id<ActivityFacility>, Geometry> measurePointGeometryMap;
			if (measuringPointsFromPopulation) {
				// Measure points are home locations, which can coincide (e.g. households), so no Voronoi polygons can be built.
				// The geometries are only needed for additional facility data and Geoserver/QGis output, both excluded above.
				measurePointGeometryMap = null;
			} else {
				if (acg.getMeasurePointGeometryProvision() == MeasurePointGeometryProvision.fromShapeFile) {
					measurePointGeometryMap = acg.getMeasurePointGeometryMap();
				} else {
					measurePointGeometryMap = VoronoiGeometryUtils.buildMeasurePointGeometryMap(measuringPoints, boundingBox, tileSize_m);
				}
				AccessibilityUtils.assignAdditionalFacilitiesDataToMeasurePoint(measuringPoints, measurePointGeometryMap, additionalFacs);
			}

			String outputDirectory = scenario.getConfig().controller().getOutputDirectory() + "/analysis/accessibility/" + activityType;
			AccessibilityComputationShutdownListener accessibilityShutdownListener = new AccessibilityComputationShutdownListener(scenario, measuringPoints, opportunities, outputDirectory);

//				for (Modes4Accessibility mode : acg.getIsComputingMode()) {
			for( String mode : acg.getModes() ){
				AccessibilityContributionCalculator calculator = null;
				if ( Modes4Accessibility.freespeed.name().equals( mode  ) ) {
					// freespeed car, special case
					final TravelDisutilityFactory travelDisutilityFactory = travelDisutilityFactories.get(TransportMode.car);
					Gbl.assertNotNull(travelDisutilityFactory);
					calculator = new NetworkModeAccessibilityExpContributionCalculator(mode, new FreeSpeedTravelTime(), travelDisutilityFactory, scenario);
				} else if ( config.routing().getNetworkModes().contains( mode ) ) {
					final TravelTime nwModeTravelTime = travelTimes.get(mode);
					Gbl.assertNotNull(nwModeTravelTime);
					final TravelDisutilityFactory nwModeTravelDisutility = travelDisutilityFactories.get(mode);
					Gbl.assertNotNull( nwModeTravelDisutility );
					calculator = new NetworkModeAccessibilityExpContributionCalculator(mode, nwModeTravelTime, nwModeTravelDisutility, scenario);
				} else if ( TransportMode.pt.equals( mode ) ){
					calculator = new SwissRailRaptorAccessibilityContributionCalculator(mode, config.scoring(), scenario, tripRouter);
				} else if ( Modes4Accessibility.estimatedDrt.name().equals( mode )) {
					if (this.drtEstimator.isEmpty()) {
						throw new RuntimeException("DrtEstimator is not present. Please check your configuration.");
					}
					calculator = new EstimatedDrtAccessibilityContributionCalculator(mode, scenario, map.get(TransportMode.drt),
						this.tripRouter, this.drtEstimator.get(), acg.isWriteDrtStopPairs()
							? java.nio.file.Path.of(outputDirectory, "drt_stop_pairs_queried.csv") : null);
				} else if ( Modes4Accessibility.matrixBasedPt.name().equals( mode ) ) {
					throw new RuntimeException("currently not supported because implementation not consistent with guice grapher.  kai, sep'19") ;
//						calculator = new LeastCostPathCalculatorAccessibilityContributionCalculator(
//								config.planCalcScore(),	ptMatrix.asPathCalculator(config.planCalcScore()), scenario);
				} else if ( Modes4Accessibility.walk.name().equals( mode ) || Modes4Accessibility.bike.name().equals( mode ) ) {
//					 special case(s), since often in the simulation this is not treated as network route
					calculator = new ConstantSpeedAccessibilityExpContributionCalculator(mode, scenario);

				} else if ( Modes4Accessibility.teleportedWalk.name().equals( mode ) ) {
					calculator = new TeleportedModeContributionCalculator(TransportMode.walk, tripRouter, config.scoring(), acg.isIncludeDailyMonetaryConstant());
				} else {

					// see if we find a trip router for that mode
					final TravelTime travelTime = travelTimes.get( mode );
					final TravelDisutilityFactory travelDisutilityFactory = travelDisutilityFactories.get( mode );
					if ( travelTime==null ) {
						throw new RuntimeException("mode=" + mode + "; travelTime is null!") ;
					}
					if ( travelDisutilityFactory==null ) {
						throw new RuntimeException("mode=" + mode + "; travelDisutilityFactory is null!") ;
					}
					calculator = new TripRouterAccessibilityContributionCalculator(mode, tripRouter, config.scoring(), scenario,
						  travelTime, travelDisutilityFactory );
				}

				if ( calculator!=null ){
					accessibilityShutdownListener.putAccessibilityContributionCalculator( mode, calculator );
				} else {
					LOG.warn(  "accessibility contribution calculator for mode=" + mode + " was null.  Will not compute accessibility for " +
								 "that mode." );
				}


			}

			if (pushing2Geoserver || createQGisOutput) {
				if (measurePointGeometryMap == null) {
					throw new IllegalArgumentException("measure-point-to-geometry map must not be null if push to Geoserver is intended.");
				}
				Set<String> additionalFacInfo = additionalFacs.keySet();
				accessibilityShutdownListener.addFacilityDataExchangeListener(new GeoserverUpdater(acg.getOutputCrs(),
						config.controller().getRunId() + "_" + activityType, measurePointGeometryMap, additionalFacInfo,
						outputDirectory, pushing2Geoserver, createQGisOutput));
			}

			for (ActivityFacilities fac : additionalFacs.values()) {
				accessibilityShutdownListener.addAdditionalFacilityData(fac);
			}

			for (DataExchangeInterface listener : dataListeners) {
				accessibilityShutdownListener.addFacilityDataExchangeListener(listener);
			}

			return accessibilityShutdownListener;
		}
	}
}
