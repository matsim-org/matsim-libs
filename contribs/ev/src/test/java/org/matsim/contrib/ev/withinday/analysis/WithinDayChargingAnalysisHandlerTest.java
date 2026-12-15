package org.matsim.contrib.ev.withinday.analysis;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.withinday.events.AbortChargingProcessEvent;
import org.matsim.contrib.ev.withinday.events.FinishChargingProcessEvent;
import org.matsim.contrib.ev.withinday.events.StartChargingAttemptEvent;
import org.matsim.contrib.ev.withinday.events.StartChargingProcessEvent;

class WithinDayChargingAnalysisHandlerTest {
    @Test
    void rejectsDuplicateStartsWithoutReplacingTheOriginalProcess() {
        var handler = new WithinDayChargingAnalysisHandler();
        start(handler, 0, 0);
        assertThrows(IllegalStateException.class, () -> handler.handleEvent(new StartChargingProcessEvent(
                10, Id.createPersonId("person"), Id.createVehicleId("vehicle"), 1)));
        handler.handleEvent(new FinishChargingProcessEvent(20, Id.createPersonId("person"), Id.createVehicleId("vehicle")));
        var process = handler.getChargingProcessItems().getFirst();
        assertEquals(0, process.processIndex());
        assertEquals(0.0, process.startTime());
        assertEquals(20.0, process.endTime());
    }

    @Test
    void completedAndAbortedProcessesAllowAnotherStart() {
        var handler = new WithinDayChargingAnalysisHandler();
        start(handler, 0, 0);
        handler.handleEvent(new FinishChargingProcessEvent(10, Id.createPersonId("person"), Id.createVehicleId("vehicle")));
        start(handler, 20, 1);
        handler.handleEvent(new AbortChargingProcessEvent(30, Id.createPersonId("person"), Id.createVehicleId("vehicle")));
        start(handler, 40, 2);
        assertEquals(3, handler.getChargingProcessItems().size());
    }

    @Test
    void iterationResetClearsActiveProcesses() {
        var handler = new WithinDayChargingAnalysisHandler();
        start(handler, 0, 0);
        handler.reset(1);
        assertDoesNotThrow(() -> start(handler, 0, 0));
        assertEquals(1, handler.getChargingProcessItems().size());
    }

    private static void start(WithinDayChargingAnalysisHandler handler, double time, int index) {
        handler.handleEvent(new StartChargingProcessEvent(time, Id.createPersonId("person"), Id.createVehicleId("vehicle"), index));
        handler.handleEvent(new StartChargingAttemptEvent(time, Id.createPersonId("person"), Id.createVehicleId("vehicle"),
                Id.create("charger", Charger.class), 0, index, false, false, 60));
    }
}
