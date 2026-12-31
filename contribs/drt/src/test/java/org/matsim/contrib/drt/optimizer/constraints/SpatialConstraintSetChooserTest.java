package org.matsim.contrib.drt.optimizer.constraints;

import org.geotools.api.feature.simple.SimpleFeature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.drt.optimizer.constraints.SpatialConstraintSetChooser.Zone;
import org.matsim.contrib.drt.optimizer.constraints.SpatialConstraintSetChooserParams.TripEnd;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.utils.geometry.geotools.MGC;
import org.matsim.core.utils.geometry.transformations.GeotoolsTransformation;
import org.matsim.core.utils.gis.GeoFileWriter;
import org.matsim.core.utils.gis.PolygonFeatureFactory;

import java.net.MalformedURLException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpatialConstraintSetChooserTest {

	private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory();

	@TempDir
	Path tempDir;

	// to-nodes of the links: x=100 urban, x=1000 urban and rural, x=2000 rural, x=5000 outside
	private final Network network = NetworkUtils.createNetwork();
	private final Link urban;
	private final Link overlap;
	private final Link rural;
	private final Link outside;

	private final DrtOptimizationConstraintsSetImpl defaultSet = constraintsSet(DrtOptimizationConstraintsSet.DEFAULT_PARAMS_NAME);
	private final DrtOptimizationConstraintsSetImpl urbanSet = constraintsSet("urban");
	private final DrtOptimizationConstraintsSetImpl ruralSet = constraintsSet("rural");

	private final List<Zone> zones = List.of(
			new Zone(box(0, 1100), "urban"),
			new Zone(box(900, 2500), "rural"));

	SpatialConstraintSetChooserTest() {
		Node start = NetworkUtils.createAndAddNode(network, Id.createNodeId("start"), new Coord(-500, 0));
		urban = link("urban", start, 100);
		overlap = link("overlap", start, 1000);
		rural = link("rural", start, 2000);
		outside = link("outside", start, 5000);
	}

	@Test
	void choosesByOrigin() {
		var chooser = chooser(TripEnd.ORIGIN, defaultSet, urbanSet, ruralSet);
		assertEquals(Optional.of(urbanSet), choose(chooser, urban, rural));
		assertEquals(Optional.of(ruralSet), choose(chooser, rural, urban));
	}

	@Test
	void choosesByDestination() {
		var chooser = chooser(TripEnd.DESTINATION, defaultSet, urbanSet, ruralSet);
		assertEquals(Optional.of(ruralSet), choose(chooser, urban, rural));
	}

	@Test
	void bothEndsChooseTheSetListedFirst() {
		assertEquals(Optional.of(urbanSet), choose(chooser(TripEnd.BOTH, defaultSet, urbanSet, ruralSet), rural, urban));
		assertEquals(Optional.of(ruralSet), choose(chooser(TripEnd.BOTH, defaultSet, ruralSet, urbanSet), urban, rural));
		// an end outside all zones does not count
		assertEquals(Optional.of(ruralSet), choose(chooser(TripEnd.BOTH, defaultSet, urbanSet, ruralSet), outside, rural));
	}

	@Test
	void overlappingZonesChooseTheSetListedFirst() {
		assertEquals(Optional.of(urbanSet), choose(chooser(TripEnd.ORIGIN, defaultSet, urbanSet, ruralSet), overlap, outside));
		assertEquals(Optional.of(ruralSet), choose(chooser(TripEnd.ORIGIN, defaultSet, ruralSet, urbanSet), overlap, outside));
	}

	@Test
	void outsideAllZonesChoosesNothing() {
		// the caller then falls back to the default set
		assertEquals(Optional.empty(), choose(chooser(TripEnd.BOTH, defaultSet, urbanSet, ruralSet), outside, outside));
	}

	@Test
	void unknownConstraintSetIsRejected() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> new SpatialConstraintSetChooser(List.of(new Zone(box(0, 100), "suburban")),
						List.of(defaultSet, urbanSet), TripEnd.ORIGIN, network));
		assertTrue(e.getMessage().contains("suburban"), e.getMessage());
	}

	@Test
	void readsZonesFileAndReprojects() throws MalformedURLException {
		// a node in EPSG:25832, the zone written in EPSG:25833 around it
		Network projected = NetworkUtils.createNetwork();
		Coord center = new Coord(565_000, 5_935_000);
		Node from = NetworkUtils.createAndAddNode(projected, Id.createNodeId("from"), new Coord(560_000, 5_935_000));
		Node to = NetworkUtils.createAndAddNode(projected, Id.createNodeId("to"), center);
		Link link = NetworkUtils.createAndAddLink(projected, Id.createLinkId("link"), from, to, 5000, 10, 1000, 1);

		GeotoolsTransformation toFileCrs = new GeotoolsTransformation("EPSG:25832", "EPSG:25833");
		Coordinate[] ring = new Coordinate[5];
		double[][] corners = {{-500, -500}, {500, -500}, {500, 500}, {-500, 500}, {-500, -500}};
		for (int i = 0; i < corners.length; i++) {
			Coord corner = toFileCrs.transform(new Coord(center.getX() + corners[i][0], center.getY() + corners[i][1]));
			ring[i] = new Coordinate(corner.getX(), corner.getY());
		}
		PolygonFeatureFactory factory = new PolygonFeatureFactory.Builder()
				.setCrs(MGC.getCRS("EPSG:25833"))
				.setName("zones")
				.addAttribute("density", String.class)
				.create();
		List<SimpleFeature> features = new ArrayList<>();
		features.add(factory.createPolygon(ring, new Object[]{"urban"}, "zone0"));
		Path file = tempDir.resolve("zones.shp");
		GeoFileWriter.writeGeometries(features, file.toString());

		SpatialConstraintSetChooserParams params = new SpatialConstraintSetChooserParams();
		params.setZonesFile(file.getFileName().toString());
		params.setConstraintSetAttribute("density");
		DrtOptimizationConstraintsParams constraintsParams = new DrtOptimizationConstraintsParams();
		constraintsParams.addParameterSet(urbanSet);

		var reprojected = SpatialConstraintSetChooser.create(params, constraintsParams, projected,
				tempDir.toUri().toURL(), "EPSG:25832");
		assertEquals(Optional.of(urbanSet), choose(reprojected, link, link));

		// counter-check: without reprojection the zone lies hundreds of kilometres away
		var notReprojected = SpatialConstraintSetChooser.create(params, constraintsParams, projected,
				tempDir.toUri().toURL(), null);
		assertEquals(Optional.empty(), choose(notReprojected, link, link));

		params.setConstraintSetAttribute("noSuchAttribute");
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> SpatialConstraintSetChooser.create(params, constraintsParams, projected, tempDir.toUri().toURL(), null));
		assertTrue(e.getMessage().contains("noSuchAttribute"), e.getMessage());
	}

	private SpatialConstraintSetChooser chooser(TripEnd tripEnd, DrtOptimizationConstraintsSet... sets) {
		return new SpatialConstraintSetChooser(zones, List.of(sets), tripEnd, network);
	}

	private static Optional<DrtOptimizationConstraintsSet> choose(ConstraintSetChooser chooser, Link access, Link egress) {
		return chooser.chooseConstraintSet(0, access, egress, null, null);
	}

	private Link link(String id, Node from, double x) {
		Node to = NetworkUtils.createAndAddNode(network, Id.createNodeId(id), new Coord(x, 0));
		return NetworkUtils.createAndAddLink(network, Id.createLinkId(id), from, to, 100, 10, 1000, 1);
	}

	private static Geometry box(double minX, double maxX) {
		return GEOMETRY_FACTORY.toGeometry(new Envelope(minX, maxX, -100, 100));
	}

	private static DrtOptimizationConstraintsSetImpl constraintsSet(String name) {
		DrtOptimizationConstraintsSetImpl set = new DrtOptimizationConstraintsSetImpl();
		set.setConstraintSetName(name);
		return set;
	}
}
