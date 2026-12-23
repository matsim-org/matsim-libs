package org.matsim.contrib.ev.strategic.propagation;

import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.function.Function;

import org.matsim.contrib.ev.withinday.ChargingSlot;

/**
 * First-pass iterator over continued processes, with removal delegated to the
 * collection's iterator. The collection and process slots must not change
 * externally during traversal; removal through this iterator is supported.
 */
public final class ContinuedSlotIterator<T> implements Iterator<T> {
    private final Iterator<T> delegate;
    private final Function<? super T, ? extends ChargingSlot> slotAccessor;
    private int remaining;

    public ContinuedSlotIterator(Collection<T> processes, Function<? super T, ? extends ChargingSlot> slotAccessor) {
        this.slotAccessor = slotAccessor;
        // Count once so hasNext() never advances the delegate and invalidates remove().
        for (T process : processes) {
            if (slotAccessor.apply(process) instanceof ContinuedSlot) {
                remaining++;
            }
        }
        delegate = processes.iterator();
    }

    @Override
    public boolean hasNext() {
        return remaining > 0;
    }

    @Override
    public T next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        while (delegate.hasNext()) {
            T process = delegate.next();
            if (slotAccessor.apply(process) instanceof ContinuedSlot) {
                remaining--;
                return process;
            }
        }
        throw new NoSuchElementException();
    }

    @Override
    public void remove() {
        delegate.remove();
    }
}
