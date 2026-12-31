/*
 *   *********************************************************************** *
 *   project: org.matsim.*
 *   *********************************************************************** *
 *                                                                           *
 *   copyright       : (C)  by the members listed in the COPYING,        *
 *                     LICENSE and WARRANTY file.                            *
 *   email           : info at matsim dot org                                *
 *                                                                           *
 *   *********************************************************************** *
 *                                                                           *
 *     This program is free software; you can redistribute it and/or modify  *
 *     it under the terms of the GNU General Public License as published by  *
 *     the Free Software Foundation; either version 2 of the License, or     *
 *     (at your option) any later version.                                   *
 *     See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                           *
 *   ***********************************************************************
 *
 */
package org.matsim.freight.carriers.jsprit;

import com.graphhopper.jsprit.core.problem.Location;
import com.graphhopper.jsprit.core.problem.VehicleRoutingProblem;
import com.graphhopper.jsprit.core.problem.cost.VehicleRoutingTransportCosts;
import com.graphhopper.jsprit.core.problem.driver.Driver;
import com.graphhopper.jsprit.core.problem.vehicle.Vehicle;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemeImpl;
import org.matsim.core.config.groups.NetworkConfigGroup;
import org.matsim.core.network.TimeDependentNetwork;
import org.matsim.core.router.SingleModeNetworksCache;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculator.Path;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.LeastCostPathUtils;
import org.matsim.core.router.util.LeastCostPathUtils.NoPathBehavior;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.misc.Counter;
import org.matsim.utils.objectattributes.attributable.Attributes;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

/**
 * This calculates transport-times, transport-costs and the distance to cover
 * the distance from one location to another. It calculates these values based
 * on a {@link Network} to serve as {@link VehicleRoutingTransportCosts} in the
 * {@link VehicleRoutingProblem}. The distance includes the links of the path
 * and the fromLink and not the toLink.
 *
 * <p>
 * It can be used with multiple threads. Note that each thread gets its own
 * leastCostPathCalculator. It is created only once and cached afterward. Thus,
 * it requires a threadSafe leastCostPathCalculatorFactory (the calculator
 * itself does not need to be thread-safe).
 *
 * <p>
 * If the client of this class requests cost-information to get from
 * from-location to to-location at a certain time and with a certain vehicle, it
 * looks up whether there is already an entry in the cache. If so, it returns
 * the cached value, if not it calculates new values with a
 * leastCostPathCalculator defined in here. It looks up the cached values
 * according to the {@link TransportDataKey}.
 *
 * <p>
 * Two TransportDataKeys are equal if the following data are equal</br>
 * - from-locations</br>
 * - to-locations</br>
 * - time and</br>
 * - vehicleTypes
 *
 * <p>
 * Keep in mind that if you have many locations, small time-bins and many
 * vehicleTypes, calculations get very time- and memory-consuming.
 *
 * <p>Vehicle-specific queries use a network filtered by the vehicle type's network mode.
 * Each vehicle requires a MATSim vehicle type with a nonblank network mode, supplied as jsprit type
 * user data or registered with the builder.
 * Unreachable connections, including forbidden start or destination links, have infinite costs,
 * travel time, and distance. Vehicle-independent estimates use the full network.
 *
 * @author stefan schröder
 *
 */
public class NetworkBasedTransportCosts implements VRPTransportCosts {

	private static final Logger log = LogManager.getLogger(NetworkBasedTransportCosts.class);

	public interface InternalLeastCostPathCalculatorListener {

		void startCalculation(long routerId);

		void endCalculation(long routerId);

	}

	/**
	 * Wraps a jsprit vehicle as a MATSim {@link org.matsim.vehicles.Vehicle},
	 * requiring a MATSim vehicle type with a network mode.
	 *
	 * @author stefan schröder
	 *
	 */
	public static class MatsimVehicleWrapper implements org.matsim.vehicles.Vehicle {

		private final Id<org.matsim.vehicles.Vehicle> vehicleId;

		private final VehicleType vehicleType;

		private final Attributes attributes = new AttributesImpl();

		private MatsimVehicleWrapper(Vehicle vehicle, VehicleType knownType) {
			this.vehicleId = Id.createVehicleId(vehicle.getId());
			this.vehicleType = vehicle.getType().getUserData() instanceof VehicleType type ? type : knownType;
			if (this.vehicleType == null) {
				throw new IllegalStateException("No MATSim vehicle type with a networkMode found for jsprit vehicle '"
					+ vehicle.getId() + "'. Supply the MATSim type as jsprit type user data or register it with the transport costs builder.");
			}
			// Registered type instances have already been checked by the builder.
			if (this.vehicleType != knownType) {
				requireNetworkMode(this.vehicleType);
			}
		}

		@Override
		public Id<org.matsim.vehicles.Vehicle> getId() {
			return vehicleId;
		}

		@Override
		public VehicleType getType() {
			return vehicleType;
		}

		@Override
		public Attributes getAttributes() { return this.attributes; }
	}

	/**
	 * The key to cache {@link TransportData}.
	 *
	 * <p>
	 * Two TransportDataKeys are equal if the following data are equal</br>
	 * - from-locations</br>
	 * - to-locations</br>
	 * - time and</br>
	 * - vehicleTypes
	 *
	 * <p>
	 * The time-value is usually a representative value for a certain time-bin. If
	 * the time-bin's width is 1, it calculates and caches each and every
	 * transport-data which might be a) very time-consuming and b) very
	 * memory-consuming.
	 *
	 * @author stefan schröder
	 */
	record TransportDataKey(String from, String to, double time, String vehicleType) {}

	/**
	 * Stores transport-costs, transport-times and the distance of travel.
	 *
	 * @author stefan schröder
	 */
	record TransportData(double transportCosts, double transportTime, double transportDistance) {}

	/**
	 * Calculates vehicle-type-dependent travelDisutility per link.
	 *
	 * <p>
	 * Note that it uses
	 * <code>vehicleType.getCostInformation().perDistanceUnit</code> and
	 * <code>vehicleType.getCostInformation().perTimeUnit</code> to calculate time
	 * and distance related transport costs.
	 *
	 * @author stefan
	 *
	 */
	static class BaseVehicleTransportCosts implements TravelDisutility {

		private final TravelTime travelTime;

		private final Map<String, VehicleTypeVarCosts> typeSpecificCosts;

		/**
		 * Constructs travelDisutility according to the builder.
		 *
		 */
		private BaseVehicleTransportCosts(Map<String, VehicleTypeVarCosts> typeSpecificCosts, TravelTime travelTime) {
			this.travelTime = travelTime;
			this.typeSpecificCosts = typeSpecificCosts;
		}

		@Override
		public double getLinkTravelDisutility(Link link, double time, Person person,
				org.matsim.vehicles.Vehicle vehicle) {
			VehicleTypeVarCosts typeCosts = typeSpecificCosts.get(vehicle.getType().getId().toString());
			if (typeCosts == null)
				throw new IllegalStateException(
						"type specific costs for " + vehicle.getType().getId().toString() + " are missing.");
			double tt = travelTime.getLinkTravelTime(link, time, person, vehicle);
			return typeCosts.perMeter * link.getLength() + typeCosts.perSecond * tt;
		}

		@Override
		public double getLinkMinimumTravelDisutility(Link link) {
			double minDisutility = Double.MAX_VALUE;
			double free_tt = link.getLength() / link.getFreespeed();
			for (VehicleTypeVarCosts c : typeSpecificCosts.values()) {
				double disu = c.perMeter * link.getLength() + c.perSecond * free_tt;
				if (disu < minDisutility)
					minDisutility = disu;
			}
			return minDisutility;
		}

	}

	private record VehicleTypeVarCosts(double perMeter, double perSecond) {
	}

	/**
	 * Calculates disutilities including toll.
	 *
	 * @author stefan
	 *
	 */
	static class VehicleTransportCostsIncludingToll implements TravelDisutility {


		private final TravelDisutility baseTransportDisutility;

		private final RoadPricingScheme roadPricingScheme;

		public VehicleTransportCostsIncludingToll( TravelDisutility baseTransportDisutility,
							   RoadPricingScheme roadPricingScheme ) {
			super();
			this.baseTransportDisutility = baseTransportDisutility;
			this.roadPricingScheme = roadPricingScheme;
		}

		@Override
		public double getLinkTravelDisutility(Link link, double time, Person person,
				org.matsim.vehicles.Vehicle vehicle) {
			double costs = baseTransportDisutility.getLinkTravelDisutility(link, time, person, vehicle);

			RoadPricingSchemeImpl.Cost costInfo;
			if (person == null) {
				costInfo = roadPricingScheme.getLinkCostInfo( link.getId(), time, null, vehicle.getId() );
			} else {
				costInfo = roadPricingScheme.getLinkCostInfo( link.getId(), time, person.getId(), vehicle.getId() );
			}

			double toll = 0.;
			if ( costInfo != null ){
				toll = costInfo.amount;
			}
			return costs + toll;
		}

		@Override
		public double getLinkMinimumTravelDisutility(Link link) {
			return baseTransportDisutility.getLinkMinimumTravelDisutility(link);
		}

	}

	public static class Builder {

		public static Builder newInstance(Network network, Collection<VehicleType> vehicleTypes) {
			return new Builder(network, vehicleTypes);
		}

		public static Builder newInstance(Network network) {
			return new Builder(network, Collections.emptyList());
		}

		/**
		 * By default, it takes <code>link.getFreespeed(time);</code> to calculate the
		 * travelTime over that link.
		 */
		private TravelTime travelTime = (link, time, person, vehicle) -> {
			double velocity = Math.min(vehicle.getType().getMaximumVelocity(), link.getFreespeed(time));
			if (velocity <= 0.0) {
				throw new IllegalStateException("velocity must be bigger than zero");
			}
			return link.getLength() / velocity;
		};

		private TravelDisutility baseDisutility;

		private TravelDisutility finalDisutility;

		private int timeSliceWidth = Integer.MAX_VALUE;

		private LeastCostPathCalculatorFactory leastCostPathCalculatorFactory = new SpeedyALTFactory();

//		private VehicleTypeDependentRoadPricingCalculator roadPricingScheme = new VehicleTypeDependentRoadPricingCalculator();
		private RoadPricingScheme roadPricingScheme;

		private boolean withToll = false;

		private final Network network;

		private final Map<String, VehicleTypeVarCosts> typeSpecificCosts = new HashMap<>();

		private final Map<String, VehicleType> vehicleTypes = new HashMap<>();

		private boolean isFIFO = false;

		private final String defaultTypeId = UUID.randomUUID().toString();

		/**
		 * Creates the builder requiring {@link Network} and a collection of
		 * {@link VehicleType}.
		 *
		 * @param network the MATSim network
		 * @param vehicleTypes must be all vehicleTypes and their assigned
		 *                     costInformation in the system.
		 */
		private Builder(Network network, Collection<VehicleType> vehicleTypes) {
			this.network = network;
			retrieveTypeSpecificCosts(vehicleTypes);
		}

		private void retrieveTypeSpecificCosts(Collection<VehicleType> vehicleTypes) {
			for (VehicleType type : vehicleTypes) {
				requireNetworkMode(type);
				this.vehicleTypes.put(type.getId().toString(), type);
				typeSpecificCosts.put(type.getId().toString(), new VehicleTypeVarCosts(
						type.getCostInformation().getCostsPerMeter(), type.getCostInformation().getCostsPerSecond()));
			}
			typeSpecificCosts.put(defaultTypeId, new VehicleTypeVarCosts(1., 0.));
		}

		/**
		 * Sets the travelTime. By default, travelTime is based on
		 * <code>link.getFreespeed();</code>.
		 *
		 * @param travelTime the travelTime to set
		 * @return this builder
		 */
		public Builder setTravelTime(TravelTime travelTime) {
			this.travelTime = travelTime;
			return this;
		}

		/**
		 * Sets travelTime and travelDisutility.
		 *
		 */
		public Builder setBaseTravelTimeAndDisutility(TravelTime travelTime, TravelDisutility travelDisutility) {
			this.travelTime = travelTime;
			this.baseDisutility = travelDisutility;
			return this;
		}

		/**
		 * Sets the width of the time-bin. By default, it is Integer.MAX_VALUE().
		 * <p>
		 * </p>
		 * <i>Note that this needs to be set to some plausible value to enable any kind
		 * of time-dependent network!!!</i> In particular if you are using the matsim
		 * time dependent network option.
		 */
		public Builder setTimeSliceWidth(int timeSliceWidth) {
			this.timeSliceWidth = timeSliceWidth;
			return this;
		}

		/**
		 * Ensures FIFO. ! NOT YET ENABLED.
		 */
		public Builder setFIFO(boolean isFIFO) {
			this.isFIFO = isFIFO;
			return this;
		}

		/**
		 * Sets the leastCostPathCalculatorFactory to create the calculator to calculate
		 * networkPaths, travelTimes and transportCosts.
		 * <p>
		 * NOTE, make sure the leastCostPathCalculatorFactory is threadSafe, since for
		 * each thread a new LCPA is created with the same LCPA-factory. That is,
		 * memorizing data in the factory-obj might violate thread-safety.
		 * <p>
		 * By default, it use {@link SpeedyALTFactory}
		 *
		 * @param  leastCostPathCalcFactory {@link LeastCostPathCalculatorFactory}
		 * @return this builder
		 */
		public Builder setThreadSafeLeastCostPathCalculatorFactory(
				LeastCostPathCalculatorFactory leastCostPathCalcFactory) {
			this.leastCostPathCalculatorFactory = leastCostPathCalcFactory;
			return this;
		}

		public Builder setRoadPricingScheme( RoadPricingScheme roadPricingScheme) {
			if (roadPricingScheme != null) {
				withToll = true;
				this.roadPricingScheme = roadPricingScheme;
			} else {
				log.debug("RoadPricingScheme is null. Tolls cannot be considered.");
			}
			return this;
		}

		/**
		 * Builds the network-based transport costs which are the basis for solving the
		 * {@link VehicleRoutingProblem}.
		 * <p>
		 * </p>
		 * Comments:
		 * <ul>
		 * <li>By default, this will take free speed travel times.
		 * <li>yyyy These free speed travel times do <i>not</i> take the time-dependent
		 * network into account. kai, jan'14
		 * <li>Either can be changed with builder.setTravelTime(...) or with
		 * builder.setBaseTravelTimeAndDisutility(...).
		 * </ul>
		 *
		 * @return {@link NetworkBasedTransportCosts}
		 */
		public NetworkBasedTransportCosts build() {
			if (baseDisutility == null) {
				if (isFIFO)
					travelTime = new FiFoTravelTime(travelTime, timeSliceWidth);
				baseDisutility = new BaseVehicleTransportCosts(typeSpecificCosts, travelTime);
			}
			if (withToll) {
				finalDisutility = new VehicleTransportCostsIncludingToll(baseDisutility, roadPricingScheme );
			} else
				finalDisutility = baseDisutility;
			return new NetworkBasedTransportCosts(this);
		}

		/**
		 * Adds type-specific costs. If typeId already exists, existing entry is
		 * overwritten.
		 *
		 * @param typeId the vehicleType-id as String
		 * @param fix fix costs for the vehicle
		 * @param perSecond variable costs per second
		 * @param perMeter variable costs per meter
		 */
		public void addVehicleTypeSpecificCosts(String typeId, double fix, double perSecond, double perMeter) {
			typeSpecificCosts.put(typeId, new VehicleTypeVarCosts(perMeter, perSecond));
		}

	}

	private final Network network;

	/**
	 * cost-cache to cache transport-costs and transport-times (see
	 * {@link TransportData}) according to {@link TransportDataKey}
	 */
	private final ConcurrentHashMap<TransportDataKey, TransportData> costCache = new ConcurrentHashMap<>();

	/**
	 * caches leastCostPathCalculators according to
	 * <code>Thread.currentThread().getId()</code>
	 */
	private final ConcurrentHashMap<Long, LeastCostPathCalculator> routerCache = new ConcurrentHashMap<>();

	private final TravelDisutility travelDisutility;

	private final TravelTime travelTime;

	/**
	 * the width of the time-bin
	 */
	private final int timeSliceWidth;

	public final Counter ttMemorizedCounter;

	public final Counter ttRequestedCounter;

	/** Identifies cached wrappers without mixing actual vehicles and vehicle-independent estimates. */
	private record VehicleKey(String vehicleId, String vehicleTypeId) {}

	private final Map<VehicleKey, org.matsim.vehicles.Vehicle> matsimVehicles = new ConcurrentHashMap<>();

	private final Map<String, VehicleType> vehicleTypes;

	private final SingleModeNetworksCache modeNetworks;

	private static final TransportData UNREACHABLE = new TransportData(
		Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);

	/**
	 * by default sets the {@link SpeedyALTFactory}
	 */
	private final LeastCostPathCalculatorFactory leastCostPathCalculatorFactory;

	private final Collection<InternalLeastCostPathCalculatorListener> listeners = new ArrayList<>();

	private final String defaultTypeId;

	private final org.matsim.vehicles.Vehicle defaultVehicle;

	private NetworkBasedTransportCosts(Builder builder) {
		super();
		this.travelDisutility = builder.finalDisutility;
		this.travelTime = builder.travelTime;
		this.network = builder.network;
		this.leastCostPathCalculatorFactory = builder.leastCostPathCalculatorFactory;
		this.timeSliceWidth = builder.timeSliceWidth;
		this.defaultTypeId = builder.defaultTypeId;
		// This synthetic vehicle is used only for vehicle-independent estimates, which use the full network.
		this.defaultVehicle = VehicleUtils.createVehicle(Id.createVehicleId("default"),
			VehicleUtils.createVehicleType(Id.createVehicleTypeId(defaultTypeId), TransportMode.car));
		this.vehicleTypes = Map.copyOf(builder.vehicleTypes);
		NetworkConfigGroup networkConfig = new NetworkConfigGroup();
		networkConfig.setTimeVariantNetwork(network instanceof TimeDependentNetwork);
		this.modeNetworks = new SingleModeNetworksCache(network, networkConfig);
		this.ttMemorizedCounter = new Counter("#TransportCostValues cached ");
		this.ttRequestedCounter = new Counter("numTravelCosts requested ");
	}

	/**
	 * Gets the transport-time.
	 *
	 * <p>
	 * If <code>fromId.equals(toId)</code> it returns 0.0. Otherwise, it looks up in
	 * the cache whether the transport-time has already been computed (see
	 * {@link TransportDataKey}, {@link TransportData}). If so, it returns the
	 * cached travel-time. If not, it computes and caches new values with the
	 * leastCostPathCalc defined in here.
	 *
	 * @exception  IllegalStateException if vehicle is null
	 */
	@Override
	public double getTransportTime(Location fromId, Location toId, double departureTime, Driver driver,
			Vehicle vehicle) {
		return getTransportData(fromId, toId, departureTime, vehicle).transportTime;
	}

	private void informEndCalc() {
		for (InternalLeastCostPathCalculatorListener l : listeners)
			l.endCalculation(Thread.currentThread().threadId());
	}

	private void informStartCalc() {
		for (InternalLeastCostPathCalculatorListener l : listeners)
			l.startCalculation(Thread.currentThread().threadId());
	}

	/**
	 * Gets the transport-costs.
	 *
	 * <p>
	 * If <code>fromId.equals(toId)</code> it returns 0.0. Otherwise, it looks up in
	 * the cache whether the transport-costs have already been computed (see
	 * {@link TransportDataKey}, {@link TransportData}). If so, it returns the
	 * cached travel-cost value. If not, it computes and caches new values with the
	 * leastCostPathCalc defined in here.
	 *
	 * @exception  IllegalStateException if vehicle is null
	 */
	@Override
	public double getTransportCost(Location fromId, Location toId, double departureTime, Driver driver,
			Vehicle vehicle) {
		return getTransportData(fromId, toId, departureTime, vehicle).transportCosts;
	}

	/**
	 * Gets the distance for the transport.
	 *
	 * <p>
	 * If <code>fromId.equals(toId)</code> it returns 0.0. Otherwise, it looks up in
	 * the cache whether the transport-distance has already been computed (see
	 * {@link TransportDataKey}, {@link TransportData}). If so, it returns the
	 * cached distance. If not, it computes and caches new values with the
	 * leastCostPathCalc defined in here.
	 *
	 * @exception  IllegalStateException if vehicle is null
	 */
	@Override
	public double getDistance(Location fromId, Location toId, double departureTime, Vehicle vehicle) {
		return getTransportData(fromId, toId, departureTime, vehicle).transportDistance;
	}

	/**
	 * Returns infinite costs, travel time, and distance for connections that the vehicle cannot use.
	 * Infinite travel time lets jsprit's hard time-window constraint reject infeasible insertions.
	 */
	private TransportData getTransportData(Location fromId, Location toId, double departureTime, Vehicle vehicle) {
		if (fromId == null || toId == null) {
			throw new IllegalStateException("either fromId (" + fromId + ") or toId (" + toId
				+ ") is null [departureTime=" + departureTime + "][vehicle=" + vehicle + "]");
		}
		int timeSlice = getTimeSlice(departureTime);
		String typeId = vehicle == null ? defaultTypeId : vehicle.getType().getTypeId();
		TransportDataKey key = new TransportDataKey(fromId.getId(), toId.getId(), timeSlice, typeId);
		TransportData cached = costCache.get(key);
		if (cached != null) {
			return cached;
		}
		informStartCalc();
		try {
			Link fromLink = Objects.requireNonNull(network.getLinks().get(Id.createLinkId(fromId.getId())), "from link is missing: " + fromId);
			Link toLink = Objects.requireNonNull(network.getLinks().get(Id.createLinkId(toId.getId())), "to link is missing: " + toId);
			org.matsim.vehicles.Vehicle matsimVehicle = vehicle == null ? defaultVehicle : getMatsimVehicle(vehicle);
			double routingTime = (double) timeSlice * timeSliceWidth;
			Path path = getRouter().calcLeastCostPath(fromLink, toLink, routingTime, null, matsimVehicle);
			TransportData data;
			if (path == null) {
				data = UNREACHABLE;
			} else if (fromId.equals(toId)) {
				data = new TransportData(0., 0., 0.);
			} else {
				double arrivalTime = routingTime + path.travelTime;
				double additionalCostTo = travelDisutility.getLinkTravelDisutility(toLink, arrivalTime, null, matsimVehicle);
				double additionalTimeTo = travelTime.getLinkTravelTime(toLink, arrivalTime, null, matsimVehicle);
				double distance = fromLink.getLength();
				for (Link link : path.links) {
					distance += link.getLength();
				}
				data = new TransportData(path.travelCost + additionalCostTo, path.travelTime + additionalTimeTo, distance);
			}
			TransportData existing = costCache.putIfAbsent(key, data);
			if (existing != null) {
				return existing;
			}
			ttMemorizedCounter.incCounter();
			return data;
		} finally {
			informEndCalc();
		}
	}

	/**
	 * @return the listeners
	 */
	public Collection<InternalLeastCostPathCalculatorListener> getInternalListeners() {
		return listeners;
	}

	/**
	 * Backward transport-costs are approximated by calculating
	 * <code>getTransportCost(fromId, toId, arrivalTime, driver, vehicle);</code>.
	 *
	 * <p>
	 * This is a rather bad approximation. If you require this, you should implement
	 * another {@link VehicleRoutingTransportCosts}
	 *
	 * @exception  IllegalStateException if vehicle is null
	 */
	@Override
	public double getBackwardTransportCost(Location fromId, Location toId, double arrivalTime, Driver driver,
			Vehicle vehicle) {
		return getTransportCost(fromId, toId, arrivalTime, driver, vehicle);
	}

	/**
	 * Backward transport-time are approximated by calculating
	 * <code>getTransportTime(fromId, toId, arrivalTime, driver, vehicle);</code>.
	 *
	 * <p>
	 * This is a rather bad approximation. If you require this, you should implement
	 * another {@link VehicleRoutingTransportCosts}.
	 *
	 * @exception  IllegalStateException if vehicle is null
	 */
	@Override
	public double getBackwardTransportTime(Location fromId, Location toId, double arrivalTime, Driver driver,
			Vehicle vehicle) {
		return getTransportTime(fromId, toId, arrivalTime, driver, vehicle);
	}

	private static void requireNetworkMode(VehicleType type) {
		if (!type.hasNetworkMode() || type.getNetworkMode().isBlank()) {
			throw new IllegalStateException("Vehicle type '" + type.getId()
				+ "' must have a nonblank networkMode. Set networkMode explicitly on the MATSim vehicle type.");
		}
	}

	private org.matsim.vehicles.Vehicle getMatsimVehicle(Vehicle vehicle) {
		VehicleKey key = new VehicleKey(vehicle.getId(), vehicle.getType().getTypeId());
		return matsimVehicles.computeIfAbsent(key, id ->
			new MatsimVehicleWrapper(vehicle, vehicleTypes.get(vehicle.getType().getTypeId())));
	}

	public LeastCostPathCalculator getRouter() {
		return routerCache.computeIfAbsent(Thread.currentThread().threadId(), id -> new NetworkModeRouter());
	}

	private int getTimeSlice(double time) {
		return (int) (time / timeSliceWidth);
	}

	/**
	 * @return true if routing distinguishes between different departure-time slices
	 */
	public boolean usesTimeDependentRouting() {
		return timeSliceWidth != Integer.MAX_VALUE;
	}

	/**
	 * Gets the network the calculation is based on.
	 *
	 * @return the network
	 */
	public Network getNetwork() {
		return network;
	}

	/**
	 * Gets the travel-time.
	 *
	 * @return {@link TravelTime}
	 */
	public TravelTime getTravelTime() {
		return travelTime;
	}

	/**
	 * Selects a mode-filtered network for each vehicle and keeps one delegate per mode on this thread.
	 * Vehicle-independent neighborhood estimates use the full network.
	 */
	private final class NetworkModeRouter implements LeastCostPathCalculator {
		private final Map<Network, LeastCostPathCalculator> delegates = new HashMap<>();
		private NoPathBehavior noPathBehavior = NoPathBehavior.none;

		private Network getRoutingNetwork(org.matsim.vehicles.Vehicle vehicle) {
			return vehicle.getType().getId().toString().equals(defaultTypeId) ? network
				: modeNetworks.getOrCreateSingleModeNetwork(vehicle.getType().getNetworkMode());
		}

		private LeastCostPathCalculator getDelegate(Network routingNetwork) {
			return delegates.computeIfAbsent(routingNetwork, filtered -> {
				LeastCostPathCalculator delegate = leastCostPathCalculatorFactory.createPathCalculator(filtered, travelDisutility, travelTime);
				delegate.setNoPathBehavior(noPathBehavior);
				return delegate;
			});
		}

		@Override
		public Path calcLeastCostPath(Link fromLink, Link toLink, double startTime, Person person, org.matsim.vehicles.Vehicle vehicle) {
			return calcLeastCostPath(fromLink, toLink, startTime, person, vehicle, Double.POSITIVE_INFINITY);
		}

		@Override
		public Path calcLeastCostPath(Link fromLink, Link toLink, double startTime, Person person,
									  org.matsim.vehicles.Vehicle vehicle, double maxCost) {
			Network routingNetwork = getRoutingNetwork(vehicle);
			Link filteredFrom = routingNetwork.getLinks().get(fromLink.getId());
			Link filteredTo = routingNetwork.getLinks().get(toLink.getId());
			if (filteredFrom == null || filteredTo == null) {
				LeastCostPathUtils.handleNotFound(noPathBehavior, log, fromLink, toLink, person, vehicle);
				return null;
			}
			if (filteredFrom.getId().equals(filteredTo.getId())) {
				return new Path(List.of(filteredFrom.getToNode()), List.of(), 0., 0.);
			}
			return getDelegate(routingNetwork).calcLeastCostPath(filteredFrom, filteredTo, startTime, person, vehicle, maxCost);
		}

		@Override
		public Path calcLeastCostPath(Node fromNode, Node toNode, double startTime, Person person, org.matsim.vehicles.Vehicle vehicle) {
			Network routingNetwork = getRoutingNetwork(vehicle);
			Node filteredFrom = routingNetwork.getNodes().get(fromNode.getId());
			Node filteredTo = routingNetwork.getNodes().get(toNode.getId());
			if (filteredFrom == null || filteredTo == null) {
				LeastCostPathUtils.handleNotFound(noPathBehavior, log, fromNode, toNode, person, vehicle);
				return null;
			}
			return getDelegate(routingNetwork).calcLeastCostPath(filteredFrom, filteredTo, startTime, person, vehicle);
		}

		@Override
		public void setNoPathBehavior(NoPathBehavior behavior) {
			noPathBehavior = Objects.requireNonNull(behavior);
			delegates.values().forEach(delegate -> delegate.setNoPathBehavior(behavior));
		}
	}

}
