/* *********************************************************************** *
 * project: org.matsim.*
 * NetworkChangeEventsEngine.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2019 by the members listed in the COPYING,        *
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

package org.matsim.core.mobsim.qsim.changeeventsengine;

import com.google.inject.Inject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.mobsim.messagequeue.Message;
import org.matsim.core.mobsim.messagequeue.MessageQueue;
import org.matsim.core.mobsim.qsim.InternalInterface;
import org.matsim.core.mobsim.qsim.interfaces.NetsimLink;
import org.matsim.core.mobsim.qsim.interfaces.TimeVariantLink;
import org.matsim.core.network.NetworkChangeEvent;
import org.matsim.core.network.NetworkUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;

class NetworkChangeEventsEngine implements NetworkChangeEventsEngineI {
	private static final Logger log = LogManager.getLogger(NetworkChangeEventsEngine.class);

	private final MessageQueue messageQueue;
	private final Network network;
	private InternalInterface internalInterface;

	@Inject
	NetworkChangeEventsEngine(Network network, MessageQueue messageQueue) {
		this.network = network;
		this.messageQueue = messageQueue;
	}

	@Override
	public void beforeMobsim() {
		// One message per start time instead of one per event: files generated from binned travel times hold one event
		// per link and bin, i.e. millions of events but only a few distinct start times. The recalculation of a link
		// reads its values at that time, including all events up to then, so the order of the links within a start time
		// does not matter.
		Queue<NetworkChangeEvent> changeEvents = NetworkUtils.getNetworkChangeEvents(this.network);
		Map<Double, List<Link>> linksByStartTime = new HashMap<>();
		for (final NetworkChangeEvent changeEvent : changeEvents) {
			linksByStartTime.computeIfAbsent(changeEvent.getStartTime(), t -> new ArrayList<>())
				.addAll(changeEvent.getLinks());
		}
		for (Map.Entry<Double, List<Link>> entry : linksByStartTime.entrySet()) {
			List<Link> links = entry.getValue();
			this.messageQueue.putMessage(new Message(entry.getKey()) {
				@Override
				public void handleMessage() {
					recalcLinks(links);
				}
			});
		}
	}

	private void addNetworkChangeEventToMessageQ(NetworkChangeEvent changeEvent) {
		Message m = new Message(changeEvent.getStartTime()) {
			@Override
			public void handleMessage() {
				applyTheChangeEvent(changeEvent);
			}
		};
		this.messageQueue.putMessage(m);
	}

	private void applyTheChangeEvent(NetworkChangeEvent changeEvent) {
		recalcLinks(changeEvent.getLinks());
	}

	private void recalcLinks(Iterable<? extends Link> links) {
		for (Link link : links) {
			final NetsimLink netsimLink = this.internalInterface.getMobsim().getNetsimNetwork().getNetsimLink(link.getId());
			if (netsimLink instanceof TimeVariantLink) {
				((TimeVariantLink) netsimLink).recalcTimeVariantAttributes();
			} else {
				throw new RuntimeException("link not time variant");
			}
		}
	}

	public final void addNetworkChangeEvent(NetworkChangeEvent event) {
		log.warn("add within-day network change event:" + event);

		final Queue<NetworkChangeEvent> centralNetworkChangeEvents =
			NetworkUtils.getNetworkChangeEvents(this.internalInterface.getMobsim().getScenario().getNetwork());
		if (centralNetworkChangeEvents.contains(event)) {
			log.warn("network change event already in central data structure; not adding it again");
		} else {
			log.warn("network change event not yet in central data structure; adding it");
			NetworkUtils.addNetworkChangeEvent(this.internalInterface.getMobsim().getScenario().getNetwork(), event);
			// need to add this here since otherwise speed lookup in mobsim does not work. And need to hedge against
			// code that may already have added it by itself.  kai, feb'18
		}

		if (event.getStartTime() <= this.internalInterface.getMobsim().getSimTimer().getTimeOfDay()) {
			this.applyTheChangeEvent(event);
		} else {
			this.addNetworkChangeEventToMessageQ(event);
		}

	}

	@Override
	public void setInternalInterface(InternalInterface internalInterface) {
		this.internalInterface = internalInterface;
	}

	@Override
	public void doSimStep(double time) {

	}
}
