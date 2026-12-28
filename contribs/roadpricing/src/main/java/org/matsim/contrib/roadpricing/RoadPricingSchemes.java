package org.matsim.contrib.roadpricing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.utils.objectattributes.attributable.Attributable;
import org.matsim.utils.objectattributes.attributable.Attributes;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;
import org.matsim.utils.objectattributes.attributable.AttributesUtils;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;

/**
 * Contains toll schemes and the cost schemes they use. The structure corresponds to the file format
 * <code>roadpricing_v2.dtd</code>, files in the format <code>roadpricing_v1.dtd</code> are converted when they are read.
 * <p>
 * Custom implementations of {@link RoadPricingScheme} can be added as well, see {@link #addTollScheme(RoadPricingScheme)}.
 * <p>
 * This is a pure data container. Use {@link MatsimRoadPricingReader} to read it from a file, and {@link RoadPricingModule}
 * to simulate the tolls.
 */
public final class RoadPricingSchemes implements Attributable {

	/** The name used to store the schemes as scenario element. */
	public static final String ELEMENT_NAME = "roadPricingSchemes";

	private static final Logger log = LogManager.getLogger(RoadPricingSchemes.class);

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
		TollScheme tollScheme = new TollScheme(this, id, type, null);
		this.tollSchemes.put(id, tollScheme);
		return tollScheme;
	}

	/**
	 * Adds a scheme that was created independently of this container.
	 * <ul>
	 *   <li>A {@link TollScheme} of another container is copied, including its costs per vehicle type.</li>
	 *   <li>For any other implementation, the returned toll scheme keeps using the given object to determine the costs, so that
	 *   they can still depend on the person or vehicle. The link groups only contain a copy of its typical costs. They
	 *   are used to write the scheme to a file, as custom code cannot be stored there.</li>
	 * </ul>
	 * An existing toll scheme with the same name is replaced. This makes it possible to add a scheme that wraps an existing one, like
	 * {@link RoadPricingSchemeUsingTollFactor}, without vehicles having to pay twice.
	 *
	 * @return the toll scheme in this container that represents the given scheme
	 */
	public TollScheme addTollScheme(RoadPricingScheme scheme) {
		String id = String.valueOf(scheme.getName());
		TollScheme existing = this.tollSchemes.get(id);
		if (existing == scheme) {
			return existing;
		}
		if (existing != null) {
			log.warn("Replacing the existing toll scheme \"{}\" with another one of the same name.", id);
			removeTollScheme(existing);
		}
		if (this.description == null) {
			this.description = scheme.getDescription();
		}

		RoadPricingScheme customScheme = scheme instanceof TollScheme other ? other.customScheme : scheme;
		TollScheme tollScheme = new TollScheme(this, id, scheme.getType(), customScheme);
		this.tollSchemes.put(id, tollScheme);
		if (scheme instanceof TollScheme other) {
			copyLinkGroups(other, tollScheme);
		} else {
			RoadPricingReaderXMLv1.addLinkGroups(this, tollScheme, scheme.getTypicalCosts(), scheme.getTypicalCostsForLink());
		}
		return tollScheme;
	}

	private void copyLinkGroups(TollScheme from, TollScheme to) {
		AttributesUtils.copyTo(from.getAttributes(), to.getAttributes());
		Map<CostScheme, CostScheme> copies = new HashMap<>();
		for (LinkGroup linkGroup : from.linkGroups) {
			LinkGroup newGroup = to.createAndAddLinkGroup();
			for (CostRef costRef : linkGroup.costRefs) {
				CostScheme costScheme = copies.computeIfAbsent(costRef.costScheme(), original -> {
					CostScheme copy = createAndAddCostScheme(getUnusedCostSchemeId(original.id));
					copy.costs.addAll(original.costs);
					AttributesUtils.copyTo(original.attributes, copy.attributes);
					return copy;
				});
				newGroup.addCostRef(costRef.vehicleTypeId(), costScheme, costRef.factor());
			}
			linkGroup.linkIds.forEach(newGroup::addLink);
		}
	}

	/** Removes the toll scheme and those of its cost schemes that are not used by any other toll scheme. */
	private void removeTollScheme(TollScheme tollScheme) {
		this.tollSchemes.remove(tollScheme.id);
		Set<CostScheme> stillUsed = new HashSet<>();
		this.tollSchemes.values().forEach(other -> stillUsed.addAll(other.getCostSchemes()));
		for (CostScheme costScheme : tollScheme.getCostSchemes()) {
			if (!stillUsed.contains(costScheme)) {
				this.costSchemes.remove(costScheme.id, costScheme);
			}
		}
	}

	/** @return the given id, extended by a number if there is already a cost scheme with this id */
	String getUnusedCostSchemeId(String id) {
		String unusedId = id;
		for (int i = 2; this.costSchemes.containsKey(unusedId); i++) {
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
		/** Determines the costs instead of the link groups if it is not <code>null</code>. */
		private final RoadPricingScheme customScheme;

		private TollScheme(RoadPricingSchemes schemes, String id, String type, RoadPricingScheme customScheme) {
			this.schemes = schemes;
			this.id = id;
			this.type = type;
			this.customScheme = customScheme;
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

		/** @return the custom implementation that determines the costs, or <code>null</code> if the link groups do. */
		RoadPricingScheme getCustomScheme() {
			return this.customScheme;
		}

		private Set<CostScheme> getCostSchemes() {
			Set<CostScheme> costSchemes = new HashSet<>();
			this.linkGroups.forEach(linkGroup -> linkGroup.costRefs.forEach(costRef -> costSchemes.add(costRef.costScheme())));
			return costSchemes;
		}

		RoadPricingSchemes getSchemes() {
			return this.schemes;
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
			return this.customScheme != null ? this.customScheme.getTolledLinkIds() : Collections.unmodifiableSet(this.linkGroupPerLink.keySet());
		}

		/**
		 * @return the default cost of the link, or <code>null</code> if there is none. It is independent of the person and the vehicle,
		 * 	except for custom schemes added with {@link RoadPricingSchemes#addTollScheme(RoadPricingScheme)}.
		 */
		@Override
		public Cost getLinkCostInfo(Id<Link> linkId, double time, Id<Person> personId, Id<Vehicle> vehicleId) {
			if (this.customScheme != null) {
				return this.customScheme.getLinkCostInfo(linkId, time, personId, vehicleId);
			}
			LinkGroup linkGroup = this.linkGroupPerLink.get(linkId);
			CostRef costRef = linkGroup == null ? null : linkGroup.getCostRef(null);
			return costRef == null ? null : costRef.getCost(time);
		}

		@Override
		public Cost getTypicalLinkCostInfo(Id<Link> linkId, double time) {
			return this.customScheme != null ? this.customScheme.getTypicalLinkCostInfo(linkId, time) : getLinkCostInfo(linkId, time, null, null);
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
