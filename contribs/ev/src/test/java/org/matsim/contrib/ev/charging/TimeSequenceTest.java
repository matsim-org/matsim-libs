package org.matsim.contrib.ev.charging;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.matsim.contrib.ev.charging.TimeSequence.Breakpoint;
import org.matsim.contrib.ev.charging.TimeSequence.Slot;

/**
 * @author Sebastian Hörl (sebhoerl)
 */
public class TimeSequenceTest {
	@Test
	public void testAt() {
		TimeSequence<String> sequence = TimeSequence.of(
				List.of(1000.0, 2000.0, 3000.0),
				List.of("a", "b", "c"), "z");

		assertEquals("z", sequence.at(250.0));
		assertEquals("a", sequence.at(1250.0));
		assertEquals("b", sequence.at(2250.0));
		assertEquals("c", sequence.at(3250.0));
	}

	@Test
	public void testAfter() {
		TimeSequence<String> sequence = TimeSequence.of(
				List.of(1000.0, 2000.0, 3000.0),
				List.of("a", "b", "c"), "z");

		{
			var list = sequence.after(1990).collect(Collectors.toList());
			assertEquals(2, list.size());
			assertEquals(2000.0, list.get(0).time());
			assertEquals(3000.0, list.get(1).time());
		}

		{
			var list = sequence.after(2000).collect(Collectors.toList());
			assertEquals(2, list.size());
			assertEquals(2000.0, list.get(0).time());
			assertEquals(3000.0, list.get(1).time());
		}
	}

	@Test
	public void testUntil() {
		TimeSequence<String> sequence = TimeSequence.of(
				List.of(1000.0, 2000.0, 3000.0),
				List.of("a", "b", "c"), "z");

		{
			var list = sequence.until(1990).collect(Collectors.toList());
			assertEquals(1, list.size());
			assertEquals(1000.0, list.get(0).time());
		}

		{
			var list = sequence.until(2000).collect(Collectors.toList());
			assertEquals(1, list.size());
			assertEquals(1000.0, list.get(0).time());
		}
	}

	@Test
	public void testBetween() {
		TimeSequence<String> sequence = TimeSequence.of(
				List.of(1000.0, 2000.0, 3000.0),
				List.of("a", "b", "c"), "z");

		{
			var list = sequence.between(800.0, 2100.0).collect(Collectors.toList());
			assertEquals(2, list.size());
			assertEquals(1000.0, list.get(0).time());
			assertEquals(2000.0, list.get(1).time());
		}

		{
			var list = sequence.between(1000.0, 2000.0).collect(Collectors.toList());
			assertEquals(1, list.size());
			assertEquals(1000.0, list.get(0).time());
		}
	}

	@Test
	public void testBuilder() {
		TimeSequence<String> sequence = TimeSequence.builder("z") //
				.breakpoint(1000.0, "a") //
				.breakpoint(2000.0, "b") //
				.breakpoint(1000.0, "a2") //
				.build();

		assertEquals(2, sequence.size());

		assertEquals(1000.0, sequence.at(0).time());
		assertEquals(2000.0, sequence.at(1).time());

		assertEquals("a2", sequence.at(0).value());
		assertEquals("b", sequence.at(1).value());

		assertEquals("z", sequence.baseValue());
	}

	@Test
	public void testSlots() {
		TimeSequence<String> sequence = TimeSequence.of(
				List.of(1000.0, 2000.0, 3000.0),
				List.of("a", "b", "c"), "z");

		var slots = sequence.slots();

		assertEquals(4, slots.size());
		assertEquals(new Slot<String>(Double.NEGATIVE_INFINITY, 1000.0, "z"), slots.get(0));
		assertEquals(new Slot<String>(1000.0, 2000.0, "a"), slots.get(1));
		assertEquals(new Slot<String>(2000.0, 3000.0, "b"), slots.get(2));
		assertEquals(new Slot<String>(3000.0, Double.POSITIVE_INFINITY, "c"), slots.get(3));
	}

	@Test
	public void testSlotsBetween() {
		TimeSequence<String> sequence = TimeSequence.of(
				List.of(1000.0, 2000.0, 3000.0),
				List.of("a", "b", "c"), "z");

		{
			var slots = sequence.slots(500.0, 3500.0);

			assertEquals(4, slots.size());
			assertEquals(new Slot<String>(500.0, 1000.0, "z"), slots.get(0));
			assertEquals(new Slot<String>(1000.0, 2000.0, "a"), slots.get(1));
			assertEquals(new Slot<String>(2000.0, 3000.0, "b"), slots.get(2));
			assertEquals(new Slot<String>(3000.0, 3500.0, "c"), slots.get(3));
		}

		{
			var slots = sequence.slots(1500.0, 2500.0);

			assertEquals(2, slots.size());
			assertEquals(new Slot<String>(1500.0, 2000.0, "a"), slots.get(0));
			assertEquals(new Slot<String>(2000.0, 2500.0, "b"), slots.get(1));
		}

		{
			var slots = sequence.slots(2000.0, 2500.0);

			assertEquals(1, slots.size());
			assertEquals(new Slot<String>(2000.0, 2500.0, "b"), slots.get(0));
		}

		{
			var slots = sequence.slots(1500.0, 2000.0);

			assertEquals(1, slots.size());
			assertEquals(new Slot<String>(1500.0, 2000.0, "a"), slots.get(0));
		}

		{
			var slots = sequence.slots(0.0, 500.0);

			assertEquals(1, slots.size());
			assertEquals(new Slot<String>(0.0, 500.0, "z"), slots.get(0));
		}
	}

	@Test
	public void testSlotBuilder() {
		TimeSequence<String> sequence = TimeSequence.slotBuilder("z")
				.slot(1000.0, 2000.0, "a")
				.slot(2000.0, 3000.0, "b")
				.build();

		var list = sequence.breakpoints();

		assertEquals(3, list.size());
		assertEquals(new Breakpoint<>(1000.0, "a"), list.get(0));
		assertEquals(new Breakpoint<>(2000.0, "b"), list.get(1));
		assertEquals(new Breakpoint<>(3000.0, "z"), list.get(2));
	}

	@Test
	public void testRebuildSlots() {
		TimeSequence<String> sequence = TimeSequence.of(
				List.of(1000.0, 2000.0, 3000.0),
				List.of("a", "b", "c"), "z");

		TimeSequence.SlotBuilder<String> builder = TimeSequence.slotBuilder("z");
		for (var slot : sequence.slots()) {
			builder.slot(slot, slot.value() + "2");
		}

		TimeSequence<String> sequence2 = builder.build();
		var breakpoints = sequence2.breakpoints();

		assertEquals(3, breakpoints.size());
		assertEquals(new Breakpoint<String>(1000.0, "a2"), breakpoints.get(0));
		assertEquals(new Breakpoint<String>(2000.0, "b2"), breakpoints.get(1));
		assertEquals(new Breakpoint<String>(3000.0, "c2"), breakpoints.get(2));
	}

	@Test
	public void testReadDouble_simple() {
		TimeSequence<Double> sequence = TimeSequence.readDouble("1.0;1000.0=2.0;2000.0=3.0");

		assertEquals(1.0, sequence.baseValue());
		assertEquals(2, sequence.size());
		assertEquals(1.0, sequence.at(0.0));
		assertEquals(2.0, sequence.at(1000.0));
		assertEquals(2.0, sequence.at(1500.0));
		assertEquals(3.0, sequence.at(2000.0));
		assertEquals(3.0, sequence.at(3000.0));
	}

	@Test
	public void testReadDouble_singleValue() {
		TimeSequence<Double> sequence = TimeSequence.readDouble("5.0");

		assertEquals(5.0, sequence.baseValue());
		assertEquals(0, sequence.size());
		assertEquals(5.0, sequence.at(0.0));
		assertEquals(5.0, sequence.at(1000.0));
	}

	@Test
	public void testReadDouble_negativeValues() {
		TimeSequence<Double> sequence = TimeSequence.readDouble("-1.5;-500.0=-2.5");

		assertEquals(-1.5, sequence.baseValue());
		assertEquals(1, sequence.size());
		assertEquals(-1.5, sequence.at(-1000.0));
		assertEquals(-2.5, sequence.at(-500.0));
		assertEquals(-2.5, sequence.at(0.0));
	}

	@Test
	public void testWriteDouble_roundTrip() {
		TimeSequence<Double> original = TimeSequence.of(
				List.of(1000.0, 2000.0, 3000.0),
				List.of(1.5, 2.5, 3.5), 0.0);

		String written = TimeSequence.write(original);
		TimeSequence<Double> read = TimeSequence.readDouble(written);

		assertEquals(original.baseValue(), read.baseValue());
		assertEquals(original.size(), read.size());
		assertEquals(0.0, read.at(500.0));
		assertEquals(1.5, read.at(1000.0));
		assertEquals(2.5, read.at(2000.0));
		assertEquals(3.5, read.at(3000.0));
	}

	@Test
	public void testWriteDouble_singleValue() {
		TimeSequence<Double> sequence = TimeSequence.empty(42.0);
		String written = TimeSequence.write(sequence);

		assertEquals("42.0", written);
		TimeSequence<Double> read = TimeSequence.readDouble(written);
		assertEquals(42.0, read.baseValue());
		assertEquals(0, read.size());
	}

	@Test
	public void testReadInteger() {
		TimeSequence<Integer> sequence = TimeSequence.readInteger("0;1000.0=1;2000.0=2");

		assertEquals(0, sequence.baseValue());
		assertEquals(2, sequence.size());
		assertEquals(0, sequence.at(0.0));
		assertEquals(1, sequence.at(1000.0));
		assertEquals(2, sequence.at(2000.0));
	}

	@Test
	public void testReadBoolean() {
		TimeSequence<Boolean> sequence = TimeSequence.readBoolean("false;500.0=true");

		assertEquals(false, sequence.baseValue());
		assertEquals(1, sequence.size());
		assertEquals(false, sequence.at(0.0));
		assertEquals(false, sequence.at(499.0));
		assertEquals(true, sequence.at(500.0));
		assertEquals(true, sequence.at(1000.0));
	}

	@Test
	public void testRead_writeRoundTrip_string() {
		TimeSequence<String> original = TimeSequence.of(
				List.of(100.0, 200.0),
				List.of("a", "b"), "z");

		String written = TimeSequence.write(original);
		TimeSequence<String> read = TimeSequence.read(written, s -> s);

		assertEquals(original.baseValue(), read.baseValue());
		assertEquals(original.size(), read.size());
		assertEquals("z", read.at(50.0));
		assertEquals("a", read.at(100.0));
		assertEquals("b", read.at(200.0));
	}

	@Test
	public void testSpecificFold() {
		TimeSequence<Double> a = TimeSequence.readDouble("0.0;39224=0.1;64949=0.0");
		TimeSequence<Double> b = TimeSequence.readDouble("0.5");

		var fold = TimeSequence.fold(a, b);
		assertEquals(2, fold.size());

		assertEquals(fold.baseValue().first(), 0.0);
		assertEquals(fold.baseValue().second(), 0.5);

		assertEquals(fold.at(40000.0).first(), 0.1);
		assertEquals(fold.at(40000.0).second(), 0.5);

		assertEquals(fold.at(65000.0).first(), 0.0);
		assertEquals(fold.at(40000.0).second(), 0.5);

	}

	@Test
	public void testFoldConstants() {
		var folded = TimeSequence.fold(TimeSequence.of(2.0), TimeSequence.of("price"));

		assertEquals(new TimeSequence.Pair<>(2.0, "price"), folded.baseValue());
		assertEquals(List.of(), folded.breakpoints());
		assertEquals(folded.baseValue(), folded.at(100.0));
	}

	@Test
	public void testFoldConstantFirstSequence() {
		var folded = TimeSequence.fold(TimeSequence.of(1000.0),
			TimeSequence.readDouble("0.6;17.5=0.2;93.25=0.4"));

		assertEquals(new TimeSequence.Pair<>(1000.0, 0.6), folded.baseValue());
		assertEquals(List.of(
			new Breakpoint<>(17.5, new TimeSequence.Pair<>(1000.0, 0.2)),
			new Breakpoint<>(93.25, new TimeSequence.Pair<>(1000.0, 0.4))), folded.breakpoints());
		assertEquals(new TimeSequence.Pair<>(1000.0, 0.6), folded.at(17.49));
		assertEquals(new TimeSequence.Pair<>(1000.0, 0.2), folded.at(17.5));
		assertEquals(new TimeSequence.Pair<>(1000.0, 0.4), folded.at(120.0));
	}

	@Test
	public void testFoldInterleavedBreakpointsWithEitherSequenceEndingFirst() {
		var a = TimeSequence.readDouble("0.0;17.5=1000.0;82.5=0.0");
		var b = TimeSequence.readDouble("0.6;45.25=0.2;110.5=0.4;143.25=0.8");
		var folded = TimeSequence.fold(a, b);

		assertEquals(new TimeSequence.Pair<>(0.0, 0.6), folded.baseValue());
		assertEquals(List.of(
			new Breakpoint<>(17.5, new TimeSequence.Pair<>(1000.0, 0.6)),
			new Breakpoint<>(45.25, new TimeSequence.Pair<>(1000.0, 0.2)),
			new Breakpoint<>(82.5, new TimeSequence.Pair<>(0.0, 0.2)),
			new Breakpoint<>(110.5, new TimeSequence.Pair<>(0.0, 0.4)),
			new Breakpoint<>(143.25, new TimeSequence.Pair<>(0.0, 0.8))), folded.breakpoints());

		// Reversing the inputs also exercises an exhausted second queue.
		var reversed = TimeSequence.fold(b, a);
		assertEquals(new TimeSequence.Pair<>(0.6, 0.0), reversed.baseValue());
		assertEquals(folded.breakpoints().stream().map(point -> new Breakpoint<>(point.time(),
			new TimeSequence.Pair<>(point.value().second(), point.value().first()))).toList(),
			reversed.breakpoints());
		assertEquals(new TimeSequence.Pair<>(0.0, 0.8), folded.at(200.0));
		assertEquals(new TimeSequence.Pair<>(0.8, 0.0), reversed.at(200.0));
	}

	@Test
	public void testFoldSimultaneousBreakpoints() {
		var folded = TimeSequence.fold(
			TimeSequence.readDouble("0.0;17.5=1000.0;82.5=0.0"),
			TimeSequence.readDouble("0.6;17.5=0.2;82.5=0.4"));

		// Both values must change at once, without duplicate timestamps or a stale component.
		assertEquals(List.of(
			new Breakpoint<>(17.5, new TimeSequence.Pair<>(1000.0, 0.2)),
			new Breakpoint<>(82.5, new TimeSequence.Pair<>(0.0, 0.4))), folded.breakpoints());
		assertEquals(new TimeSequence.Pair<>(0.0, 0.6), folded.at(17.49));
		assertEquals(new TimeSequence.Pair<>(1000.0, 0.2), folded.at(17.5));
		assertEquals(new TimeSequence.Pair<>(0.0, 0.4), folded.at(82.5));
	}
}
