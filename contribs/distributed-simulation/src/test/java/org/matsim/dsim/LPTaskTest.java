package org.matsim.dsim;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.LP;
import org.matsim.core.serialization.MessageTypeRegistry;
import org.matsim.dsim.simulation.SimStepMessage;
import org.matsim.dsim.simulation.SimStepMessageProcessor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class LPTaskTest {

	@Test
	void messageArrivesInTheNextTimeStep() {
		var lp = new RecordingLP();
		var task = new LPTask(lp, 0, mock(DistributedEventsManager.class), MessageTypeRegistry.getInstance());

		task.beforeExecution();
		task.run();
		// another partition sends while this one executes the same time step
		task.add(message(10));
		assertEquals(List.of(), lp.calls);

		task.beforeExecution();
		task.run();
		assertEquals(List.of("process 10.0"), lp.calls);
	}

	@Test
	void messageOfTheLastTimeStepArrivesBeforeCleanup() {
		var lp = new RecordingLP();
		var task = new LPTask(lp, 0, mock(DistributedEventsManager.class), MessageTypeRegistry.getInstance());

		task.beforeExecution();
		task.run();
		task.add(message(10));

		// the simulation ends after this time step
		task.cleanup();
		assertEquals(List.of("process 10.0", "cleanup"), lp.calls);
	}

	private static SimStepMessage message(double time) {
		return new SimStepMessage(1, time, MessageTypeRegistry.getInstance().getType(SimStepMessage.class), new ArrayList<>());
	}

	private static final class RecordingLP implements LP, SimStepMessageProcessor {

		private final List<String> calls = new ArrayList<>();

		@Override
		public void process(SimStepMessage message) {
			calls.add("process " + message.timeStep());
		}

		@Override
		public void onCleanupSim() {
			calls.add("cleanup");
		}
	}
}
