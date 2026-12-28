package org.matsim.contrib.roadpricing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostRef;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;

/**
 * Provides the tolls that have to be paid on a link, including the ones of custom implementations of {@link RoadPricingScheme}. Makes sure that the toll calculation and the routing use the same tolls.
 */
final class LinkTolls {

	enum TollType { DISTANCE, LINK, AREA }

	/** The toll of one toll scheme on a link. The amounts are 0 if there is no toll. */
	interface LinkToll {
		String tollSchemeId();

		TollType type();

		/** @return whether the vehicle type must be known to calculate the amount */
		boolean dependsOnVehicleType();

		/**
		 * @param vehicleTypeId may be <code>null</code> to get the default amount
		 * @return the amount the given vehicle has to pay on this link
		 */
		double getPayment(Link link, double time, Id<Person> driverId, Id<Vehicle> vehicleId, Id<VehicleType> vehicleTypeId);

		/**
		 * @param vehicleTypeId may be <code>null</code> to get the default amount
		 * @return the amount to be used for the routing, where neither the person nor the vehicle might be known
		 */
		double getTypicalAmount(Link link, double time, Id<VehicleType> vehicleTypeId);

		/** @return the highest typical amount of any time, not considering the link length */
		double getMaximumAmount(Id<Link> linkId, Id<VehicleType> vehicleTypeId);
	}

	private final RoadPricingSchemes schemes;
	private final List<String> tollSchemeIds = new ArrayList<>();
	private boolean hasAreaTolls = false;
	private final Map<Id<Link>, List<LinkToll>> tollsPerLink = new HashMap<>();
	/** Used for all links that are not part of {@link #tollsPerLink}, as custom schemes can have a toll on any link. */
	private final List<LinkToll> customTolls = new ArrayList<>();

	/** @throws IllegalArgumentException if the type of a toll scheme is not supported */
	LinkTolls(RoadPricingSchemes schemes) {
		this(schemes, schemes.getTollSchemes().values());
	}

	private LinkTolls(RoadPricingSchemes schemes, Collection<TollScheme> tollSchemes) {
		this.schemes = schemes;
		for (TollScheme tollScheme : tollSchemes) {
			TollType type = addTollScheme(tollScheme.getId(), tollScheme.getType());
			if (tollScheme.getCustomScheme() != null) {
				this.customTolls.add(new CustomToll(tollScheme.getId(), type, tollScheme.getCustomScheme()));
				continue;
			}
			for (LinkGroup linkGroup : tollScheme.getLinkGroups()) {
				LinkToll linkToll = new LinkGroupToll(tollScheme.getId(), type, linkGroup, linkGroup.hasVehicleTypeCosts());
				for (Id<Link> linkId : linkGroup.getLinkIds()) {
					this.tollsPerLink.computeIfAbsent(linkId, k -> new ArrayList<>(1)).add(linkToll);
				}
			}
		}
		this.tollsPerLink.values().forEach(tolls -> tolls.addAll(this.customTolls));
	}

	/** @throws IllegalArgumentException if the type of the scheme is not supported */
	static LinkTolls of(RoadPricingScheme scheme) {
		if (scheme instanceof TollScheme tollScheme) {
			return new LinkTolls(tollScheme.getSchemes(), List.of(tollScheme));
		}
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		schemes.addTollScheme(scheme);
		return new LinkTolls(schemes);
	}

	private TollType addTollScheme(String id, String typeName) {
		TollType type = switch (typeName) {
			case RoadPricingScheme.TOLL_TYPE_DISTANCE -> TollType.DISTANCE;
			case RoadPricingScheme.TOLL_TYPE_LINK -> TollType.LINK;
			case RoadPricingScheme.TOLL_TYPE_AREA -> TollType.AREA;
			case RoadPricingScheme.TOLL_TYPE_CORDON -> throw new IllegalArgumentException("The type \"cordon\" of tollScheme \"" + id
				+ "\" is not supported. Please use the type \"link\" instead, with the links that traverse the cordon.");
			default -> throw new IllegalArgumentException("The type \"" + typeName + "\" of tollScheme \"" + id + "\" is not supported.");
		};
		this.tollSchemeIds.add(id);
		this.hasAreaTolls |= type == TollType.AREA;
		return type;
	}

	/** @return the tolls of all toll schemes the link might be part of */
	List<LinkToll> get(Id<Link> linkId) {
		return this.tollsPerLink.getOrDefault(linkId, this.customTolls);
	}

	List<String> getTollSchemeIds() {
		return this.tollSchemeIds;
	}

	boolean hasAreaTolls() {
		return this.hasAreaTolls;
	}

	RoadPricingSchemes getSchemes() {
		return this.schemes;
	}

	private static double getAmount(TollType type, double amount, Link link) {
		return type == TollType.DISTANCE ? amount * link.getLength() : amount;
	}

	private static double getMaximum(Iterable<Cost> costs) {
		return StreamSupport.stream(costs.spliterator(), false).mapToDouble(cost -> cost.amount).max().orElse(0.0);
	}

	private record LinkGroupToll(String tollSchemeId, TollType type, LinkGroup linkGroup, boolean dependsOnVehicleType) implements LinkToll {

		@Override
		public double getPayment(Link link, double time, Id<Person> driverId, Id<Vehicle> vehicleId, Id<VehicleType> vehicleTypeId) {
			return getTypicalAmount(link, time, vehicleTypeId);
		}

		@Override
		public double getTypicalAmount(Link link, double time, Id<VehicleType> vehicleTypeId) {
			CostRef costRef = this.linkGroup.getCostRef(vehicleTypeId);
			return costRef == null ? 0.0 : getAmount(this.type, costRef.getAmount(time), link);
		}

		@Override
		public double getMaximumAmount(Id<Link> linkId, Id<VehicleType> vehicleTypeId) {
			CostRef costRef = this.linkGroup.getCostRef(vehicleTypeId);
			return costRef == null ? 0.0 : getMaximum(costRef.costScheme().getCosts()) * costRef.factor();
		}
	}

	private record CustomToll(String tollSchemeId, TollType type, RoadPricingScheme scheme) implements LinkToll {

		@Override
		public boolean dependsOnVehicleType() {
			return false; // the scheme gets the id of the vehicle, and has to find the type itself if necessary
		}

		@Override
		public double getPayment(Link link, double time, Id<Person> driverId, Id<Vehicle> vehicleId, Id<VehicleType> vehicleTypeId) {
			Cost cost = this.scheme.getLinkCostInfo(link.getId(), time, driverId, vehicleId);
			return cost == null ? 0.0 : getAmount(this.type, cost.amount, link);
		}

		@Override
		public double getTypicalAmount(Link link, double time, Id<VehicleType> vehicleTypeId) {
			Cost cost = this.scheme.getTypicalLinkCostInfo(link.getId(), time);
			return cost == null ? 0.0 : getAmount(this.type, cost.amount, link);
		}

		@Override
		public double getMaximumAmount(Id<Link> linkId, Id<VehicleType> vehicleTypeId) {
			return this.scheme.getTolledLinkIds().contains(linkId) ? getMaximum(this.scheme.getTypicalCosts()) : 0.0;
		}
	}

}
