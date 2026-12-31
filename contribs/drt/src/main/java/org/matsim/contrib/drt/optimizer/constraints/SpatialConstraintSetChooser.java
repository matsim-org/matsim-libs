package org.matsim.contrib.drt.optimizer.constraints;

import com.google.common.base.Preconditions;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.geometry.jts.JTS;
import org.geotools.referencing.CRS;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.index.strtree.STRtree;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.drt.optimizer.constraints.SpatialConstraintSetChooserParams.TripEnd;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.utils.geometry.GeometryUtils;
import org.matsim.core.utils.geometry.geotools.MGC;
import org.matsim.core.utils.geometry.transformations.TransformationFactory;
import org.matsim.core.utils.gis.GeoFileReader;
import org.matsim.utils.objectattributes.attributable.Attributes;

import jakarta.annotation.Nullable;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Chooses the constraints set by the polygon that contains the access and/or egress stop of a request, see
 * {@link SpatialConstraintSetChooserParams}. Locations are tested at the to-node of the stop link.
 * <p>
 * Where polygons overlap, and with {@link TripEnd#BOTH}, the constraints set listed first in the config wins. Outside
 * all polygons no set is chosen, so the default constraints set applies.
 * <p>
 * The set of every network node is computed once on construction, so choosing is a map lookup and thread-safe.
 *
 * @author nkuehnel / MOIA
 */
public final class SpatialConstraintSetChooser implements ConstraintSetChooser {

	private static final Logger LOG = LogManager.getLogger(SpatialConstraintSetChooser.class);

	/** A polygon and the name of the constraints set that applies inside it. */
	record Zone(Geometry geometry, String constraintSetName) {
	}

	private final List<DrtOptimizationConstraintsSet> constraintSets;
	private final Map<Id<Node>, Integer> nodeToSetIndex;
	private final TripEnd tripEnd;

	SpatialConstraintSetChooser(Collection<Zone> zones, List<DrtOptimizationConstraintsSet> constraintSets,
								TripEnd tripEnd, Network network) {
		this.constraintSets = List.copyOf(constraintSets);
		this.tripEnd = tripEnd;

		Map<String, Integer> setIndexByName = new HashMap<>();
		for (int i = 0; i < constraintSets.size(); i++) {
			setIndexByName.put(constraintSets.get(i).getConstraintSetName(), i);
		}

		STRtree index = new STRtree();
		for (Zone zone : zones) {
			Integer setIndex = setIndexByName.get(zone.constraintSetName());
			Preconditions.checkArgument(setIndex != null,
					"Zone refers to constraints set '%s', which is not defined. Defined sets: %s",
					zone.constraintSetName(), setIndexByName.keySet());
			index.insert(zone.geometry().getEnvelopeInternal(),
					new IndexedZone(PreparedGeometryFactory.prepare(zone.geometry()), setIndex));
		}
		index.build();

		Map<Id<Node>, Integer> nodeToSet = new HashMap<>();
		int nodesInOverlaps = 0;
		for (Node node : network.getNodes().values()) {
			Point point = GeometryUtils.createGeotoolsPoint(node.getCoord());
			int chosen = Integer.MAX_VALUE;
			boolean overlap = false;
			for (Object candidate : index.query(point.getEnvelopeInternal())) {
				IndexedZone zone = (IndexedZone) candidate;
				if (zone.geometry().covers(point)) {
					overlap |= chosen != Integer.MAX_VALUE && chosen != zone.setIndex();
					chosen = Math.min(chosen, zone.setIndex());
				}
			}
			if (chosen != Integer.MAX_VALUE) {
				nodeToSet.put(node.getId(), chosen);
			}
			if (overlap) {
				nodesInOverlaps++;
			}
		}
		this.nodeToSetIndex = Map.copyOf(nodeToSet);

		if (nodesInOverlaps > 0) {
			LOG.warn("{} network nodes lie in overlapping zones of different constraints sets;"
					+ " the set listed first in the config applies there.", nodesInOverlaps);
		}
		LOG.info("Spatial constraints sets: {} of {} network nodes lie in a zone, choosing by {}.",
				nodeToSetIndex.size(), network.getNodes().size(), tripEnd);
	}

	/**
	 * Reads the zones file of the params, relative to the config context, and reprojects it to {@code crs} if the file
	 * declares a different coordinate system.
	 */
	public static SpatialConstraintSetChooser create(SpatialConstraintSetChooserParams params,
													 DrtOptimizationConstraintsParams constraintsParams, Network network, URL context, @Nullable String crs) {
		URL url = ConfigGroup.getInputFileURL(context, params.getZonesFile());
		Collection<SimpleFeature> features = GeoFileReader.getAllFeatures(url);
		Preconditions.checkArgument(!features.isEmpty(), "Zones file %s contains no features", url);

		String attribute = params.getConstraintSetAttribute();
		List<Zone> zones = new ArrayList<>(features.size());
		for (SimpleFeature feature : features) {
			Preconditions.checkArgument(feature.getFeatureType().getDescriptor(attribute) != null,
					"Zones file %s has no attribute '%s'. Attributes: %s", url, attribute,
					feature.getFeatureType().getAttributeDescriptors().stream().map(d -> d.getLocalName()).toList());
			Object name = feature.getAttribute(attribute);
			Preconditions.checkArgument(name != null, "Zone %s in %s has no value for attribute '%s'",
					feature.getID(), url, attribute);
			Geometry geometry = (Geometry) feature.getDefaultGeometry();
			zones.add(new Zone(reproject(geometry, feature, crs), name.toString()));
		}
		return new SpatialConstraintSetChooser(zones, constraintsParams.getDrtOptimizationConstraintsSets(),
				params.getTripEnd(), network);
	}

	private static Geometry reproject(Geometry geometry, SimpleFeature feature, @Nullable String crs) {
		CoordinateReferenceSystem source = feature.getFeatureType().getCoordinateReferenceSystem();
		if (source == null || crs == null || crs.isBlank() || TransformationFactory.ATLANTIS.equals(crs)) {
			return geometry;
		}
		CoordinateReferenceSystem target = MGC.getCRS(crs);
		if (CRS.equalsIgnoreMetadata(source, target)) {
			return geometry;
		}
		try {
			MathTransform transform = CRS.findMathTransform(source, target, true);
			return JTS.transform(geometry, transform);
		} catch (FactoryException | TransformException e) {
			throw new IllegalArgumentException("Cannot reproject zone " + feature.getID() + " to " + crs, e);
		}
	}

	@Override
	public Optional<DrtOptimizationConstraintsSet> chooseConstraintSet(double departureTime, Link accessActLink,
																	   Link egressActLink, Person person, Attributes tripAttributes) {
		Integer setIndex = switch (tripEnd) {
			case ORIGIN -> setIndexOf(accessActLink);
			case DESTINATION -> setIndexOf(egressActLink);
			case BOTH -> firstListed(setIndexOf(accessActLink), setIndexOf(egressActLink));
		};
		return setIndex == null ? Optional.empty() : Optional.of(constraintSets.get(setIndex));
	}

	private Integer setIndexOf(Link link) {
		return nodeToSetIndex.get(link.getToNode().getId());
	}

	private static Integer firstListed(Integer origin, Integer destination) {
		if (origin == null) {
			return destination;
		}
		if (destination == null) {
			return origin;
		}
		return Math.min(origin, destination);
	}

	private record IndexedZone(PreparedGeometry geometry, int setIndex) {
	}
}
