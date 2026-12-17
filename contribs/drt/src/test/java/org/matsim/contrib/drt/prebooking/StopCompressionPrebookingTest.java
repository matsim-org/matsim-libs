package org.matsim.contrib.drt.prebooking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.contrib.drt.optimizer.StopWaypointFactory;
import org.matsim.contrib.drt.optimizer.VehicleDataEntryFactoryImpl;
import org.matsim.contrib.drt.prebooking.PrebookingTestEnvironment.RequestInfo;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.contrib.dvrp.run.AbstractDvrpModeQSimModule;
import org.matsim.core.controler.Controler;
import org.matsim.testcases.MatsimTestUtils;

/**
 * A prebooked pickup stop that waits for a later passenger can begin later and still depart on time. The insertion of new
 * requests may use that waiting time as slack.
 */
public class StopCompressionPrebookingTest {
	@RegisterExtension
	private MatsimTestUtils utils = new MatsimTestUtils();

	/*-
	 * A and B are prebooked at the same origin, A at 2000 and B at 2080. Both are served by one stop: the vehicle arrives at 2015,
	 * A boards until 2075, then the stop waits for B until 2140. A may be picked up until 2300 (maximum wait time 300 s).
	 *
	 * C is submitted at 1702 and can be dropped off on the way. That delays the beginning of the stop to 2118, but the stop still
	 * ends at 2178, before 2300. Only the waiting for B in the stop makes this possible: without it, the vehicle drops off C after
	 * A and B.
	 */
	private PrebookingTestEnvironment run(boolean useWaitingInStops) {
		PrebookingTestEnvironment environment = new PrebookingTestEnvironment(utils) //
				.addVehicle("vehicleA", 5, 5) //
				.addRequest("requestA", 1, 1, 5, 5, 2000.0, 1700.0) //
				.addRequest("requestB", 1, 1, 5, 5, 2080.0, 1701.0) //
				.addRequest("requestC", 5, 5, 1, 3, 1702.0, 1702.0) //
				.configure(300.0, 2.0, 1800.0, 60.0) //
				.endTime(10.0 * 3600.0);

		Controler controller = environment.build();
		PrebookingTest.installPrebooking(controller);

		if (!useWaitingInStops) {
			controller.addOverridingQSimModule(new AbstractDvrpModeQSimModule("drt") {
				@Override
				protected void configureQSim() {
					bindModal(VehicleDataEntryFactoryImpl.class).toProvider(modalProvider(
							getter -> new VehicleDataEntryFactoryImpl(getter.getModal(DvrpLoadType.class),
									getter.getModal(StopWaypointFactory.class))));
				}
			});
		}

		controller.run();
		return environment;
	}

	@Test
	void newRequestUsesWaitingInsidePrebookedStop() {
		Map<String, RequestInfo> info = run(true).getRequestInfo();

		info.values().forEach(r -> assertFalse(r.rejected));

		// C is dropped off before the vehicle picks up A and B
		assertEquals(1804.0, info.get("requestC").pickupTime, 1e-3);
		assertEquals(1973.0, info.get("requestC").dropoffTime, 1e-3);

		// the stop for A and B begins later, but still in time
		assertEquals(2178.0, info.get("requestA").pickupTime, 1e-3);
		assertEquals(2178.0, info.get("requestB").pickupTime, 1e-3);
		assertTrue(info.get("requestA").pickupTime <= 2000.0 + 300.0);
		assertEquals(2347.0, info.get("requestA").dropoffTime, 1e-3);
		assertEquals(2347.0, info.get("requestB").dropoffTime, 1e-3);
	}

	@Test
	void withoutWaitingInsideStops_newRequestIsDroppedOffAfterThePrebookedStop() {
		Map<String, RequestInfo> info = run(false).getRequestInfo();

		info.values().forEach(r -> assertFalse(r.rejected));

		assertEquals(1804.0, info.get("requestC").pickupTime, 1e-3);
		assertEquals(2225.0, info.get("requestC").dropoffTime, 1e-3);

		assertEquals(2075.0, info.get("requestA").pickupTime, 1e-3);
		assertEquals(2140.0, info.get("requestB").pickupTime, 1e-3);
		assertEquals(2412.0, info.get("requestA").dropoffTime, 1e-3);
	}
}
