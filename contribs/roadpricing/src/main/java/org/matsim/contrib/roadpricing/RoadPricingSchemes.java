package org.matsim.contrib.roadpricing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.utils.objectattributes.attributable.Attributable;
import org.matsim.utils.objectattributes.attributable.Attributes;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;

/**
 * Contains toll schemes and the cost schemes they use. The structure corresponds to the file format
 * <code>roadpricing_v2.dtd</code>, files in the format <code>roadpricing_v1.dtd</code> are converted when they are read.
 * <p>
 * To customize the tolls beyond what can be stored here, see {@link TollCosts}.
 * <p>
 * This is a pure data container. Use {@link MatsimRoadPricingReader} to read it from a file, and {@link RoadPricingModule}
 * to simulate the tolls.
 */
public final class RoadPricingSchemes implements Attributable {

	/** The name used to store the schemes as scenario element. */
	public static final String ELEMENT_NAME = "roadPricingSchemes";

	private final Attributes attributes = new AttributesImpl();
	private final Map<String, CostScheme> costSchemes = new LinkedHashMap<>();
	private final Map<String, TollScheme> tollSchemes = new LinkedHashMap<>();
	private String description = null;

	@Override
	public Attributes getAttributes() {
		return this.attributes;
	}

	public String getDescription() {
		return this.description;
	}

	public void setDescription(String description) {
		this.description = description;
	}

	public Map<String, CostScheme> getCostSchemes() {
		return Collections.unmodifiableMap(this.costSchemes);
	}

	public Map<String, TollScheme> getTollSchemes() {
		return Collections.unmodifiableMap(this.tollSchemes);
	}

	/** @return the ids of the links of all toll schemes. */
	public Set<Id<Link>> getTolledLinkIds() {
		Set<Id<Link>> linkIds = new LinkedHashSet<>();
		for (TollScheme tollScheme : this.tollSchemes.values()) {
			linkIds.addAll(tollScheme.getTolledLinkIds());
		}
		return linkIds;
	}

	public CostScheme createAndAddCostScheme(String id) {
		if (this.costSchemes.containsKey(id)) {
			throw new IllegalArgumentException("There is already a costScheme with id \"" + id + "\".");
		}
		CostScheme costScheme = new CostScheme(id);
		this.costSchemes.put(id, costScheme);
		return costScheme;
	}

	public TollScheme createAndAddTollScheme(String id, String type) {
		if (this.tollSchemes.containsKey(id)) {
			throw new IllegalArgumentException("There is already a tollScheme with id \"" + id + "\".");
		}
		TollScheme tollScheme = new TollScheme(this, id, type);
		this.tollSchemes.put(id, tollScheme);
		return tollScheme;
	}

	/** @return the given id, extended by a number if there is already a cost scheme with this id */
	String getUnusedCostSchemeId(String id) {
		String unusedId = id;
		// starting at 2 would be slow for many cost schemes
		for (int i = this.costSchemes.size() + 1; this.costSchemes.containsKey(unusedId); i++) {
			unusedId = id + "-" + i;
		}
		return unusedId;
	}

	/** A single, time-dependent toll amount. */
	public static final class Cost implements Comparable<Cost> {
		/** inclusive */
		public final double startTime;
		/** exclusive */
		public final double endTime;
		public final double amount;

		public Cost(double startTime, double endTime, double amount) {
			this.startTime = startTime;
			this.endTime = endTime;
			this.amount = amount;
		}

		@Override
		public String toString() {
			return "startTime: " + this.startTime + " endTime: " + this.endTime + " amount: " + this.amount;
		}

		@Override
		public int compareTo(Cost o) {
			return Double.compare(this.startTime, o.startTime);
		}

		@Override
		public boolean equals(Object obj) {
			return obj instanceof Cost other
				&& this.startTime == other.startTime && this.endTime == other.endTime && this.amount == other.amount;
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.startTime, this.endTime, this.amount);
		}
	}

	/** A list of time-dependent costs that can be used by multiple toll schemes. */
	public static final class CostScheme implements Attributable {
		private final String id;
		private final Attributes attributes = new AttributesImpl();
		private final List<Cost> costs = new ArrayList<>();

		private CostScheme(String id) {
			this.id = id;
		}

		public String getId() {
			return this.id;
		}

		@Override
		public Attributes getAttributes() {
			return this.attributes;
		}

		/** @return the costs, sorted by start time and without overlaps. */
		public List<Cost> getCosts() {
			return Collections.unmodifiableList(this.costs);
		}

		/** @return the cost at the given time, or <code>null</code> if there is none at that time. */
		public Cost getCost(double time) {
			for (Cost cost : this.costs) {
				if (time >= cost.startTime && time < cost.endTime) {
					return cost;
				}
			}
			return null;
		}

		/**
		 * @param startTime inclusive, may be {@link Double#NEGATIVE_INFINITY}
		 * @param endTime exclusive, may be {@link Double#POSITIVE_INFINITY}
		 */
		public Cost createAndAddCost(double startTime, double endTime, double amount) {
			Cost cost = new Cost(startTime, endTime, amount);
			if (!(startTime < endTime)) {
				throw new IllegalArgumentException("The start time must be before the end time in costScheme \"" + this.id + "\": " + cost);
			}
			for (Cost other : this.costs) {
				if (startTime < other.endTime && other.startTime < endTime) {
					throw new IllegalArgumentException("Costs overlap in costScheme \"" + this.id + "\": " + other + " / " + cost);
				}
			}
			this.costs.add(cost);
			Collections.sort(this.costs);
			return cost;
		}

		void removeCost(Cost cost) {
			this.costs.remove(cost);
		}
	}

	/**
	 * A toll of a specific type, e.g. the area toll of one city or the toll of one tunnel.
	 * <p>
	 * The methods of {@link RoadPricingScheme} only provide the default costs, as they do not know the vehicle type. Use the
	 * {@link #getLinkGroups() link groups} to get the costs of a specific vehicle type.
	 */
	public static final class TollScheme implements RoadPricingScheme, Attributable {
		private final RoadPricingSchemes schemes;
		private final String id;
		private final String type;
		private final Attributes attributes = new AttributesImpl();
		private final List<LinkGroup> linkGroups = new ArrayList<>();
		private final Map<Id<Link>, LinkGroup> linkGroupPerLink = new LinkedHashMap<>();

		private TollScheme(RoadPricingSchemes schemes, String id, String type) {
			this.schemes = schemes;
			this.id = id;
			this.type = type;
		}

		public String getId() {
			return this.id;
		}

		/** @return the same as {@link #getId()} */
		@Override
		public String getName() {
			return this.id;
		}

		/** @return the description of the {@link RoadPricingSchemes} this toll scheme belongs to. */
		@Override
		public String getDescription() {
			return this.schemes.getDescription();
		}

		@Override
		public String getType() {
			return this.type;
		}

		@Override
		public Attributes getAttributes() {
			return this.attributes;
		}

		public List<LinkGroup> getLinkGroups() {
			return Collections.unmodifiableList(this.linkGroups);
		}

		/** @return the ids of the links of all link groups. */
		@Override
		public Set<Id<Link>> getTolledLinkIds() {
			return Collections.unmodifiableSet(this.linkGroupPerLink.keySet());
		}

		/**
		 * @return the default cost of the link, or <code>null</code> if there is none. It is independent of the person and the vehicle.
		 */
		@Override
		public Cost getLinkCostInfo(Id<Link> linkId, double time, Id<Person> personId, Id<Vehicle> vehicleId) {
			LinkGroup linkGroup = this.linkGroupPerLink.get(linkId);
			CostRef costRef = linkGroup == null ? null : linkGroup.getCostRef(null);
			return costRef == null ? null : costRef.getCost(time);
		}

		@Override
		public Cost getTypicalLinkCostInfo(Id<Link> linkId, double time) {
			return getLinkCostInfo(linkId, time, null, null);
		}

		/** @return the default costs of the first link group. */
		@Override
		public List<Cost> getTypicalCosts() {
			return this.linkGroups.isEmpty() ? List.of() : this.linkGroups.getFirst().getDefaultCosts();
		}

		/**
		 * @return all tolled links with their default costs. The value is <code>null</code> for the links of the first link group,
		 * 	to which {@link #getTypicalCosts()} applies, and an empty list for links without default costs.
		 */
		@Override
		public Map<Id<Link>, List<Cost>> getTypicalCostsForLink() {
			Map<Id<Link>, List<Cost>> costs = new LinkedHashMap<>();
			for (LinkGroup linkGroup : this.linkGroups) {
				List<Cost> groupCosts = linkGroup == this.linkGroups.getFirst() ? null : linkGroup.getDefaultCosts();
				for (Id<Link> linkId : linkGroup.getLinkIds()) {
					costs.put(linkId, groupCosts);
				}
			}
			return costs;
		}

		/** @return whether the costs depend on the vehicle type for at least some links. */
		boolean hasVehicleTypeCosts() {
			return this.linkGroups.stream().anyMatch(LinkGroup::hasVehicleTypeCosts);
		}

		public LinkGroup createAndAddLinkGroup() {
			LinkGroup linkGroup = new LinkGroup(this);
			this.linkGroups.add(linkGroup);
			return linkGroup;
		}
	}

	/** Links of a toll scheme that share the same costs. */
	public static final class LinkGroup {
		private final TollScheme tollScheme;
		private final List<CostRef> costRefs = new ArrayList<>();
		private final Set<Id<Link>> linkIds = new LinkedHashSet<>();

		private LinkGroup(TollScheme tollScheme) {
			this.tollScheme = tollScheme;
		}

		public List<CostRef> getCostRefs() {
			return Collections.unmodifiableList(this.costRefs);
		}

		/**
		 * @return the entry for the given vehicle type, or the default entry if the vehicle type has no entry of its own.
		 * 	Returns <code>null</code> if there is neither of them, i.e. if vehicles of this type do not pay a toll.
		 */
		public CostRef getCostRef(Id<VehicleType> vehicleTypeId) {
			CostRef defaultCostRef = null;
			for (CostRef costRef : this.costRefs) {
				if (costRef.vehicleTypeId() == null) {
					defaultCostRef = costRef;
				} else if (costRef.vehicleTypeId() == vehicleTypeId) {
					return costRef;
				}
			}
			return defaultCostRef;
		}

		boolean hasVehicleTypeCosts() {
			return this.costRefs.stream().anyMatch(costRef -> costRef.vehicleTypeId() != null);
		}

		private List<Cost> getDefaultCosts() {
			CostRef costRef = getCostRef(null);
			return costRef == null ? List.of() : costRef.costScheme().getCosts().stream().map(costRef::applyFactor).toList();
		}

		public Set<Id<Link>> getLinkIds() {
			return Collections.unmodifiableSet(this.linkIds);
		}

		/**
		 * @param vehicleTypeId the vehicle type the costs apply to, or <code>null</code> for the default costs
		 * @param factor the factor to multiply the amounts of the cost scheme with
		 */
		public void addCostRef(Id<VehicleType> vehicleTypeId, CostScheme costScheme, double factor) {
			for (CostRef other : this.costRefs) {
				if (other.vehicleTypeId() == vehicleTypeId) {
					throw new IllegalArgumentException("A linkGroup in tollScheme \"" + this.tollScheme.id + "\" has more than one costRef for "
						+ (vehicleTypeId == null ? "the default costs." : "vehType \"" + vehicleTypeId + "\"."));
				}
			}
			this.costRefs.add(new CostRef(vehicleTypeId, costScheme, factor));
		}

		public void addLink(Id<Link> linkId) {
			if (this.tollScheme.linkGroupPerLink.putIfAbsent(linkId, this) != null) {
				throw new IllegalArgumentException("Link \"" + linkId + "\" is listed more than once in tollScheme \"" + this.tollScheme.id + "\".");
			}
			this.linkIds.add(linkId);
		}
	}

	/**
	 * Assigns a cost scheme to a vehicle type.
	 *
	 * @param vehicleTypeId <code>null</code> if this is the default for all vehicle types without their own entry
	 */
	public record CostRef(Id<VehicleType> vehicleTypeId, CostScheme costScheme, double factor) {

		/** @return the amount at the given time including the factor, or 0 if there is no toll at that time. */
		public double getAmount(double time) {
			Cost cost = this.costScheme.getCost(time);
			return cost == null ? 0.0 : cost.amount * this.factor;
		}

		/** @return the cost at the given time including the factor, or <code>null</code> if there is none at that time. */
		public Cost getCost(double time) {
			Cost cost = this.costScheme.getCost(time);
			return cost == null ? null : applyFactor(cost);
		}

		private Cost applyFactor(Cost cost) {
			return this.factor == 1.0 ? cost : new Cost(cost.startTime, cost.endTime, cost.amount * this.factor);
		}
	}

}
