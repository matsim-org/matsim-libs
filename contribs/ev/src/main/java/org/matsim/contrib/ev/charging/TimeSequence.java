package org.matsim.contrib.ev.charging;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.function.Function;
import java.util.stream.Stream;

import com.google.common.base.Preconditions;

import jakarta.annotation.Nullable;

/**
 * Multi-purpose class to save time sequences.
 *
 * By default, the sequence has the base value.
 *
 * The base value is modulated by breakpoints. Each breakpoint has a timestamp
 * and a value. The value of the sequence changes at every breakpoint.
 *
 */
public class TimeSequence<T> {
    public record Breakpoint<T>(double time, T value) {
    }

    private final T baseValue;
    private final ArrayList<Breakpoint<T>> breakpoints;

    private TimeSequence(List<Breakpoint<T>> breakpoints, T baseValue) {
        this.baseValue = baseValue;
        this.breakpoints = new ArrayList<>(breakpoints);

        // bring in chronological order
        Collections.sort(this.breakpoints, Comparator.comparing(Breakpoint::time));

        // remove irrelevant breakpoints
        Iterator<Breakpoint<T>> iterator = this.breakpoints.iterator();
        T currentValue = baseValue;

        while (iterator.hasNext()) {
            Breakpoint<T> currentBreakpoint = iterator.next();

            if (currentBreakpoint.value == currentValue) {
                iterator.remove();
            } else {
                currentValue = currentBreakpoint.value;
            }
        }
    }

    public TimeSequence<T> copy() {
        return new TimeSequence<>(breakpoints, baseValue);
    }

    /**
     * Constructs a TimeSequence
     */
    static public <T> TimeSequence<T> of(List<Breakpoint<T>> breakpoints, T baseValue) {
        return new TimeSequence<>(breakpoints, baseValue);
    }

    /**
     * Constructs an empty TimeSequence with a specific base value.
     */
    static public <T> TimeSequence<T> empty(T baseValue) {
        return of(Collections.emptyList(), baseValue);
    }

    /**
     * Constructs a TimeSequence. The value of the last breakpoint will become the
     * base value.
     */
    static public <T> TimeSequence<T> of(List<Breakpoint<T>> breakpoints) {
        Preconditions.checkArgument(breakpoints.size() > 0);

        Collections.sort(breakpoints, Comparator.comparing(Breakpoint::time));
        return of(breakpoints, breakpoints.get(breakpoints.size() - 1).value);
    }

    /**
     * Constructs a constant TimeSequence
     */
    static public <T> TimeSequence<T> of(T baseValue) {
        return new TimeSequence<>(Collections.emptyList(), baseValue);
    }

    static private <T> ArrayList<Breakpoint<T>> wrap(List<Double> times, List<T> values) {
        ArrayList<Breakpoint<T>> breakpoints = new ArrayList<>();

        for (int k = 0; k < times.size(); k++) {
            breakpoints.add(new Breakpoint<T>(times.get(k), values.get(k)));
        }

        return breakpoints;
    }

    /**
     * Constructs a TimeSequence from two separate lists of times and values and a
     * base value
     */
    static public <T> TimeSequence<T> of(List<Double> times, List<T> values, T baseValue) {
        Preconditions.checkArgument(times.size() == values.size());
        return new TimeSequence<>(wrap(times, values), baseValue);
    }

    /**
     * Constructs a TimeSequence from two separate lists of times. The last value
     * will become the base value.
     */
    static public <T> TimeSequence<T> of(List<Double> times, List<T> values) {
        Preconditions.checkArgument(times.size() > 0);
        Preconditions.checkArgument(times.size() == values.size());

        ArrayList<Breakpoint<T>> breakpoints = wrap(times, values);
        Collections.sort(breakpoints, Comparator.comparing(Breakpoint::time));

        return new TimeSequence<>(breakpoints, breakpoints.get(0).value);
    }

    public boolean empty() {
        return breakpoints.isEmpty();
    }

    public int size() {
        return breakpoints.size();
    }

    public List<Breakpoint<T>> breakpoints() {
        return Collections.unmodifiableList(breakpoints);
    }

    /**
     * Returns the breakpoint at a specific index.
     */
    public Breakpoint<T> at(int index) {
        return breakpoints.get(index);
    }

    @Nullable
    private Breakpoint<T> breakpointBefore(double time) {
        Breakpoint<T> before = null;

        for (var breakpoint : breakpoints) {
            if (breakpoint.time <= time) {
                before = breakpoint;
            } else {
                break;
            }
        }

        return before;
    }

    /**
     * Returns the value at a specific time (including a breakpoint at exactly that
     * time).
     */
    public T at(double inclusiveTime) {
        Breakpoint<T> before = breakpointBefore(inclusiveTime);
        return before == null ? baseValue : before.value;
    }

    /**
     * Returns all breakpoints after the given time (inclusive)
     */
    public Stream<Breakpoint<T>> after(double inclusiveTime) {
        return breakpoints.stream().filter(p -> p.time >= inclusiveTime);
    }

    /**
     * Returns all breakpoints after the given time (inclusive)
     */
    public Stream<Breakpoint<T>> afterExclusive(double exclusiveTime) {
        return breakpoints.stream().filter(p -> p.time > exclusiveTime);
    }

    /**
     * Returns all breakpoints before the given time (exclusive)
     */
    public Stream<Breakpoint<T>> until(double exlusiveTime) {
        return breakpoints.stream().filter(p -> p.time < exlusiveTime);
    }

    /**
     * Returns all breakpoints after (inclusive) earliestTime time and before
     * (exclusive) latestTime
     */
    public Stream<Breakpoint<T>> between(double inclusiveStartTime, double exclusiveEndTime) {
        return breakpoints.stream().filter(p -> p.time >= inclusiveStartTime).filter(p -> p.time < exclusiveEndTime);
    }

    /**
     * Returns the first breakpoint
     */
    public Optional<Breakpoint<T>> first() {
        return breakpoints.isEmpty() ? Optional.empty() : Optional.of(breakpoints.getFirst());
    }

    /**
     * Returns the last breakpoint
     */
    public Optional<Breakpoint<T>> last() {
        return empty() ? Optional.empty() : Optional.of(breakpoints.getLast());
    }

    /**
     * Returns whether the sequence starts and ends with the same value
     * Slot
     */
    public boolean isCircular() {
        return empty() ? true : baseValue == breakpoints.getLast().value;
    }

    public T baseValue() {
        return baseValue;
    }

    /**
     * Maps the values of a time sequence
     */
    public <R> TimeSequence<R> map(Function<T, R> f) {
        TimeSequence.Builder<R> builder = TimeSequence.builder(f.apply(baseValue));

        for (Breakpoint<T> breakpoint : breakpoints) {
            builder.breakpoint(breakpoint.time(), f.apply(breakpoint.value()));
        }

        return builder.build();
    }

    /**
     * Defines a period with a specific value (inclusive start time, exclusive end
     * time)
     */
    public record Slot<T>(double start, double end, T value) {
        public double duration() {
            return end - start;
        }
    }

    /**
     * Convers a TimeSequence into a list of slots.
     *
     * The first slots always starts at negative infinity with the base value, the
     * last slots always ends at infinity with the last breakpoint value.
     *
     * TODO: Could probably be rewritten as an efficient stream / iterator
     */
    public List<Slot<T>> slots() {
        LinkedList<Slot<T>> slots = new LinkedList<>();

        Breakpoint<T> previous = new Breakpoint<T>(Double.NEGATIVE_INFINITY, baseValue);

        for (Breakpoint<T> breakpoint : breakpoints) {
            slots.add(new Slot<T>(previous.time, breakpoint.time, previous.value));
            previous = breakpoint;
        }

        slots.add(new Slot<T>(previous.time, Double.POSITIVE_INFINITY, previous.value));

        return slots;
    }

    /**
     * Returns a list of slots that start at the inclusiveStartTime and end at
     * exclusiveEndTime.
     */
    public List<Slot<T>> slots(double startTime, double endTime) {
        LinkedList<Slot<T>> slots = (LinkedList<Slot<T>>) slots();

        slots.removeIf(slot -> {
            return !((startTime >= slot.start && startTime < slot.end) || // slot covers start time
                    (endTime > slot.start && endTime <= slot.end) || // slot covers end time
                    (startTime <= slot.start && endTime > slot.end) // slot fully covered by selection
            );
        });

        Slot<T> first = slots.getFirst();
        Slot<T> last = slots.getLast();

        if (first == last) {
            return Collections
                    .singletonList(new Slot<T>(startTime, endTime, first.value));
        } else {
            slots.set(0, new Slot<T>(startTime, first.end, first.value));
            slots.set(slots.size() - 1, new Slot<T>(last.start, endTime, last.value));
        }

        return slots;
    }

    static public class Builder<T> {
        private T baseValue;
        private List<Breakpoint<T>> breakpoints = new LinkedList<>();

        public Builder(T baseValue) {
            this.baseValue = baseValue;
        }

        public Builder<T> breakpoint(double time, T value) {
            Preconditions.checkArgument(Double.isFinite(time));
            breakpoints.removeIf(p -> p.time == time);
            breakpoints.add(new Breakpoint<>(time, value));
            return this;
        }

        public TimeSequence<T> build() {
            if (baseValue == null) {
                return TimeSequence.of(breakpoints);
            } else {
                return TimeSequence.of(breakpoints, baseValue);
            }
        }
    }

    static public <T> Builder<T> builder(T baseValue) {
        return new Builder<>(baseValue);
    }

    static public class SlotBuilder<T> {
        private final List<Slot<T>> slots = new LinkedList<>();
        private T baseValue;

        public SlotBuilder(T baseValue) {
            this.baseValue = baseValue;
        }

        public SlotBuilder<T> slot(double start, double end, T value) {
            slots.add(check(new Slot<>(start, end, value)));
            return this;
        }

        public <U> SlotBuilder<T> slot(Slot<U> other, T value) {
            slots.add(check(new Slot<>(other.start(), other.end(), value)));
            return this;
        }

        private Slot<T> check(Slot<T> slot) {
            Preconditions.checkArgument(Double.isFinite(slot.start) || slot.start == Double.NEGATIVE_INFINITY);
            Preconditions.checkArgument(Double.isFinite(slot.end) || slot.end == Double.POSITIVE_INFINITY);

            for (Slot<T> existing : slots) {
                if (slot.start > existing.start && slot.start < existing.end) {
                    throw new IllegalStateException();
                }

                if (slot.end > existing.start && slot.end < existing.end) {
                    throw new IllegalStateException();
                }

                if (slot.start >= existing.start && slot.end <= existing.end) {
                    throw new IllegalStateException();
                }
            }

            return slot;
        }

        public TimeSequence<T> build() {
            Collections.sort(slots, (a, b) -> {
                Slot<T> aSlot = (Slot<T>) a;
                Slot<T> bSlot = (Slot<T>) b;

                int result = Double.compare(aSlot.start(), bSlot.start());
                if (result != 0)
                    return result;

                return Double.compare(aSlot.end(), bSlot.end());
            });

            T activeBaseValue = baseValue;
            for (Slot<T> slot : slots) {
                if (slot.start == Double.NEGATIVE_INFINITY) {
                    activeBaseValue = slot.value;
                }
            }

            Builder<T> builder = TimeSequence.builder(activeBaseValue);

            for (Slot<T> slot : slots) {
                if (Double.isFinite(slot.start)) {
                    builder.breakpoint(slot.start, slot.value);
                }

                if (Double.isFinite(slot.end)) {
                    builder.breakpoint(slot.end, baseValue);
                }
            }

            return builder.build();
        }
    }

    static public <T> SlotBuilder<T> slotBuilder(T baseValue) {
        return new SlotBuilder<T>(baseValue);
    }

    static public <T> TimeSequence<T> read(String sequence, Function<String, T> parser) {
        Builder<T> builder = null;

        for (String item : sequence.split(";")) {
            if (builder == null) {
                builder = TimeSequence.builder(parser.apply(item));
            } else {
                String[] segments = item.split("=");
                Preconditions.checkState(segments.length == 2);
                builder.breakpoint(Double.parseDouble(segments[0]), parser.apply(segments[1]));
            }
        }

        return builder == null ? null : builder.build();
    }

    static public TimeSequence<Double> readDouble(String sequence) {
        return read(sequence, Double::parseDouble);
    }

    static public TimeSequence<Integer> readInteger(String sequence) {
        return read(sequence, Integer::parseInt);
    }

    static public TimeSequence<Boolean> readBoolean(String sequence) {
        return read(sequence, Boolean::parseBoolean);
    }

    static public <T> String write(TimeSequence<T> sequence) {
        StringBuilder builder = new StringBuilder();
        builder.append(sequence.baseValue());

        for (var breakpoint : sequence.breakpoints()) {
            builder.append(";");
            builder.append(breakpoint.time());
            builder.append("=");
            builder.append(breakpoint.value());
        }

        return builder.toString();
    }

    public interface Operator<A, B, R> {
        R apply(A a, B b);
    }

    public record Pair<A, B>(A first, B second) {
    }

    static public <A, B, R> TimeSequence<Pair<A, B>> fold(TimeSequence<A> a, TimeSequence<B> b) {
        A valueA = a.baseValue();
        B valueB = b.baseValue();

        TimeSequence.Builder<Pair<A, B>> builder = TimeSequence.builder(new Pair<>(valueA, valueB));

        Queue<Breakpoint<A>> queueA = new LinkedList<>(a.breakpoints());
        Queue<Breakpoint<B>> queueB = new LinkedList<>(b.breakpoints());

        while (!queueA.isEmpty() || !queueB.isEmpty()) {
            Breakpoint<A> nextA = queueA.peek();
            Breakpoint<B> nextB = queueB.peek();

            final double breakpointTime;
            if (nextA != null && nextB != null) {
                if (nextA.time() <= nextB.time()) {
                    valueA = nextA.value();
                    breakpointTime = nextA.time();
                    queueA.poll();
                } else {
                    valueB = nextB.value();
                    breakpointTime = nextB.time();
                    queueB.poll();
                }
            } else if (nextA != null) {
                valueA = nextA.value();
                breakpointTime = nextA.time();
                queueA.poll();
            } else {
                valueB = nextB.value();
                breakpointTime = nextB.time();
                queueB.poll();
            }

            builder.breakpoint(breakpointTime, new Pair<>(valueA, valueB));
        }

        return builder.build();
    }

    static public <T> boolean verifyInterval(TimeSequence<T> sequence, double interval) {
        for (Breakpoint<T> breakpoint : sequence.breakpoints()) {
            if (breakpoint.time() % interval != 0.0) {
                return false;
            }
        }

        return true;
    }

    static public <T> void assertInterval(TimeSequence<T> sequence, double interval) {
        Preconditions.checkState(verifyInterval(sequence, interval), "Time sequence does not follow fixed interval of " + interval);
    }
}
