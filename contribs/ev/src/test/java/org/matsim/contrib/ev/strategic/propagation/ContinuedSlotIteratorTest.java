package org.matsim.contrib.ev.strategic.propagation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.DefaultActivityBasedChargingSlot;

class ContinuedSlotIteratorTest {
    private final ChargingSlot regularSlot = new DefaultActivityBasedChargingSlot(null, null, null);
    private final ContinuedSlot continuedSlot = new ContinuedSlot(null, null, null,
            new ChargingPlanActivity(0, 0, Id.create("charger", Charger.class), null, false));

    private ChargingSlot slotForProcess(int process) {
        return process % 2 == 0 ? continuedSlot : regularSlot;
    }

    @Test
    void visitsOnlyContinuedProcessesInTheirOriginalOrder() {
        var processes = new ArrayList<>(List.of(1, 2, 3, 4, 5));
        var iterator = new ContinuedSlotIterator<>(processes, this::slotForProcess);
        assertTrue(iterator.hasNext());
        assertTrue(iterator.hasNext());
        assertEquals(2, iterator.next());
        assertEquals(4, iterator.next());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        assertEquals(List.of(1, 2, 3, 4, 5), processes);
    }

    @Test
    void removalAffectsOnlyTheReturnedContinuedProcesses() {
        var processes = new ArrayList<>(List.of(1, 2, 3, 4, 5));
        var iterator = new ContinuedSlotIterator<>(processes, this::slotForProcess);
        assertThrows(IllegalStateException.class, iterator::remove);
        assertEquals(2, iterator.next());
        // Looking ahead must not cause remove() to delete a different process.
        assertTrue(iterator.hasNext());
        iterator.remove();
        assertThrows(IllegalStateException.class, iterator::remove);
        assertEquals(4, iterator.next());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        iterator.remove();
        assertEquals(List.of(1, 3, 5), processes);
    }

    @Test
    void handlesEmptyCollectionsAndCollectionsWithoutContinuations() {
        for (var processes : List.of(List.<Integer>of(), List.of(1, 3, 5))) {
            var iterator = new ContinuedSlotIterator<>(processes, this::slotForProcess);
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
        }
    }

    @Test
    void handlesCollectionsContainingOnlyContinuations() {
        var processes = new ArrayList<>(List.of(2, 4));
        var iterator = new ContinuedSlotIterator<>(processes, this::slotForProcess);
        while (iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
        assertTrue(processes.isEmpty());
    }
}
