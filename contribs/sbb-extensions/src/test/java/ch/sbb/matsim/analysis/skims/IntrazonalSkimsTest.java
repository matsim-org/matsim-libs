package ch.sbb.matsim.analysis.skims;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

/**
 * The intrazonal value (diagonal) is the mean over the pairs of different points of a zone: a point paired with itself
 * is no trip within the zone. Expected values come from the same calculation with one point per zone, where every
 * pair of different points is an ordinary pair of zones.
 */
class IntrazonalSkimsTest {

	// on the short links along y = 0: a self pair (end of a link back to its start) costs one short link, a trip
	// between the two points of a zone many
	private static final Coord P = new Coord(150, 10);
	private static final Coord Q = new Coord(850, 10);
	private static final Coord R = new Coord(5150, 10);
	private static final Coord S = new Coord(5850, 10);

	private static Map<String, Coord[]> twoZonesOfTwoPoints() {
		Map<String, Coord[]> zones = new LinkedHashMap<>();
		zones.put("A", new Coord[] {P, Q});
		zones.put("B", new Coord[] {R, S});
		return zones;
	}

	private static Map<String, Coord[]> onePointPerZone() {
		Map<String, Coord[]> zones = new LinkedHashMap<>();
		zones.put("P", new Coord[] {P});
		zones.put("Q", new Coord[] {Q});
		zones.put("R", new Coord[] {R});
		zones.put("S", new Coord[] {S});
		return zones;
	}

	@Test
	void beelineDiagonalLeavesOutSelfPairs() {
		FloatMatrix<String> zones = BeelineDistanceMatrix.calculateBeelineDistanceMatrix(Set.of("A", "B"), twoZonesOfTwoPoints(), 1);
		FloatMatrix<String> points = BeelineDistanceMatrix.calculateBeelineDistanceMatrix(Set.of("P", "Q", "R", "S"), onePointPerZone(), 1);
		assertEquals(points.get("P", "Q"), zones.get("A", "A"), 1e-2);
		assertEquals((points.get("P", "R") + points.get("P", "S") + points.get("Q", "R") + points.get("Q", "S")) / 4,
				zones.get("A", "B"), 1e-2, "pairs of different zones are unchanged");
	}

	@Test
	void networkDiagonalLeavesOutSelfPairs() {
		Network network = road();
		FreeSpeedTravelTime travelTime = new FreeSpeedTravelTime();
		OnlyTimeDependentTravelDisutility disutility = new OnlyTimeDependentTravelDisutility(travelTime);
		NetworkSkimMatrices.NetworkIndicators<String> zones = NetworkSkimMatrices.calculateSkimMatrices(
				network, network, twoZonesOfTwoPoints(), 8 * 3600, travelTime, disutility, 1);
		NetworkSkimMatrices.NetworkIndicators<String> points = NetworkSkimMatrices.calculateSkimMatrices(
				network, network, onePointPerZone(), 8 * 3600, travelTime, disutility, 1);
		FloatMatrix<String> time = points.travelTimeMatrix;
		FloatMatrix<String> distance = points.distanceMatrix;
		assertEquals((time.get("P", "Q") + time.get("Q", "P")) / 2, zones.travelTimeMatrix.get("A", "A"), 1e-2);
		assertEquals((distance.get("P", "Q") + distance.get("Q", "P")) / 2, zones.distanceMatrix.get("A", "A"), 1e-2);
		assertEquals((time.get("R", "S") + time.get("S", "R")) / 2, zones.travelTimeMatrix.get("B", "B"), 1e-2);
		assertEquals((time.get("P", "R") + time.get("P", "S") + time.get("Q", "R") + time.get("Q", "S")) / 4,
				zones.travelTimeMatrix.get("A", "B"), 1e-2, "pairs of different zones are unchanged");
	}

	/** A road along y = 0 from 0 to 6 km in links of 100 m, both ways at 10 m/s. */
	private static Network road() {
		Network network = NetworkUtils.createNetwork();
		Node previous = NetworkUtils.createAndAddNode(network, Id.createNodeId(0), new Coord(0, 0));
		for (int i = 1; i <= 60; i++) {
			Node next = NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(100 * i, 0));
			road(network, previous, next);
			previous = next;
		}
		return network;
	}

	private static void road(Network network, Node from, Node to) {
		for (Node[] ends : new Node[][] {{from, to}, {to, from}}) {
			Id<Link> id = Id.createLinkId(ends[0].getId() + "-" + ends[1].getId());
			double length = NetworkUtils.getEuclideanDistance(ends[0].getCoord(), ends[1].getCoord());
			Link link = NetworkUtils.createAndAddLink(network, id, ends[0], ends[1], length, 10, 1000, 1);
			link.setAllowedModes(Set.of(TransportMode.car));
		}
	}
}
