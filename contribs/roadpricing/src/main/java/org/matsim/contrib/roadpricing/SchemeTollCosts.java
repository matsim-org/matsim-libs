package org.matsim.contrib.roadpricing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostRef;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.vehicles.Vehicle;

/**
 * The default {@link TollCosts}, which uses the tolls of {@link RoadPricingSchemes}, depending on the type of the vehicle.
 * Toll schemes and links that are added to the schemes later are not considered.
 */
public final class SchemeTollCosts implements TollCosts {

	private static final Logger log = LogManager.getLogger(SchemeTollCosts.class);

	private record LinkGroupOfScheme(TollScheme tollScheme, LinkGroup linkGroup) {
	}

	private final Map<Id<Link>, List<LinkGroupOfScheme>> linkGroupsPerLink = new HashMap<>();
	private boolean warnedAboutMissingVehicle = false;

	/** @throws IllegalArgumentException if the type of a toll scheme is not supported */
	public SchemeTollCosts(RoadPricingSchemes schemes) {
		this(schemes.getTollSchemes().values());
	}

	SchemeTollCosts(Collection<TollScheme> tollSchemes) {
		for (TollScheme tollScheme : tollSchemes) {
			checkType(tollScheme);
			for (LinkGroup linkGroup : tollScheme.getLinkGroups()) {
				LinkGroupOfScheme linkGroupOfScheme = new LinkGroupOfScheme(tollScheme, linkGroup);
				for (Id<Link> linkId : linkGroup.getLinkIds()) {
					this.linkGroupsPerLink.computeIfAbsent(linkId, k -> new ArrayList<>(1)).add(linkGroupOfScheme);
				}
			}
		}
	}

	@Override
	public List<Toll> getTolls(Link link, double time, Person driver, Vehicle vehicle) {
		List<LinkGroupOfScheme> linkGroups = this.linkGroupsPerLink.get(link.getId());
		if (linkGroups == null) {
			return List.of();
		}
		List<Toll> tolls = new ArrayList<>(linkGroups.size());
		for (LinkGroupOfScheme entry : linkGroups) {
			if (vehicle == null && entry.linkGroup.hasVehicleTypeCosts()) {
				warnAboutMissingVehicle(entry.tollScheme);
			}
			CostRef costRef = entry.linkGroup.getCostRef(vehicle == null ? null : vehicle.getType().getId());
			double amount = costRef == null ? 0.0 : costRef.getAmount(time);
			if (amount != 0.0) {
				tolls.add(createToll(entry.tollScheme, amount, link));
			}
		}
		return tolls;
	}

	/** Interprets the amount of a scheme according to its type. */
	static Toll createToll(RoadPricingScheme scheme, double amount, Link link) {
		return switch (scheme.getType()) {
			case RoadPricingScheme.TOLL_TYPE_DISTANCE -> new Toll(scheme.getName(), amount * link.getLength(), false);
			case RoadPricingScheme.TOLL_TYPE_AREA -> new Toll(scheme.getName(), amount, true);
			default -> new Toll(scheme.getName(), amount, false);
		};
	}

	/** @throws IllegalArgumentException if the type of the scheme is not supported */
	static void checkType(RoadPricingScheme scheme) {
		switch (scheme.getType()) {
			case RoadPricingScheme.TOLL_TYPE_DISTANCE, RoadPricingScheme.TOLL_TYPE_LINK, RoadPricingScheme.TOLL_TYPE_AREA -> { /* supported */ }
			case RoadPricingScheme.TOLL_TYPE_CORDON -> throw new IllegalArgumentException("The type \"cordon\" of tollScheme \"" + scheme.getName()
				+ "\" is not supported. Please use the type \"link\" instead, with the links that traverse the cordon.");
			default -> throw new IllegalArgumentException("The type \"" + scheme.getType() + "\" of tollScheme \"" + scheme.getName() + "\" is not supported.");
		}
	}

	private void warnAboutMissingVehicle(TollScheme tollScheme) {
		if (!this.warnedAboutMissingVehicle) {
			this.warnedAboutMissingVehicle = true;
			log.warn("The vehicle is unknown, although the toll of tollScheme \"{}\" depends on the vehicle type. "
				+ "Using the default costs where available, otherwise no toll is considered. "
				+ "This message is only shown once, other toll schemes might be affected as well.", tollScheme.getId());
		}
	}

}
