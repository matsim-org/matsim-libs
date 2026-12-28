package org.matsim.contrib.roadpricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.vehicles.VehicleType;

public class RoadPricingSchemesTest {

	private static final Id<Link> LINK1 = Id.createLinkId("1");
	private static final Id<VehicleType> TRUCK = Id.create("truck", VehicleType.class);

	/** Creates a toll scheme "t" that uses the cost scheme "c" with an additional factor for trucks. */
	private static TollScheme addScheme(RoadPricingSchemes schemes, double amount) {
		CostScheme costScheme = schemes.createAndAddCostScheme("c");
		costScheme.createAndAddCost(0, 100, amount);
		TollScheme tollScheme = schemes.createAndAddTollScheme("t", "link");
		tollScheme.getAttributes().putAttribute("a", "b");
		LinkGroup linkGroup = tollScheme.createAndAddLinkGroup();
		linkGroup.addCostRef(null, costScheme, 1.0);
		linkGroup.addCostRef(TRUCK, costScheme, 3.0);
		linkGroup.addLink(LINK1);
		return tollScheme;
	}

	private static double getAmount(RoadPricingScheme scheme, String personId) {
		return scheme.getLinkCostInfo(LINK1, 10, Id.create(personId, Person.class), null).amount;
	}

	@Test
	void testAddCustomScheme_replacesWrappedScheme() {
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		TollScheme base = addScheme(schemes, 2.0);
		TollScheme result = schemes.addTollScheme(new RoadPricingSchemeUsingTollFactor(base,
			(personId, vehicleId, linkId, time) -> personId.toString().equals("p1") ? 5.0 : 0.0));

		assertSame(result, schemes.getTollSchemes().get("t"));
		assertEquals(1, schemes.getTollSchemes().size());
		assertEquals(Set.of("t-costs"), schemes.getCostSchemes().keySet()); // the unused one is gone
		assertEquals(10.0, getAmount(result, "p1"));
		assertEquals(0.0, getAmount(result, "p2"));
		assertEquals(2.0, result.getTypicalLinkCostInfo(LINK1, 10).amount);
		assertEquals(Set.of(LINK1), result.getTolledLinkIds());
		assertEquals(2.0, result.getLinkGroups().getFirst().getCostRef(null).getAmount(10));

		// copying it to another container must keep the custom costs
		assertEquals(10.0, getAmount(new RoadPricingSchemes().addTollScheme(result), "p1"));
	}

	@Test
	void testAddSchemeOfOtherContainer() {
		RoadPricingSchemes other = new RoadPricingSchemes();
		other.setDescription("desc");
		TollScheme original = addScheme(other, 2.0);

		RoadPricingSchemes schemes = new RoadPricingSchemes();
		CostScheme existing = schemes.createAndAddCostScheme("c");
		TollScheme copy = schemes.addTollScheme(original);

		assertNotSame(original, copy);
		assertSame(copy, schemes.addTollScheme(copy)); // already part of it
		assertEquals("desc", schemes.getDescription());
		assertEquals("b", copy.getAttributes().getAttribute("a"));
		assertSame(existing, schemes.getCostSchemes().get("c"));
		assertEquals(List.of("c", "c-2"), List.copyOf(schemes.getCostSchemes().keySet()));
		assertEquals(2.0, copy.getLinkGroups().getFirst().getCostRef(null).getAmount(10));
		assertEquals(6.0, copy.getLinkGroups().getFirst().getCostRef(TRUCK).getAmount(10));
		assertSame(original, other.getTollSchemes().get("t"));
	}

	/** The deprecated methods must work with the schemes container. */
	@Test
	@SuppressWarnings("deprecation")
	void testDeprecatedMethods() {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		RoadPricingScheme custom = new RoadPricingSchemeUsingTollFactor(addScheme(new RoadPricingSchemes(), 2.0),
			(personId, vehicleId, linkId, time) -> 5.0);
		RoadPricingUtils.addRoadPricingScheme(scenario, custom);

		assertNull(scenario.getScenarioElement(RoadPricingScheme.ELEMENT_NAME));
		assertEquals(Set.of("t"), RoadPricingUtils.addOrGetRoadPricingSchemes(scenario).getTollSchemes().keySet());
		assertEquals(10.0, getAmount(RoadPricingUtils.findRoadPricingScheme(scenario).orElseThrow(), "p1"));
	}
}
