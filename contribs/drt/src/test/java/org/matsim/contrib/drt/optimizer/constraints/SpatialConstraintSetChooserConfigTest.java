package org.matsim.contrib.drt.optimizer.constraints;

import com.google.inject.Key;
import org.geotools.api.feature.simple.SimpleFeature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.drt.routing.DrtRoute;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.run.DrtControlerCreator;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.dvrp.run.DvrpConfigGroup;
import org.matsim.contrib.dvrp.run.DvrpModes;
import org.matsim.contrib.common.zones.systems.grid.square.SquareGridZoneSystemParams;
import org.matsim.contrib.zone.skims.DvrpTravelTimeMatrixParams;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.ConfigWriter;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.utils.gis.GeoFileWriter;
import org.matsim.core.utils.gis.PolygonFeatureFactory;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vis.otfvis.OTFVisConfigGroup;

import java.net.URL;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpatialConstraintSetChooserConfigTest {

	@RegisterExtension
	MatsimTestUtils utils = new MatsimTestUtils();

	@TempDir
	Path tempDir;

	@Test
	void parameterSetSurvivesConfigFile() {
		Config config = ConfigUtils.createConfig(new MultiModeDrtConfigGroup());
		DrtConfigGroup drt = new DrtConfigGroup();
		SpatialConstraintSetChooserParams spatial = new SpatialConstraintSetChooserParams();
		spatial.setZonesFile("zones.gpkg");
		spatial.setTripEnd(SpatialConstraintSetChooserParams.TripEnd.BOTH);
		drt.addOrGetDrtOptimizationConstraintsParams().addParameterSet(spatial);
		MultiModeDrtConfigGroup.get(config).addParameterSet(drt);

		String file = Path.of(utils.getOutputDirectory(), "config.xml").toString();
		new ConfigWriter(config).write(file);
		Config read = ConfigUtils.loadConfig(file, new MultiModeDrtConfigGroup());

		SpatialConstraintSetChooserParams readSpatial = DrtConfigGroup.getSingleModeDrtConfig(read)
				.addOrGetDrtOptimizationConstraintsParams().getSpatialConstraintSetChooserParams().orElseThrow();
		assertEquals("zones.gpkg", readSpatial.getZonesFile());
		assertEquals("constraint", readSpatial.getConstraintSetAttribute());
		assertEquals(SpatialConstraintSetChooserParams.TripEnd.BOTH, readSpatial.getTripEnd());
	}

	@Test
	void onlyOneParameterSetIsAllowed() {
		DrtOptimizationConstraintsParams params = new DrtOptimizationConstraintsParams();
		params.addParameterSet(new SpatialConstraintSetChooserParams());
		assertThrows(RuntimeException.class, () -> params.addParameterSet(new SpatialConstraintSetChooserParams()));
	}

	@Test
	void isBoundAutomaticallyWhenConfigured() {
		URL configUrl = IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("mielec"), "mielec_drt_config.xml");
		DvrpConfigGroup dvrpConfig = new DvrpConfigGroup();
		DvrpTravelTimeMatrixParams matrixParams = dvrpConfig.getTravelTimeMatrixParams();
		matrixParams.addParameterSet(matrixParams.createParameterSet(SquareGridZoneSystemParams.SET_NAME));
		Config config = ConfigUtils.loadConfig(configUrl, new MultiModeDrtConfigGroup(), dvrpConfig,
				new OTFVisConfigGroup());
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setOutputDirectory(utils.getOutputDirectory());
		config.controller().setLastIteration(0);
		// routing happens before the mobsim, which can stop early
		config.qsim().setEndTime(3600);

		DrtOptimizationConstraintsParams constraintsParams = DrtConfigGroup.getSingleModeDrtConfig(config)
				.addOrGetDrtOptimizationConstraintsParams();
		constraintsParams.addOrGetDefaultDrtOptimizationConstraintsSet().setMaxWaitTime(600);
		DrtOptimizationConstraintsSetImpl zoneSet = new DrtOptimizationConstraintsSetImpl();
		zoneSet.setConstraintSetName("everywhere");
		zoneSet.setMaxWaitTime(1234);
		zoneSet.setMaxTravelTimeAlpha(1.3);
		zoneSet.setMaxTravelTimeBeta(1234);
		constraintsParams.addParameterSet(zoneSet);

		SpatialConstraintSetChooserParams spatial = new SpatialConstraintSetChooserParams();
		spatial.setZonesFile(writeZoneAroundEverything("everywhere"));
		constraintsParams.addParameterSet(spatial);

		Controler controler = DrtControlerCreator.createControler(config, false);
		controler.run();

		assertInstanceOf(SpatialConstraintSetChooser.class, controler.getInjector()
				.getInstance(Key.get(ConstraintSetChooser.class, DvrpModes.mode("drt"))));
		List<DrtRoute> routes = controler.getScenario().getPopulation().getPersons().values().stream()
				.map(Person::getSelectedPlan)
				.flatMap(plan -> TripStructureUtils.getLegs(plan).stream())
				.map(Leg::getRoute)
				.filter(DrtRoute.class::isInstance)
				.map(DrtRoute.class::cast)
				.toList();
		assertTrue(!routes.isEmpty(), "no drt routes");
		routes.forEach(route -> assertEquals(1234, route.getConstraints().maxWaitDuration()));
	}

	private String writeZoneAroundEverything(String constraintSet) {
		double big = 1e8;
		Coordinate[] ring = {new Coordinate(-big, -big), new Coordinate(big, -big), new Coordinate(big, big),
				new Coordinate(-big, big), new Coordinate(-big, -big)};
		PolygonFeatureFactory factory = new PolygonFeatureFactory.Builder()
				.setName("zones")
				.addAttribute("constraint", String.class)
				.create();
		SimpleFeature zone = factory.createPolygon(ring, new Object[]{constraintSet}, "zone");
		// not in the output directory, which the controller cleans before it reads the file
		String file = tempDir.resolve("zones.shp").toString();
		GeoFileWriter.writeGeometries(List.of(zone), file);
		return file;
	}
}
