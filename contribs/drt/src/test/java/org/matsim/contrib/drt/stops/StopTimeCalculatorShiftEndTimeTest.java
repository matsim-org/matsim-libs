package org.matsim.contrib.drt.stops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.passenger.AcceptedDrtRequest;
import org.matsim.contrib.drt.passenger.DrtRequest;
import org.matsim.contrib.drt.schedule.DefaultDrtStopTask;
import org.matsim.contrib.drt.schedule.DrtStopTask;
import org.matsim.contrib.dvrp.optimizer.Request;

/**
 * The shape of {@link StopTimeCalculator#shiftEndTime} that stop compression relies on: in the begin time, flat up to a
 * threshold, then slope 1, i.e. {@code max(T, beginTime + d)}. Checked for every calculator of this package on a stop with two
 * prebooked pickups (earliest departures 2000 and 2080) and a dropoff, planned from 1900 to 2140.
 */
public class StopTimeCalculatorShiftEndTimeTest {

	private static final double BEGIN = 1900;
	private static final double END = 2140;
	private static final PassengerStopDurationProvider DURATIONS = StaticPassengerStopDurationProvider.of(60, 30);

	private static DrtStopTask stop() {
		DrtStopTask stop = new DefaultDrtStopTask(BEGIN, END, null);
		stop.addPickupRequest(request("a", 2000));
		stop.addPickupRequest(request("b", 2080));
		stop.addDropoffRequest(request("c", 0));
		return stop;
	}

	private static AcceptedDrtRequest request(String id, double earliestStartTime) {
		return AcceptedDrtRequest.newBuilder()
				.request(DrtRequest.newBuilder().id(Id.create(id, Request.class)).build())
				.earliestStartTime(earliestStartTime)
				.latestStartTime(Double.POSITIVE_INFINITY)
				.latestArrivalTime(Double.POSITIVE_INFINITY)
				.maxRideDuration(Double.POSITIVE_INFINITY)
				.plannedPickupTime(0.)
				.plannedDropoffTime(0.)
				.build();
	}

	/** Over begin times 1800..2400 in steps of 5 s: non-decreasing, slope 0 or 1, and once it grows it keeps slope 1. */
	private static void assertFlatThenSlopeOne(StopTimeCalculator calculator) {
		DrtStopTask stop = stop();
		double previous = calculator.shiftEndTime(null, stop, 1800);
		boolean growing = false;
		for (double begin = 1805; begin <= 2400; begin += 5) {
			double end = calculator.shiftEndTime(null, stop, begin);
			double slope = (end - previous) / 5;
			assertTrue(Math.abs(slope) < 1e-9 || Math.abs(slope - 1) < 1e-9,
					calculator.getClass().getSimpleName() + ": slope " + slope + " at " + begin);
			if (growing) {
				assertEquals(1, slope, 1e-9, calculator.getClass().getSimpleName() + ": flat again at " + begin);
			}
			growing |= slope > 0.5;
			previous = end;
		}
	}

	@Test
	void everyCalculatorIsFlatThenGrowsWithSlopeOne() {
		for (StopTimeCalculator calculator : Map.of(
				"default", new DefaultStopTimeCalculator(60),
				"corrected", new CorrectedStopTimeCalculator(60),
				"parallel", new ParallelStopTimeCalculator(DURATIONS),
				"cumulative", new CumulativeStopTimeCalculator(DURATIONS),
				"prebooking", new PrebookingStopTimeCalculator(DURATIONS),
				"minimum duration over prebooking", new MinimumStopDurationAdapter(new PrebookingStopTimeCalculator(DURATIONS), 300))
				.values()) {
			assertFlatThenSlopeOne(calculator);
		}
	}

	/** The prebooking calculator has the waiting: the stop ends at 2140 (B's departure plus boarding) until it begins after 2080. */
	@Test
	void prebookingWaitsForTheLatestEarliestDeparture() {
		StopTimeCalculator calculator = new PrebookingStopTimeCalculator(DURATIONS);
		assertEquals(2140, calculator.shiftEndTime(null, stop(), 1900), 1e-9);
		assertEquals(2140, calculator.shiftEndTime(null, stop(), 2080), 1e-9);
		assertEquals(2160, calculator.shiftEndTime(null, stop(), 2100), 1e-9);
	}
}
