package org.matsim.contrib.drt.passenger;

import java.util.Objects;

import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.dvrp.router.RoutedStopCandidates;

import com.google.common.base.Preconditions;

/**
 * One stop candidate of a request ({@link RequestStopCandidates}). A stop at which a passenger can be picked up (access) or dropped off (egress): the routed candidate (link id,
 * coordinate, walk between the passenger's origin/destination and the stop) and its link resolved in the DRT network,
 * which the insertion search needs.
 */
public record RequestStopCandidate(RoutedStopCandidates.Candidate candidate, Link link) {
	public RequestStopCandidate {
		Objects.requireNonNull(candidate, "candidate");
		Objects.requireNonNull(link, "link");
		Preconditions.checkArgument(link.getId().equals(candidate.linkId()),
				"link %s does not match the candidate's link %s", link.getId(), candidate.linkId());
	}

	public double walkDuration() {
		return candidate.walkDuration();
	}

	public double walkDistance() {
		return candidate.walkDistance();
	}
}
