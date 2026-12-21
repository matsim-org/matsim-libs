package org.matsim.dsim.simulation;

import com.google.inject.Inject;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdMap;
import org.matsim.api.core.v01.LP;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.PersonDepartureEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.NetworkPartition;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.gbl.Gbl;
import org.matsim.core.mobsim.dsim.*;
import org.matsim.core.mobsim.framework.MobsimAgent;
import org.matsim.core.mobsim.framework.MobsimTimer;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.framework.Steppable;
import org.matsim.core.mobsim.framework.listeners.MobsimListener;
import org.matsim.core.mobsim.qsim.AgentTracker;
import org.matsim.core.mobsim.qsim.InternalInterface;
import org.matsim.core.mobsim.qsim.MobsimListenerManager;
import org.matsim.core.mobsim.qsim.components.QSimComponent;
import org.matsim.core.mobsim.qsim.interfaces.*;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.serialization.MessageTypeRegistry;
import org.matsim.dsim.DistributedEventsManager;
import org.matsim.dsim.simulation.net.NetworkTrafficEngine;
import org.matsim.vehicles.Vehicle;
import org.matsim.vis.snapshotwriters.VisData;
import org.matsim.vis.snapshotwriters.VisNetwork;

import java.util.*;

public class SimProcess implements Steppable, LP, SimStepMessageProcessor, Netsim, InternalInterface {

	private static final Logger log = LogManager.getLogger(SimProcess.class);

	// simulation-related handlers
	private final List<DistributedMobsimEngine> engines = new ArrayList<>();
	private final List<DistributedDepartureHandler> departureHandlers = new ArrayList<>();
	private final List<DistributedActivityHandler> activityHandlers = new ArrayList<>();

	// partition-communication-related handlers.
	private final List<NotifyAgentInsertion> notifyAgentInsertions = new ArrayList<>();
	private final List<NotifyAgentPartitionTransfer> notifyAgentPartitionTransfers = new ArrayList<>();
	private final List<NotifyVehiclePartitionTransfer> notifyVehiclePartitionTransfers = new ArrayList<>();
	private final Int2ObjectMap<List<DSimComponentsMessageProcessor.MessageHandler>> messageHandlers = new Int2ObjectOpenHashMap<>();

	// lifecycle hooks
	private final List<BeforeMobsim> beforeMobsimListeners = new ArrayList<>();
	private final List<AfterMobsim> afterMobsimListeners = new ArrayList<>();
	private final MobsimListenerManager listenerManager = new MobsimListenerManager(this);

	// mechanics
	private final PartitionTransfer partitionTransfer;
	private final Scenario scenario;
	private final NetworkPartition partition;
	private final AgentSourcesContainer asc;
	private final EventsManager em;
	private final MessageTypeRegistry registry;
	private final MobsimTimer currentTime;
	private final AgentCounter agentCounter = new DummyAgentCounter();
	private NetworkTrafficEngine networkTrafficEngine;
	/**
	 * Additional agents that have been registered using {@link #registerAdditionalAgentOnLink(MobsimAgent)}.
	 * This map does not contain the full set of agents in the simulation.
	 */
	private final IdMap<Person, MobsimAgent> agents = new IdMap<>(Person.class);
	/**
	 * Agents which are currently located on this partition. Agents moving to another partition are re-created from messages, which is why
	 * this map only contains the instances local to this partition. This is a HashMap instead of an IdMap, because an IdMap would allocate
	 * an array for all person ids on each partition.
	 */
	private final Map<Id<Person>, MobsimAgent> partitionAgents = new HashMap<>();
	/**
	 * Vehicles which are currently located on this partition. See {@link #partitionAgents}.
	 */
	private final Map<Id<Vehicle>, MobsimVehicle> partitionVehicles = new HashMap<>();

	@Inject
	SimProcess(Scenario scenario, NetworkPartition partition, PartitionTransfer messaging, AgentSourcesContainer asc, DistributedEventsManager em,
			   MessageTypeRegistry registry) {
		this.scenario = scenario;
		this.partition = partition;
		this.asc = asc;
		this.em = em;
		this.registry = registry;
		this.currentTime = new MobsimTimer();
		this.partitionTransfer = messaging;
	}

	/**
	 * Add a mobsim component to the simulation.
	 */
	public void addMobsimComponent(QSimComponent component) {
		if (component instanceof DistributedMobsimEngine d) {
			this.engines.add(d);
			d.setInternalInterface(this);
			engines.sort(Comparator.comparingDouble(DistributedMobsimEngine::getEnginePriority).reversed());
		} else if (component instanceof MobsimEngine e) {
			log.warn("Ignoring non-distributed mobsim engine : {}", e.getClass().getName());
		}

		if (component instanceof BeforeMobsim b) {
			this.beforeMobsimListeners.add(b);
		}

		if (component instanceof AfterMobsim a) {
			this.afterMobsimListeners.add(a);
		}

		if (component instanceof DSimComponentsMessageProcessor p) {
			p.getMessageHandlers().forEach((clazz, handler) -> {
				var type = registry.getType(clazz);
				messageHandlers.computeIfAbsent(type, _ -> new ArrayList<>()).add(handler);
			});
		}

		if (component instanceof DistributedActivityHandler d) {
			this.activityHandlers.add(d);
			activityHandlers.sort(Comparator.comparingDouble(DistributedActivityHandler::priority).reversed());
		}

		if (component instanceof DistributedDepartureHandler d) {
			this.departureHandlers.add(d);
			departureHandlers.sort(Comparator.comparingDouble(DistributedDepartureHandler::priority).reversed());
		}

		if (component instanceof NetworkTrafficEngine n) {
			this.networkTrafficEngine = n;
		}

		if (component instanceof NotifyAgentInsertion n) {
			this.notifyAgentInsertions.add(n);
		}

		if (component instanceof NotifyAgentPartitionTransfer n) {
			this.notifyAgentPartitionTransfers.add(n);
		}

		if (component instanceof NotifyVehiclePartitionTransfer n) {
			this.notifyVehiclePartitionTransfers.add(n);
		}
	}

	@Override
	public void onPrepareSim() {
		currentTime.setSimStartTime(getScenario().getConfig().qsim().getStartTime().orElse(0));

		for (BeforeMobsim listener : beforeMobsimListeners) {
			listener.beforeMobsim();
		}

		for (DistributedAgentSource source : asc.getAgentSources()) {
			source.createAgentsAndVehicles(partition, this);
		}

		listenerManager.fireQueueSimulationInitializedEvent();
	}

	@Override
	public void doSimStep(double time) {

		currentTime.setTime(time);

		listenerManager.fireQueueSimulationBeforeSimStepEvent(time);

		for (MobsimEngine engine : engines) {
			engine.doSimStep(time);
		}

		listenerManager.fireQueueSimulationAfterSimStepEvent(time);

		partitionTransfer.send(time, partition.getNeighbors());
	}

	@Override
	public void onCleanupSim() {

		listenerManager.fireQueueSimulationBeforeCleanupEvent();

		for (AfterMobsim listener : afterMobsimListeners) {
			listener.afterMobsim();
		}
	}

	@Override
	public void process(SimStepMessage msg) {
		var handlers = messageHandlers.get(msg.messageType());
		if (handlers != null) {
			handlers.forEach(h -> h.handle(msg.messages(), msg.timeStep()));
		}
	}

	@Override
	public void arrangeNextAgentState(MobsimAgent agent) {

		if (!(agent instanceof DistributedMobsimAgent dma)) {
			throw new IllegalArgumentException(
				"Distributed Simulation only works with DistributedMobsimAgent implementations. " +
					"Even though the interface only requires MobsimAgent. Provided agent is of type: " + agent.getClass());
		}

		switch (agent.getState()) {
			case ACTIVITY -> arrangeAgentActivity(dma);
			case LEG -> arrangeAgentDeparture(dma, currentTime.getTimeOfDay());
			case ABORT -> em.processEvent(new PersonStuckEvent(currentTime.getTimeOfDay(), agent.getId(), agent.getCurrentLinkId(), agent.getMode()));
		}
	}

	private void arrangeAgentActivity(final DistributedMobsimAgent agent) {

		for (ActivityHandler activityHandler : activityHandlers) {
			if (activityHandler.handleActivity(agent)) {
				return;
			}
		}
	}

	private void arrangeAgentDeparture(DistributedMobsimAgent agent, double now) {

		String routingMode = routingModeOrNull(agent);
		em.processEvent(new PersonDepartureEvent(
			now, agent.getId(), agent.getCurrentLinkId(), agent.getMode(), routingMode
		));

		Id<Link> linkId = agent.getCurrentLinkId();

		// Try to handle departure with standard qsim handlers
		for (DepartureHandler departureHandler : this.departureHandlers) {
			if (departureHandler.handleDeparture(now, agent, linkId)) {
				return;
			}
		}
	}

	private String routingModeOrNull(MobsimAgent agent) {
		return agent instanceof PlanAgent pa ? TripStructureUtils.getRoutingMode((Leg) pa.getCurrentPlanElement()) : null;
	}

	@Override
	public void registerAdditionalAgentOnLink(MobsimAgent agent) {
		Id<Link> link = agent.getCurrentLinkId();
		if (partition.containsLink(link))
			agents.put(agent.getId(), agent);
		else
			throw new IllegalArgumentException("Agent " + agent.getId() + " is not on a link in the partition");
	}

	@Override
	public MobsimAgent unregisterAdditionalAgentOnLink(Id<Person> agentId, Id<Link> linkId) {
		if (partition.containsLink(linkId))
			return agents.remove(agentId);
		else
			throw new IllegalArgumentException("Link " + linkId + " is not on a link in the partition");
	}

	@Override
	public void notifyAgentEntersPartition(DistributedMobsimAgent agent) {
		partitionAgents.put(agent.getId(), agent);
		for (var handler : notifyAgentPartitionTransfers) {
			handler.onAgentEntersPartition(agent);
		}
	}

	@Override
	public void notifyAgentLeavesPartition(DistributedMobsimAgent agent, int toPartition) {
		partitionAgents.remove(agent.getId());
		for (var handler : notifyAgentPartitionTransfers) {
			handler.onAgentLeavesPartition(agent, toPartition);
		}
	}

	@Override
	public void notifyVehicleEntersPartition(DistributedMobsimVehicle vehicle) {
		partitionVehicles.put(vehicle.getId(), vehicle);
		for (var handler : notifyVehiclePartitionTransfers) {
			handler.onVehicleEntersPartition(vehicle);
		}
	}

	@Override
	public void notifyVehicleLeavesPartition(DistributedMobsimVehicle vehicle, int toPartition) {
		partitionVehicles.remove(vehicle.getId());
		for (var handler : notifyVehiclePartitionTransfers) {
			handler.onVehicleLeavesPartition(vehicle, toPartition);
		}
	}

	@Override
	public void rescheduleActivityEnd(MobsimAgent agent) {
		for (ActivityHandler activityHandler : activityHandlers) {
			Gbl.assertNotNull(activityHandler);
			activityHandler.rescheduleActivityEnd(agent);
		}
	}

	@Override
	public IntSet waitForOtherParts(double time) {
		return partition.getNeighbors();
	}

	@Override
	public void addParkedVehicle(MobsimVehicle veh, Id<Link> startLinkId) {
		networkTrafficEngine.addParkedVehicle(veh, startLinkId);
		// agent sources may add vehicles for links of all partitions. Only keep track of the ones located on this partition.
		if (partition.containsLink(startLinkId)) {
			partitionVehicles.put(veh.getId(), veh);
		}
	}

	@Override
	public void insertAgentIntoMobsim(MobsimAgent agent) {
		partitionAgents.put(agent.getId(), agent);
		// notify before arranging the state, as arranging may already emit events, e.g. a stuck event for aborting agents.
		if (agent instanceof DistributedMobsimAgent dma) {
			for (var handler : notifyAgentInsertions) {
				handler.onAgentInserted(dma);
			}
		}
		arrangeNextAgentState(agent);
	}

	@Override
	public NetsimNetwork getNetsimNetwork() {
		throw new UnsupportedOperationException();
	}

	@Override
	public EventsManager getEventsManager() {
		return em;
	}

	@Override
	public AgentCounter getAgentCounter() {
		return agentCounter;
	}

	@Override
	public Scenario getScenario() {
		return scenario;
	}

	@Override
	public MobsimTimer getSimTimer() {
		return currentTime;
	}

	@Override
	public Collection<AgentTracker> getAgentTrackers() {
		return List.of();
	}

	@Override
	public VisNetwork getVisNetwork() {
		throw new UnsupportedOperationException();
	}

	/**
	 * Unlike the QSim, this only returns the agents currently located on this partition.
	 */
	@Override
	public Map<Id<Person>, MobsimAgent> getAgents() {
		return Collections.unmodifiableMap(partitionAgents);
	}

	/**
	 * Unlike the QSim, this only returns the vehicles currently located on this partition, i.e. vehicles parked on or driving on links of
	 * this partition.
	 */
	@Override
	public Map<Id<Vehicle>, MobsimVehicle> getVehicles() {
		return Collections.unmodifiableMap(partitionVehicles);
	}

	@Override
	public VisData getNonNetworkAgentSnapshots() {
		throw new UnsupportedOperationException();
	}

	@Override
	public void addQueueSimulationListeners(MobsimListener listener) {
		this.listenerManager.addQueueSimulationListener(listener);
	}

	@Override
	public Netsim getMobsim() {
		return this;
	}

	@Override
	public Collection<? extends DepartureHandler> getDepartureHandlers() {
		return departureHandlers;
	}

	@Override
	public void run() {
		// This method is not called
	}

	public int getPartitionIndex() {
		return partition.getIndex();
	}
}
