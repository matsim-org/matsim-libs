package org.matsim.simwrapper.SelectLinkAnalysis;

import java.util.ArrayList;

class AgentState {
	String agentId;
	// originX, originY and mode are never set or read -> remove? // DR20261211
	double originX, originY;
	String mode;
	ArrayList<String> legSequence;
	Integer legIndex;
	Integer tripIndex;

	public String getLegId() {
		return agentId + "_" + legIndex;
	}

	// Unused  -> remove? // DR20261211
	public String getTripId() {
		return agentId + "_" + tripIndex;
	}
}
