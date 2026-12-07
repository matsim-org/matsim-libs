/* *********************************************************************** *
 * project: org.matsim.*
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2018 by the members listed in the COPYING,        *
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
package org.matsim.contrib.drt.routing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.MoreObjects;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.drt.optimizer.constraints.DrtRouteConstraints;
import org.matsim.contrib.dvrp.load.DvrpLoad;
import org.matsim.contrib.dvrp.load.DvrpLoadType;
import org.matsim.contrib.dvrp.path.VrpPathWithTravelData;
import org.matsim.contrib.dvrp.router.RoutedStopCandidates;
import org.matsim.contrib.dvrp.router.StopCandidatesRoute;
import org.matsim.core.population.routes.AbstractRoute;
import org.matsim.core.utils.misc.OptionalTime;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Assumptions:
 * <ul>
 * <li>{@code maxWaitTime} is the maximum wait time</li>
 * <li>{@code directRideTime} is the time of an unshared ride</li>
 * <li>{@code travelTime} is the maximum travel (wait+ride) time (excluding walk to/from the stop)</li>
 * </ul>
 *
 * @author michalm (Michal Maciejewski)
 */
public class DrtRoute extends AbstractRoute implements StopCandidatesRoute {
  	private final static ObjectMapper OBJECT_MAPPER = new ObjectMapper();
	public final static String ROUTE_TYPE = TransportMode.drt;
	private RouteDescription routeDescription = null;

	public DrtRoute(Id<Link> startLinkId, Id<Link> endLinkId) {
		super(startLinkId, endLinkId);
		this.routeDescription = new RouteDescription();
	}

	public double getDirectRideTime() {
		return routeDescription.getDirectRideTime();
	}

	public List<String> getUnsharedPath() {
		return routeDescription.getUnsharedPath();
	}

	public double getMaxTravelTime() {
		return getTravelTime().seconds(); // currently DrtRoute.travelTime is set to the max allowed travel time
	}

	public DrtRouteConstraints getConstraints() {
		return routeDescription.getConstraints();
	}

	public void setDirectRideTime(double directRideTime) {
		this.routeDescription.setDirectRideTime(directRideTime);
	}

	public void setUnsharedPath(VrpPathWithTravelData unsharedPath) {
		List<String> links = new ArrayList<String>();
		unsharedPath.iterator().forEachRemaining(l->{links.add(l.getId().toString());});
		this.routeDescription.setUnsharedPath(links);
	}

	public void setConstraints(DrtRouteConstraints constraints) {
		//TODO: consolidate constraints / route description
		this.routeDescription.setConstraints(constraints);
		super.setTravelTime(constraints.maxTravelDuration());
	}

	/**
	 * @return the stop candidates of the trip (first = preferred = the stops of this route as routed), if the trip was
	 * routed with more than one candidate
	 */
	@Override
	public Optional<RoutedStopCandidates> getStopCandidates() {
		return Optional.ofNullable(routeDescription.getStopCandidates()).map(StopCandidatesDescription::toStopCandidates);
	}

	@Override
	public void setStopCandidates(RoutedStopCandidates stopCandidates) {
		routeDescription.setStopCandidates(
				stopCandidates == null ? null : StopCandidatesDescription.of(stopCandidates));
	}

	private DvrpLoad load;

	public DvrpLoad getLoad(DvrpLoadType loadType) {
		if (load == null) {
			load = loadType.deserialize(routeDescription.getLoad());
		}

		return load;
	}

	public void setLoad(DvrpLoad load, DvrpLoadType loadType) {
		this.load = load;
		routeDescription.setLoad(loadType.serialize(load));
	}

	@Override
	public String getRouteDescription() {
		try {
			return OBJECT_MAPPER.writeValueAsString(routeDescription);
		} catch (JsonProcessingException e) {
			throw new RuntimeException(e);
		}
	}

	@Override
	public void setRouteDescription(String routeDescription) {
	    try {
	    	this.routeDescription = OBJECT_MAPPER.readValue(routeDescription, RouteDescription.class);
	    } catch (IOException e) {
	    	throw new RuntimeException("Unsupported RouteDescription: " + routeDescription, e);
	    }
	}

	@Override
	public String getRouteType() {
		return ROUTE_TYPE;
	}

	@Override
	public DrtRoute clone() {
		return (DrtRoute)super.clone();
	}

	private double requiresZeroOrPositive(double value) {
		checkArgument(value >= 0 || value <= Double.MAX_VALUE, "Value: (%s) must be zero or positive", value);
		return value;
	}


	@Override
	public String toString() {
		return MoreObjects.toStringHelper(this)
				.add("constraints", routeDescription.constraints)
				.add("directRideTime", routeDescription.getDirectRideTime())
				.add("load", routeDescription.getLoad())
				.add("super", super.toString())
				.toString();
	}


	public static class RouteDescription {
		private OptionalTime directRideTime = OptionalTime.undefined();
		private List<String> unsharedPath = new ArrayList<>();
		private String load = null;

		private DrtRouteConstraints constraints = DrtRouteConstraints.UNDEFINED;

		private StopCandidatesDescription stopCandidates = null;

		/**
		 * Omitted if not set, so that routes without stop candidates are written as before.
		 */
		@JsonProperty("stopCandidates")
		@JsonInclude(JsonInclude.Include.NON_NULL)
		public StopCandidatesDescription getStopCandidates() {
			return stopCandidates;
		}

		public void setStopCandidates(StopCandidatesDescription stopCandidates) {
			this.stopCandidates = stopCandidates;
		}

		@JsonProperty("directRideTime")
		public double getDirectRideTime() {
			return directRideTime.isUndefined() ? OptionalTime.undefined().seconds() : directRideTime.seconds();
		}

		@JsonProperty("constraints")
		public DrtRouteConstraints getConstraints() {
			return constraints;
		}

		@JsonProperty("unsharedPath")
		public List<String> getUnsharedPath() {
			return unsharedPath;
		}

		@JsonProperty("load")
		public String getLoad() {
			return load;
		}

		public void setLoad(String load) {
			this.load = load;
		}

		public void setDirectRideTime(double directRideTime) {
			this.directRideTime = OptionalTime.defined(directRideTime);
		}

		public void setConstraints(DrtRouteConstraints constraints) {
			this.constraints = constraints;
		}

		public void setUnsharedPath(List<String> unsharedPath) {
			this.unsharedPath = unsharedPath;
		}
	}

	/**
	 * Serialised form of {@link RoutedStopCandidates} in the route description.
	 */
	public record StopCandidatesDescription(@JsonProperty("access") List<CandidateDescription> access,
											@JsonProperty("egress") List<CandidateDescription> egress) {
		static StopCandidatesDescription of(RoutedStopCandidates candidates) {
			return new StopCandidatesDescription(candidates.access().stream().map(CandidateDescription::of).toList(),
					candidates.egress().stream().map(CandidateDescription::of).toList());
		}

		RoutedStopCandidates toStopCandidates() {
			return new RoutedStopCandidates(access.stream().map(CandidateDescription::toCandidate).toList(),
					egress.stream().map(CandidateDescription::toCandidate).toList());
		}

		/**
		 * @return the candidates as JSON, in the same form as in the route description (e.g. for events)
		 */
		public static String toJson(RoutedStopCandidates candidates) {
			try {
				return OBJECT_MAPPER.writeValueAsString(of(candidates));
			} catch (JsonProcessingException e) {
				throw new RuntimeException(e);
			}
		}

		public static RoutedStopCandidates fromJson(String json) {
			try {
				return OBJECT_MAPPER.readValue(json, StopCandidatesDescription.class).toStopCandidates();
			} catch (JsonProcessingException e) {
				throw new RuntimeException(e);
			}
		}
	}

	public record CandidateDescription(@JsonProperty("link") String link, @JsonProperty("x") double x,
									   @JsonProperty("y") double y, @JsonProperty("walkDuration") double walkDuration,
									   @JsonProperty("walkDistance") double walkDistance) {
		static CandidateDescription of(RoutedStopCandidates.Candidate candidate) {
			return new CandidateDescription(candidate.linkId().toString(), candidate.coord().getX(),
					candidate.coord().getY(), candidate.walkDuration(), candidate.walkDistance());
		}

		RoutedStopCandidates.Candidate toCandidate() {
			return new RoutedStopCandidates.Candidate(Id.createLinkId(link), new Coord(x, y), walkDuration, walkDistance);
		}
	}
}
