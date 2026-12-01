package org.matsim.contrib.drt.passenger;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.matsim.contrib.dvrp.router.RoutedStopCandidates;

/**
 * Stop candidates of a {@link DrtRequest}: the preferred (routed) stops, which are the request's own from/to links, and
 * the alternative access (pickup) and egress (dropoff) stops. The preferred stops are not repeated in the lists of
 * alternatives. The content is that of {@link RoutedStopCandidates}, combined over the passengers of the request and
 * with the links resolved in the DRT network.
 * <p>
 * The insertion search turns the combinations into request variants, see
 * {@code org.matsim.contrib.drt.optimizer.insertion.RequestVariants}.
 */
public record DrtStopCandidates(DrtStopCandidate preferredAccess, DrtStopCandidate preferredEgress,
								List<DrtStopCandidate> alternativeAccess, List<DrtStopCandidate> alternativeEgress) {
	public DrtStopCandidates {
		Objects.requireNonNull(preferredAccess, "preferredAccess");
		Objects.requireNonNull(preferredEgress, "preferredEgress");
		alternativeAccess = List.copyOf(Objects.requireNonNull(alternativeAccess, "alternativeAccess"));
		alternativeEgress = List.copyOf(Objects.requireNonNull(alternativeEgress, "alternativeEgress"));
	}

	public double accessWalkDuration() {
		return preferredAccess.walkDuration();
	}

	public double egressWalkDuration() {
		return preferredEgress.walkDuration();
	}

	/**
	 * @return the candidates in the network-independent form of the route and the events, preferred stop first
	 */
	public RoutedStopCandidates toRouted() {
		return new RoutedStopCandidates(routed(preferredAccess, alternativeAccess),
				routed(preferredEgress, alternativeEgress));
	}

	private static List<RoutedStopCandidates.Candidate> routed(DrtStopCandidate preferred,
			List<DrtStopCandidate> alternatives) {
		List<RoutedStopCandidates.Candidate> candidates = new ArrayList<>(alternatives.size() + 1);
		candidates.add(preferred.candidate());
		alternatives.forEach(alternative -> candidates.add(alternative.candidate()));
		return candidates;
	}
}
