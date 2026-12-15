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

package org.matsim.freight.carriers;

public class CarrierConstants {

	public static final String PICKUP = "pickup";
	public static final String DELIVERY = "delivery";
	public static final String START = "start";
	public static final String END = "end";
	public static final String SERVICE = "service";
	public static final String ATTRIBUTES = "attributes";
	public static final String ATTRIBUTE = "attribute";
	public static final String CARRIERS = "carriers";
	public static final String CARRIER = "carrier";
	public static final String CAPABILITIES = "capabilities";
	public static final String SHIPMENTS = "shipments";
	public static final String SHIPMENT = "shipment";
	public static final String SERVICE_ID = "serviceId";
	public static final String SERVICES = "services";
	public static final String FLEET_SIZE = "fleetSize";
	public static final String DEPOT_LINK_ID = "depotLinkId";
	public static final String ID = "id";
	public static final String FROM = "from";
	public static final String TO = "to";
	public static final String SIZE = "size";
	public static final String ACTIVITY = "act";
	public static final String TYPE = "type";
	public static final String TYPE_ID = "typeId";
	public static final String SHIPMENT_ID = "shipmentId";
	public static final String VEHICLE = "vehicle";
	public static final String VEHICLE_ID = "vehicleId";
	public static final String VEHICLES = "vehicles";
	public static final String EARLIEST_START = "earliestStart";
	public static final String LATEST_START = "latestStart";
	/**
	 * XML attribute for the latest vehicle end time.
	 * For service start time windows, use {@link #LATEST_START}.
	 */
	public static final String LATEST_END = "latestEnd";
	public static final String SERVICE_DURATION = "serviceDuration";
	public static final String PLANS = "plans";
	public static final String PLAN = "plan";
	public static final String SCORE = "score";
	public static final String CAPACITY_DEMAND = "capacityDemand";
	public static final String TOUR = "tour";
	public static final String TOUR_ID = "tourId";
	public static final String LEG = "leg";
	public static final String EXPECTED_DEP_TIME = "expected_dep_time";
	public static final String EXPECTED_TRANSP_TIME = "expected_transp_time";
	public static final String ROUTE = "route";
	public static final String EARLIEST_START_PICKUP = "earliestStartPickup";
	public static final String LATEST_START_PICKUP = "latestStartPickup";
	public static final String EARLIEST_START_DELIVERY = "earliestStartDelivery";
	public static final String LATEST_START_DELIVERY = "latestStartDelivery";
	/**
	 * @deprecated Use {@link #EARLIEST_START_PICKUP} when writing XML.
	 * This legacy attribute name is retained for reading existing files.
	 */
	@Deprecated(since = "2026-12")
	public static final String START_PICKUP = "startPickup";
	/**
	 * @deprecated Use {@link #LATEST_START_PICKUP} when writing XML.
	 * This legacy attribute name is retained for reading existing files.
	 */
	@Deprecated(since = "2026-12")
	public static final String END_PICKUP = "endPickup";
	/**
	 * @deprecated Use {@link #EARLIEST_START_DELIVERY} when writing XML.
	 * This legacy attribute name is retained for reading existing files.
	 */
	@Deprecated(since = "2026-12")
	public static final String START_DELIVERY = "startDelivery";
	/**
	 * @deprecated Use {@link #LATEST_START_DELIVERY} when writing XML.
	 * This legacy attribute name is retained for reading existing files.
	 */
	@Deprecated(since = "2026-12")
	public static final String END_DELIVERY = "endDelivery";
	public static final String PICKUP_SERVICE_TIME = "pickupServiceTime";
	public static final String DELIVERY_SERVICE_TIME = "deliveryServiceTime";
	public static final String SELECTED = "selected";
	public static final String END_TIME = "end_time";
	public static final String VEHICLE_TYPES_MSG = "It used to be possible to have vehicle types both in the plans file, and in a separate file.  The " +
			"first option is no longer possible." ;

}
