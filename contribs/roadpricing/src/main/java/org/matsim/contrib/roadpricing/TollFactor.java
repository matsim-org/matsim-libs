package org.matsim.contrib.roadpricing;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.vehicles.Vehicle;

/**
 * Interface to let base toll amounts be in/deflated by a certain factor. This
 * may be based on the individual, vehicle, specific link, or the time of day,
 * or combinations thereof.
 *
 * @author nagel, jwjoubert
 * @deprecated since 2026.12, implement {@link TollCosts} instead, which can use {@link TollCosts.Toll#multipliedBy(double)}.
 */
@Deprecated(since = "2026.12")
public interface TollFactor {

	double getTollFactor(Id<Person> personId, Id<Vehicle> vehicleId, Id<Link> linkId, double time);

}