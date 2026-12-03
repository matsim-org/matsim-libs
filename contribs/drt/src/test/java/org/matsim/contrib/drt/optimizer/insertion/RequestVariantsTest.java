package org.matsim.contrib.drt.optimizer.insertion;

import static org.matsim.contrib.drt.passenger.StopCandidatesTestUtils.candidate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.optimizer.constraints.DrtRouteConstraints;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.passenger.RequestStopCandidate;
import org.matsim.contrib.drt.passenger.RequestStopCandidates;
import org.matsim.contrib.drt.passenger.StopCandidatesTestUtils;
import org.matsim.contrib.dvrp.optimizer.Request;
import org.matsim.testcases.fakes.FakeLink;

/**
 * Tests how the stop candidates of a request are turned into request variants.
 */
public class RequestVariantsTest {
	private static final double MAX_WAIT = 600;
	private static final double MAX_TRAVEL = 1800;
	private static final double EARLIEST = 1000; // arrival at the request's own pickup stop

	private final Link from = link("from");
	private final Link to = link("to");
	private final Link accessFar = link("accessFar");
	private final Link accessNear = link("accessNear");
	private final Link egressFar = link("egressFar");

	private final DrtRouteConstraints constraints = new DrtRouteConstraints(MAX_TRAVEL, 3600, MAX_WAIT, 300, 0, true);

	@Test
	void withoutCandidates_onlyTheRequestItself() {
		DrtRequest request = builder().build();
		var variants = RequestVariants.of(request);
		assertThat(variants).hasSize(1);
		assertThat(variants.getFirst().request()).isSameAs(request);
		assertThat(variants.getFirst().index()).isZero();
		assertThat(variants.getFirst().walkDuration()).isZero();
	}

	@Test
	void firstVariantIsTheRequestWithItsWalkingDurations() {
		DrtRequest request = builder().stopCandidates(candidates(60, 30,
				List.of(candidate(accessFar, 180)), List.of())).build();

		var variants = RequestVariants.of(request);
		assertThat(variants).hasSize(2);
		assertThat(variants.getFirst().request()).isSameAs(request);
		assertThat(variants.getFirst().accessWalkDuration()).isEqualTo(60);
		assertThat(variants.getFirst().egressWalkDuration()).isEqualTo(30);
		assertThat(variants.get(1).index()).isEqualTo(1);
	}

	@Test
	void fartherPickupStop_laterEarliestStart_sameLatestArrival() {
		DrtRequest request = builder().stopCandidates(candidates(60, 30,
				List.of(candidate(accessFar, 180)), List.of())).build();

		var variant = RequestVariants.of(request).get(1);
		DrtRequest v = variant.request();
		assertThat(v.getId()).isEqualTo(request.getId());
		assertThat(v.getPassengerIds()).isEqualTo(request.getPassengerIds());
		assertThat(v.getFromLink()).isSameAs(accessFar);
		assertThat(v.getToLink()).isSameAs(to);
		assertThat(v.getStopCandidates()).isEmpty();
		assertThat(variant.accessWalkDuration()).isEqualTo(180);
		assertThat(variant.egressWalkDuration()).isEqualTo(30);

		// departure at the origin: 1000 - 60 = 940; arrival at the farther stop: 940 + 180 = 1120
		assertThat(v.getEarliestStartTime()).isEqualTo(1120);
		// same latest pickup as at the request's own stop: the longer walk is taken from the waiting budget
		assertThat(v.getLatestStartTime()).isEqualTo(request.getLatestStartTime());
		assertThat(v.getLatestStartTime()).isEqualTo(EARLIEST + MAX_WAIT);
		assertThat(v.getConstraints().maxWaitDuration()).isEqualTo(MAX_WAIT - 120);
		// latest arrival at the destination unchanged
		assertThat(v.getLatestArrivalTime()).isEqualTo(request.getLatestArrivalTime());
		assertThat(v.getConstraints().maxRideDuration()).isEqualTo(constraints.maxRideDuration());
	}

	@Test
	void nearerPickupStop_earlierEarliestStart() {
		DrtRequest request = builder().stopCandidates(candidates(60, 0,
				List.of(candidate(accessNear, 20)), List.of())).build();

		DrtRequest v = RequestVariants.of(request).get(1).request();
		assertThat(v.getEarliestStartTime()).isEqualTo(EARLIEST - 40);
		// the latest pickup is the same for all stops of the request
		assertThat(v.getLatestStartTime()).isEqualTo(request.getLatestStartTime());
		assertThat(v.getLatestArrivalTime()).isEqualTo(request.getLatestArrivalTime());
	}

	/**
	 * Walking farther must not allow a later pickup: all variants share the latest pickup of the request. A stop that
	 * the passenger cannot reach before that time is not a variant.
	 */
	@Test
	void pickupStopsBeyondTheLatestPickupAreSkipped() {
		// own stop reached at 1000, latest pickup 1600; departure at the origin 1000 - 60 = 940
		DrtRequest request = builder().stopCandidates(candidates(60, 0,
				List.of(candidate(accessFar, 60 + MAX_WAIT), candidate(accessNear, 61 + MAX_WAIT)),
				List.of())).build();

		// accessFar: reached at 940 + 660 = 1600 = latest pickup -> kept (zero-length window)
		// accessNear: reached at 1601 > latest pickup -> skipped
		var variants = RequestVariants.of(request);
		assertThat(variants).extracting(v -> v.request().getFromLink().getId().toString())
				.containsExactly("from", "accessFar");
		assertThat(variants).allMatch(v -> v.request().getLatestStartTime() == request.getLatestStartTime());
	}

	@Test
	void fartherDropoffStop_earlierLatestArrival() {
		DrtRequest request = builder().stopCandidates(candidates(0, 30, List.of(),
				List.of(candidate(egressFar, 130)))).build();

		DrtRequest v = RequestVariants.of(request).get(1).request();
		assertThat(v.getToLink()).isSameAs(egressFar);
		assertThat(v.getEarliestStartTime()).isEqualTo(EARLIEST);
		// 100 s more walking after the dropoff, so the vehicle must arrive 100 s earlier
		assertThat(v.getLatestArrivalTime()).isEqualTo(request.getLatestArrivalTime() - 100);
	}

	@Test
	void allCombinations_sameLinkSkipped() {
		DrtRequest request = builder().stopCandidates(candidates(0, 0,
				List.of(candidate(accessFar, 100)), List.of(candidate(accessFar, 100)))).build();

		// (from,to)=request, (from,accessFar), (accessFar,to); (accessFar,accessFar) is skipped
		var variants = RequestVariants.of(request);
		assertThat(variants).hasSize(3);
		assertThat(variants).noneMatch(v -> v.request().getFromLink() == v.request().getToLink());
		assertThat(variants).extracting(RequestVariant::index).containsExactly(0, 1, 2);
	}

	/**
	 * Several stops may lie on the same link (e.g. one per direction or per platform). Such duplicates must not lead to
	 * several identical variants: the first candidate per link is kept, the request's own stop always wins.
	 */
	@Test
	void candidatesOnTheSameLink_onlyFirstKept() {
		DrtRequest request = builder().stopCandidates(candidates(60, 30,
				List.of(candidate(from, 90), candidate(accessFar, 100),
						candidate(accessFar, 150)),
				List.of(candidate(to, 50), candidate(egressFar, 130),
						candidate(egressFar, 200)))).build();

		// pickup {from, accessFar} x dropoff {to, egressFar}
		var variants = RequestVariants.of(request);
		assertThat(variants).hasSize(4);
		assertThat(variants).extracting(RequestVariant::index).containsExactly(0, 1, 2, 3);
		assertThat(variants).extracting(v -> v.request().getFromLink().getId() + "-" + v.request().getToLink().getId())
				.doesNotHaveDuplicates();

		// the request's own stops keep their own walking durations
		assertThat(variants).filteredOn(v -> v.request().getFromLink() == from)
				.allMatch(v -> v.accessWalkDuration() == 60);
		assertThat(variants).filteredOn(v -> v.request().getToLink() == to)
				.allMatch(v -> v.egressWalkDuration() == 30);
		// of the duplicated alternatives, the first one is kept
		assertThat(variants).filteredOn(v -> v.request().getFromLink() == accessFar)
				.allMatch(v -> v.accessWalkDuration() == 100);
		assertThat(variants).filteredOn(v -> v.request().getToLink() == egressFar)
				.allMatch(v -> v.egressWalkDuration() == 130);
	}

	/**
	 * Far pickup and dropoff stops can use up the whole travel budget between the two stops. Such a variant can never
	 * be feasible and is not created, so that no detour paths are calculated for it.
	 */
	@Test
	void variantsWithoutTravelBudgetAreSkipped() {
		// own stops without walking: departure at the origin 1000, latest arrival at the destination 1000 + 1800 = 2800;
		// generous max wait, so that only the travel budget limits the variants
		DrtRequest request = builder().constraints(new DrtRouteConstraints(MAX_TRAVEL, 3600, 3600, 300, 0, true))
				.stopCandidates(candidates(0, 0,
				List.of(candidate(accessFar, 1000), candidate(accessNear, 1100)),
				List.of(candidate(egressFar, 800)))).build();

		// (accessFar, egressFar): earliest start 2000, latest arrival 2800 - 800 = 2000 -> no budget, skipped
		// (accessNear, egressFar): earliest start 2100 > latest arrival 2000 -> skipped
		var variants = RequestVariants.of(request);
		assertThat(variants).extracting(v -> v.request().getFromLink().getId() + "-" + v.request().getToLink().getId())
				.containsExactly("from-to", "from-egressFar", "accessFar-to", "accessNear-to");
		assertThat(variants).extracting(RequestVariant::index).containsExactly(0, 1, 2, 3);
		assertThat(variants).allMatch(v -> v.request().getLatestArrivalTime() > v.request().getEarliestStartTime());
	}

	@Test
	void copyOfRequestKeepsCandidates() {
		// as in DrtRequestInsertionRetryQueue
		DrtRequest request = builder().stopCandidates(candidates(60, 30,
				List.of(candidate(accessFar, 180)), List.of())).build();
		DrtRequest copy = DrtRequest.newBuilder(request).build();
		assertThat(copy.getStopCandidates()).isEqualTo(request.getStopCandidates());
		assertThat(RequestVariants.of(copy)).hasSize(2);
	}

	@Test
	void negativeWalkDurationIsRejected() {
		assertThatThrownBy(() -> candidates(-1, 0, List.of(), List.of()))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> candidate(accessFar, -1)).isInstanceOf(IllegalArgumentException.class);
	}

	private DrtRequest.Builder builder() {
		return DrtRequest.newBuilder()
				.id(Id.create("r", Request.class))
				.passengerIds(List.of(Id.createPersonId("p")))
				.mode("drt")
				.fromLink(from)
				.toLink(to)
				.earliestDepartureTime(EARLIEST)
				.constraints(constraints);
	}

	private RequestStopCandidates candidates(double accessWalkDuration, double egressWalkDuration,
			List<RequestStopCandidate> alternativeAccess, List<RequestStopCandidate> alternativeEgress) {
		return StopCandidatesTestUtils.candidates(from, accessWalkDuration, to, egressWalkDuration, alternativeAccess,
				alternativeEgress);
	}

	private static Link link(String id) {
		return new FakeLink(Id.createLinkId(id));
	}
}
