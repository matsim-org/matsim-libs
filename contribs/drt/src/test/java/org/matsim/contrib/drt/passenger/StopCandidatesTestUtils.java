package org.matsim.contrib.drt.passenger;

import java.util.List;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.dvrp.router.RoutedStopCandidates;

/**
 * Builds stop candidates for tests that only need links and walk durations (coordinate at the origin, walk distance
 * of 1 m per second of walking).
 */
public final class StopCandidatesTestUtils {
	private StopCandidatesTestUtils() {
	}

	public static RequestStopCandidate candidate(Link link, double walkDuration) {
		return new RequestStopCandidate(
				new RoutedStopCandidates.Candidate(link.getId(), new Coord(0, 0), walkDuration, walkDuration), link);
	}

	public static RequestStopCandidates candidates(Link from, double accessWalkDuration, Link to, double egressWalkDuration,
			List<RequestStopCandidate> alternativeAccess, List<RequestStopCandidate> alternativeEgress) {
		return new RequestStopCandidates(candidate(from, accessWalkDuration), candidate(to, egressWalkDuration),
				alternativeAccess, alternativeEgress);
	}
}
