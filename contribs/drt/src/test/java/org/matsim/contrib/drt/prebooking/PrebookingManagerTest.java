package org.matsim.contrib.drt.prebooking;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.dvrp.passenger.PassengerRequestCreator;
import org.matsim.core.network.NetworkUtils;

public class PrebookingManagerTest {
	@Test
	void requiresDrtRequestCreator() {
		// stop candidates are passed to the DrtRequestCreator, so another creator must fail loudly instead of silently
		// losing them
		PassengerRequestCreator otherCreator = (id, passengerIds, routes, fromLink, toLink, departureTime,
				submissionTime) -> null;

		assertThatThrownBy(() -> new PrebookingManager("drt", NetworkUtils.createNetwork(), otherCreator, null, null,
				null, null, null, false))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("Prebooking requires a DrtRequestCreator");
	}
}
