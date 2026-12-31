package org.matsim.core.router.speedy;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.costcalculators.FreespeedTravelTimeAndDisutility;

import java.util.HashSet;
import java.util.Set;

public class SpeedyALTDataTest {

	/**
	 * A one-way ring: following the links, the predecessor of a landmark is the node farthest away from it.
	 * The landmarks must be distributed over the ring nevertheless, and not be placed one next to the other.
	 */
	@Test
	void testLandmarksAreDistributedOnOneWayLinks() {
		int nodeCount = 64;
		Network network = NetworkUtils.createNetwork();
		Node[] nodes = new Node[nodeCount];
		for (int i = 0; i < nodeCount; i++) {
			double angle = 2 * Math.PI * i / nodeCount;
			nodes[i] = NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(1000 * Math.cos(angle), 1000 * Math.sin(angle)));
		}
		for (int i = 0; i < nodeCount; i++) {
			NetworkUtils.createAndAddLink(network, Id.createLinkId(i), nodes[i], nodes[(i + 1) % nodeCount], 100, 10, 1000, 1);
		}

		SpeedyGraph graph = SpeedyGraphBuilder.build(network);
		int landmarksCount = 4;
		SpeedyALTData data = new SpeedyALTData(graph, landmarksCount, new FreespeedTravelTimeAndDisutility(new ScoringConfigGroup()), 1);

		Set<Integer> quarters = new HashSet<>();
		for (int landmark = 0; landmark < landmarksCount; landmark++) {
			for (int i = 0; i < nodeCount; i++) {
				if (data.getTravelCostFromLandmark(graph.getNodeIndex(nodes[i]), landmark) == 0) {
					quarters.add(i * 4 / nodeCount);
				}
			}
		}
		Assertions.assertEquals(Set.of(0, 1, 2, 3), quarters, "there should be one landmark in each quarter of the ring.");
	}
}
