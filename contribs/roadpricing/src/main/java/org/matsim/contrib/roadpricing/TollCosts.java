package org.matsim.contrib.roadpricing;

import java.util.List;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.vehicles.Vehicle;

/**
 * Determines which tolls have to be paid on a link. It is used for the payment as well as for the routing, including the
 * tour planning of freight carriers.
 * <p>
 * By default, the tolls of the {@link RoadPricingSchemes} in the scenario are used, see {@link SchemeTollCosts}. Use
 * {@link RoadPricingUtils#setTollCosts} to replace them with a custom implementation, which can also be based on the default one:
 * <pre>{@code
 * // the schemes have to be in the scenario before getting the default toll costs
 * RoadPricingUtils.loadRoadPricingSchemesAccordingToRoadPricingConfig(scenario);
 * TollCosts base = RoadPricingUtils.getTollCosts(scenario);
 * RoadPricingUtils.setTollCosts(scenario, (link, time, driver, vehicle) ->
 *     isExempt(vehicle) ? List.of() : base.getTolls(link, time, driver, vehicle));
 * }</pre>
 * Implementations must be stateless and thread-safe. In particular, they must not consider if a toll has already been paid.
 *
 * @see RoadPricingSchemeWithTollAvoidance RoadPricingSchemeWithTollAvoidance as an example
 */
@FunctionalInterface
public interface TollCosts {

	/**
	 * @param time the time the vehicle enters the link
	 * @param driver may be <code>null</code> if unknown, e.g. for drivers that are not part of the population
	 * @param vehicle may be <code>null</code> if unknown, e.g. in the routing, or not be part of the scenario, e.g. in the tour planning
	 * @return the tolls for the link, or an empty list if there are none
	 */
	List<Toll> getTolls(Link link, double time, Person driver, Vehicle vehicle);

	/**
	 * @param tollSchemeId identifies the toll in events and statistics
	 * @param amount the amount to be paid for the whole link, must not be negative
	 * @param oncePerVehicle whether each vehicle has to pay only once per simulation for all links with this <code>tollSchemeId</code>
	 */
	record Toll(String tollSchemeId, double amount, boolean oncePerVehicle) {

		public Toll multipliedBy(double factor) {
			return new Toll(this.tollSchemeId, this.amount * factor, this.oncePerVehicle);
		}
	}
}
