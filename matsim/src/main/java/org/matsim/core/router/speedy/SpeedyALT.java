package org.matsim.core.router.speedy;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.network.turnRestrictions.TurnRestrictionsContext;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathUtils;
import org.matsim.core.router.util.LeastCostPathUtils.NoPathBehavior;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.vehicles.Vehicle;

import java.util.*;

/**
 * A very fast implementation of the ALT algorithm (A*-search with Landmarks and Triangle Inequality).
 *
 * Based on "Computing the Shortest Path: A* Search Meets Graph Theory" by Andrew V. Goldberg and Chris Harrelson, 2005.
 *
 * This implementation always looks at all landmarks and does not filter them, as performance measurements
 * suggest that selecting and re-selecting landmarks regularly actually results in an overhead compared
 * to just calculate the values for each landmark in each step (using a typical value of 16 landmarks).
 * This might be due to the fact that all values for each landmark are just next to each other in the memory,
 * so when accessing the travelcosts to/from one landmark basically already loads the values of all landmarks in
 * the CPU cache, making the calculation for the remaining landmarks very fast.
 *
 * This implementation is not thread-safe. In the case of multi-threading, every thread should use
 * a separate instance. (But the used {@link SpeedyALTData} is thread-safe and can be shared by multiple
 * instances).
 *
 * @author mrieser / Simunto, sponsored by SBB Swiss Federal Railways
 */
public class SpeedyALT implements LeastCostPathCalculator {

	private final static Logger LOG = LogManager.getLogger(SpeedyALT.class);

	private final SpeedyGraph graph;
	private final SpeedyALTData astarData;
	private final TravelTime tt;
	private final TravelDisutility td;
	private final double[] destinationData; // 2 entries per landmark: cost from landmark, cost to landmark
	private final double[] data; // 3 entries per node: cost to node, time, estimated remaining cost
	private int currentIteration = Integer.MIN_VALUE;
	private final int[] iterationIds;
	private final int[] comingFrom;
	private final int[] usedLink;
	private final SpeedyGraph.LinkIterator outLI;
	private final DAryMinHeap pq;

	public SpeedyALT(SpeedyALTData astarData, TravelTime tt, TravelDisutility td) {
		this(astarData, astarData.graph, tt, td);
	}

	/**
	 * Creates a SpeedyALT router using the given ALT landmark data but a separate
	 * graph for iteration.  This allows sharing precomputed landmarks across
	 * different graph instances for fair benchmarking.
	 *
	 * @param astarData precomputed ALT landmark data
	 * @param graph     the graph to use for edge iteration during queries
	 *                  (must have the same topology as the graph used to build astarData)
	 * @param tt        travel time function
	 * @param td        travel disutility function
	 */
	public SpeedyALT(SpeedyALTData astarData, SpeedyGraph graph, TravelTime tt, TravelDisutility td) {
		this.graph = graph;
		this.astarData = astarData;
		this.tt = tt;
		this.td = td;
		this.destinationData = new double[astarData.getLandmarksCount() * 2];
		this.data = new double[this.graph.nodeCount * 3];
		this.iterationIds = new int[this.graph.nodeCount];
		this.comingFrom = new int[this.graph.nodeCount];
		this.usedLink = new int[this.graph.nodeCount];
		this.pq = new DAryMinHeap(this.graph.nodeCount, 6);
		this.outLI = this.graph.getOutLinkIterator();
		Arrays.fill(this.iterationIds, this.currentIteration);
	}

	public double getCost(int nodeIndex) {
		return this.data[nodeIndex * 3];
	}

	private double getTimeRaw(int nodeIndex) {
		return this.data[nodeIndex * 3 + 1];
	}

	private double getEstimation(int nodeIndex) {
		return this.data[nodeIndex * 3 + 2];
	}

	private void setData(int nodeIndex, double cost, double time, double estimation) {
		int index = nodeIndex * 3;
		this.data[index] = cost;
		this.data[index + 1] = time;
		this.data[index + 2] = estimation;
		this.iterationIds[nodeIndex] = this.currentIteration;
	}

	public Path calcLeastCostPath(Link fromLink, Link toLink, double starttime, final Person person, final Vehicle vehicle) {
		return calcLeastCostPath(fromLink, toLink, starttime, person, vehicle, Double.POSITIVE_INFINITY);
	}

	@Override
	public Path calcLeastCostPath(Link fromLink, Link toLink, double starttime, final Person person, final Vehicle vehicle, double maxCost) {

		int startNodeIndex = this.graph.getNodeIndex(fromLink.getToNode());
		int endNodeIndex = this.graph.getNodeIndex(toLink.getFromNode());

		if(graph.getTurnRestrictions().isPresent()) {
			Map<Id<Link>, TurnRestrictionsContext.ColoredLink> replacedLinks = graph.getTurnRestrictions().get().replacedLinks;
			if(replacedLinks.containsKey(fromLink.getId())) {
				startNodeIndex = graph.getInternalIndex(replacedLinks.get(fromLink.getId()).toColoredNode.index());
			}
		}

		Path path = calcLeastCostPathImpl(startNodeIndex, endNodeIndex, toLink, starttime, person, vehicle, maxCost);
		if(path == null) {
			LeastCostPathUtils.handleNotFound(noPathBehavior, LOG, fromLink, toLink, person, vehicle);
		}
		return path;
	}

	@Override
	public Path calcLeastCostPath(Node startNode, Node endNode, double startTime, Person person, Vehicle vehicle) {
		Path path = calcLeastCostPathImpl(this.graph.getNodeIndex(startNode), this.graph.getNodeIndex(endNode), null, startTime, person, vehicle, Double.POSITIVE_INFINITY);
		if(path == null) {
			LeastCostPathUtils.handleNotFound(noPathBehavior, LOG, startNode, endNode, person, vehicle);
		}
		return path;
	}

	private Path calcLeastCostPathImpl(int startNodeIndex, int endNodeIndex, Link toLink, double startTime, Person person, Vehicle vehicle, double maxCost) {
		this.currentIteration++;
		if (this.currentIteration == Integer.MAX_VALUE) {
			// reset iteration as we overflow
			Arrays.fill(this.iterationIds, this.currentIteration);
			this.currentIteration = Integer.MIN_VALUE;
		}
		boolean hasTurnRestrictions = this.graph.getTurnRestrictions().isPresent();

		int startDeadend = this.astarData.getNodeDeadend(startNodeIndex);
		int endDeadend = this.astarData.getNodeDeadend(endNodeIndex);

		loadDestinationData(endNodeIndex);
		double estimation = estimateMinTravelcostToDestination(startNodeIndex);

		this.comingFrom[startNodeIndex] = -1;
		setData(startNodeIndex, 0, startTime, estimation);
		this.pq.clear();
		this.pq.insert(startNodeIndex, 0 + estimation);
		boolean foundEndNode = false;
		final Node endNode = this.graph.getNode(endNodeIndex);

		while (!this.pq.isEmpty()) {
			// Bounded-search early termination.
			//
			// The heap key is f = g + h, where h is the landmark lower bound
			//     h(n) = max_L max(d(n,L) - d(t,L), d(L,t) - d(L,n)).
			// Standard ALT admissibility: by the triangle inequality each individual landmark
			// estimate is a lower bound on d(n, t), so h(n) <= d(n, t).
			//
			// The +infinity case is admissible too and is actually load-bearing for the
			// disconnected-subgraph use case:
			//   - If d(n, L) = +inf and d(t, L) finite, the triangle inequality
			//     d(n, t) + d(t, L) >= d(n, L) forces d(n, t) = +inf (n cannot reach t).
			//   - Symmetric for d(L, t) = +inf with d(L, n) finite.
			// So a node only gets h = +inf when it genuinely cannot reach t, and returning null
			// from such a search is correct.
			//
			// The NaN case (both d(n, L) and d(t, L) are +inf, similarly for the other pair)
			// represents a landmark isolated from both endpoints. Math.max propagates NaN, the
			// heap key becomes NaN, and `peek > maxCost` evaluates to false, so the cutoff is
			// silently skipped (a missed optimisation, not a correctness issue).
			//
			// Nodes that cannot reach t but are pushed during exploration get key = g + (+inf)
			// = +inf and sink to the bottom of the heap; they do not affect peek, which always
			// reflects the best finite-keyed reachable candidate.
			if (this.pq.peekCost() > maxCost) {
				return null;
			}
			final int nodeIdx = this.pq.poll();
			if (!hasTurnRestrictions && nodeIdx == endNodeIndex) {
				foundEndNode = true;
				break;
			}
			// if turn restrictions are used, we might be on a colored node, so check for the original node
			if (hasTurnRestrictions && this.graph.isDestination(nodeIdx, endNodeIndex, toLink)) {
				foundEndNode = true;
				int bestNodeIndex = nodeIdx;
				double bestCost = getCost(bestNodeIndex);

				// We could have arrived at this node from different directions.
				// Because of the ALT conditions, the different directions might all have the same estimated cost.
				// Thus, find out which one was the best:
				DAryMinHeap.IntIterator iter = this.pq.iterator();
				while (iter.hasNext()) {
					int candidate = iter.next();
					if (this.graph.isDestination(candidate, endNodeIndex, toLink)) {
						double alternativeCost = getCost(candidate);
						if (alternativeCost < bestCost) {
							bestCost = alternativeCost;
							bestNodeIndex = candidate;
						}
					}
				}
				endNodeIndex = bestNodeIndex;
				break;
			}

			double currTime = getTimeRaw(nodeIdx);
			double currCost = getCost(nodeIdx);

			this.outLI.reset(nodeIdx);
			while (this.outLI.next()) {
				int linkIdx = this.outLI.getLinkIndex();
				int toNode = this.outLI.getToNodeIndex();

				// ignore dead-ends, except if it is a colored copy of the end node
				int deadend = this.astarData.getNodeDeadend(toNode);
				if (deadend >= 0 && deadend != startDeadend && deadend != endDeadend && this.graph.getNode(toNode) != endNode) {
					continue; // it's a dead-end we're not interested in
				}

				// link costs are never negative, so there is no way to improve a node that is not more expensive than the current one
				boolean visited = this.iterationIds[toNode] == this.currentIteration;
				if (visited && getCost(toNode) <= currCost) {
					continue;
				}

				Link link = this.graph.getLink(linkIdx);

				double travelTime = this.tt.getLinkTravelTime(link, currTime, person, vehicle);
				double newTime = currTime + travelTime;
				double travelCost = this.td.getLinkTravelDisutility(link, currTime, person, vehicle);
				double newCost = currCost + travelCost;

				if (visited) {
					// this node was already visited in this route-query
					double oldCost = getCost(toNode);
					if (newCost < oldCost) {
						estimation = getEstimation(toNode);
						// Bounded-search edge-level pruning: skip if the admissible f-value
						// exceeds maxCost. Since h(toNode) <= true remaining cost to target,
						// f = g + h <= true cost through toNode, so f > maxCost implies the
						// path through toNode cannot satisfy the cutoff. Mirrors the
						// cost-bounded pruning in CHLeastCostPathTree.
						if (newCost + estimation > maxCost) {
							continue;
						}
						this.pq.decreaseKey(toNode, newCost + estimation);
						setData(toNode, newCost, newTime, estimation);
						this.comingFrom[toNode] = nodeIdx;
						this.usedLink[toNode] = linkIdx;
					}
				} else {
					estimation = estimateMinTravelcostToDestination(toNode);
					// Bounded-search edge-level pruning (see comment above).
					if (newCost + estimation > maxCost) {
						continue;
					}
					setData(toNode, newCost, newTime, estimation);
					this.pq.insert(toNode, newCost + estimation);
					this.comingFrom[toNode] = nodeIdx;
					this.usedLink[toNode] = linkIdx;
				}
			}
		}

		if (foundEndNode) {
			return constructPath(endNodeIndex, startTime);
		}
		return null;
	}


	/**
	 * With turn restrictions, the route can end at the end node or any of its colored copies. To never overestimate the
	 * remaining costs to any of them, use the lowest costs from and the highest costs to each landmark.
	 */
	private void loadDestinationData(int endNodeIndex) {
		for (int i = 0, n = this.astarData.getLandmarksCount(); i < n; i++) {
			double costFromLandmark = this.astarData.getTravelCostFromLandmark(endNodeIndex, i);
			double costToLandmark = this.astarData.getTravelCostToLandmark(endNodeIndex, i);
			for (int copy = this.astarData.getNextColoredCopy(endNodeIndex); copy >= 0; copy = this.astarData.getNextColoredCopy(copy)) {
				costFromLandmark = Math.min(costFromLandmark, this.astarData.getTravelCostFromLandmark(copy, i));
				costToLandmark = Math.max(costToLandmark, this.astarData.getTravelCostToLandmark(copy, i));
			}
			this.destinationData[2 * i] = costFromLandmark;
			this.destinationData[2 * i + 1] = costToLandmark;
		}
	}

	private double estimateMinTravelcostToDestination(int nodeIdx) {
		/* The ALT algorithm uses two lower bounds for each Landmark:
		 * given: source node S, target node T, landmark L
		 * then, due to the triangle inequality:
		 *  1) ST + TL >= SL --> ST >= SL - TL
		 *  2) LS + ST >= LT --> ST >= LT - LS
		 * The algorithm is interested in the largest possible value of (SL-TL) and (LT-LS),
		 * as this gives the closest approximation for the minimal travel time required to
		 * go from S to T.
		 */
		double best = 0;
		for (int i = 0, n = this.astarData.getLandmarksCount(); i < n; i++) {
			double estimate = estimateMinTravelcostToDestinationForLandmark(nodeIdx, i);
			if (estimate > best) {
				best = estimate;
			}
		}
		return best;
	}

	private double estimateMinTravelcostToDestinationForLandmark(int nodeIdx, int landmarkIdx) {
		double sl = this.astarData.getTravelCostToLandmark(nodeIdx, landmarkIdx);
		double ls = this.astarData.getTravelCostFromLandmark(nodeIdx, landmarkIdx);
		double tl = this.destinationData[2 * landmarkIdx + 1];
		double lt = this.destinationData[2 * landmarkIdx];
		double sltl = sl - tl;
		double ltls = lt - ls;
		return Math.max(sltl, ltls);
	}

	private Path constructPath(int endNodeIndex, double startTime) {
		double travelCost = getCost(endNodeIndex);
		double arrivalTime = getTimeRaw(endNodeIndex);
		if (Double.isInfinite(arrivalTime)) {
			throw new RuntimeException("Undefined time on end node");
		}
		double travelTime = arrivalTime - startTime;

		List<Node> nodes = new ArrayList<>();
		List<Link> links = new ArrayList<>();

		int nodeIndex = endNodeIndex;

		nodes.add(this.graph.getNode(nodeIndex));

		int linkIndex = this.usedLink[nodeIndex];
		nodeIndex = this.comingFrom[nodeIndex];

		while (nodeIndex >= 0) {
			nodes.add(this.graph.getNode(nodeIndex));
			links.add(this.graph.getLink(linkIndex));

			linkIndex = this.usedLink[nodeIndex];
			nodeIndex = this.comingFrom[nodeIndex];
		}

		Collections.reverse(nodes);
		Collections.reverse(links);

		return new Path(nodes, links, travelTime, travelCost);
	}

	private NoPathBehavior noPathBehavior = NoPathBehavior.warning;

	public void setNoPathBehavior(NoPathBehavior value) {
		this.noPathBehavior = value;
	}
}
