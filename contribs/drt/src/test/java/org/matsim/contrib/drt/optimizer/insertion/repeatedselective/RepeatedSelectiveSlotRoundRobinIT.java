/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

package org.matsim.contrib.drt.optimizer.insertion.repeatedselective;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URL;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.passenger.events.DrtRequestSubmittedEvent;
import org.matsim.contrib.drt.passenger.events.DrtRequestSubmittedEventHandler;
import org.matsim.contrib.drt.prebooking.PrebookingParams;
import org.matsim.contrib.drt.prebooking.logic.ProbabilityBasedPrebookingLogic;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.contrib.drt.run.DrtControlerCreator;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.dvrp.optimizer.Request;
import org.matsim.contrib.dvrp.passenger.PassengerRequestRejectedEvent;
import org.matsim.contrib.dvrp.passenger.PassengerRequestRejectedEventHandler;
import org.matsim.contrib.dvrp.passenger.PassengerRequestScheduledEvent;
import org.matsim.contrib.dvrp.passenger.PassengerRequestScheduledEventHandler;
import org.matsim.contrib.dvrp.run.DvrpConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.examples.ExamplesUtils;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vis.otfvis.OTFVisConfigGroup;

/**
 * The slot round robin and the refinement of the repeated selective insertion search in the stop-based Mielec example
 * with prebooking: without stop candidates they change nothing, with stop candidates the run works and requests are
 * served at other stops than routed.
 */
class RepeatedSelectiveSlotRoundRobinIT {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	void withoutStopCandidatesTheOptionsChangeNothing() {
		Summary plain = run(1, 0, 0);
		Summary withOptions = run(1, 4, 8);

		assertThat(plain.scheduled).isPositive();
		assertThat(withOptions).isEqualTo(plain);
	}

	@Test
	void withStopCandidatesRequestsAreServedAtOtherStops() {
		Summary withOptions = run(3, 4, 8);

		assertThat(withOptions.scheduled).isPositive();
		assertThat(withOptions.otherPickupStops).isPositive();
	}

	private Summary run(int maxStopCandidates, int slotRoundRobin, int refineVariants) {
		Id.resetCaches();
		URL configUrl = org.matsim.core.utils.io.IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("mielec"),
				"mielec_stop_based_drt_config.xml");
		Config config = ConfigUtils.loadConfig(configUrl, new MultiModeDrtConfigGroup(), new DvrpConfigGroup(),
				new OTFVisConfigGroup());
		config.controller().setOverwriteFileSetting(OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setOutputDirectory(utils.getOutputDirectory());
		config.controller().setLastIteration(1);

		DrtConfigGroup drtConfig = DrtConfigGroup.getSingleModeDrtConfig(config);
		drtConfig.addOrGetDrtOptimizationConstraintsParams().addOrGetDefaultDrtOptimizationConstraintsSet()
				.setMaxStopCandidates(maxStopCandidates);
		drtConfig.removeParameterSet(drtConfig.getDrtInsertionSearchParams());
		RepeatedSelectiveInsertionSearchParams searchParams = new RepeatedSelectiveInsertionSearchParams();
		searchParams.setSlotRoundRobin(slotRoundRobin);
		searchParams.setRefineVariants(refineVariants);
		drtConfig.addParameterSet(searchParams);
		PrebookingParams prebookingParams = new PrebookingParams();
		prebookingParams.setAbortRejectedPrebookings(false);
		drtConfig.addParameterSet(prebookingParams);

		Controler controller = DrtControlerCreator.createControler(config, false);
		// all requests prebooked well in advance
		ProbabilityBasedPrebookingLogic.install(controller, drtConfig, 1.0, 4.0 * 3600.0);
		Tracker tracker = new Tracker(drtConfig.getMode());
		controller.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addEventHandlerBinding().toInstance(tracker);
			}
		});
		controller.run();
		return new Summary(tracker.submitted, tracker.scheduled, tracker.rejected, tracker.pickupTimeSum,
				tracker.otherPickupStops);
	}

	/** The outcome of the last iteration. */
	private record Summary(int submitted, int scheduled, int rejected, double pickupTimeSum, int otherPickupStops) {
	}

	private static final class Tracker implements DrtRequestSubmittedEventHandler,
			PassengerRequestScheduledEventHandler, PassengerRequestRejectedEventHandler {
		private final String mode;
		private final Map<Id<Request>, DrtRequestSubmittedEvent> submittedRequests = new HashMap<>();
		private int submitted;
		private int scheduled;
		private int rejected;
		private double pickupTimeSum;
		private int otherPickupStops;

		private Tracker(String mode) {
			this.mode = mode;
		}

		@Override
		public void handleEvent(DrtRequestSubmittedEvent event) {
			if (event.getMode().equals(mode)) {
				submitted++;
				submittedRequests.put(event.getRequestId(), event);
			}
		}

		@Override
		public void handleEvent(PassengerRequestScheduledEvent event) {
			DrtRequestSubmittedEvent request = submittedRequests.get(event.getRequestId());
			if (request == null) {
				return;
			}
			scheduled++;
			pickupTimeSum += event.getPickupTime();
			Id<Link> pickup = event.getPickupLinkId().orElseThrow();
			if (!pickup.equals(request.getFromLinkId())) {
				otherPickupStops++;
			}
		}

		@Override
		public void handleEvent(PassengerRequestRejectedEvent event) {
			if (event.getMode().equals(mode)) {
				rejected++;
			}
		}

		@Override
		public void reset(int iteration) {
			submittedRequests.clear();
			submitted = 0;
			scheduled = 0;
			rejected = 0;
			pickupTimeSum = 0;
			otherPickupStops = 0;
		}
	}
}
