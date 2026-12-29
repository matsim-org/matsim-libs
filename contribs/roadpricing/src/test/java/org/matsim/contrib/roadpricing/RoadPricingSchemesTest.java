package org.matsim.contrib.roadpricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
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

	/** The deprecated methods must work with the schemes container. */
	@Test
	@SuppressWarnings("deprecation")
	void testDeprecatedMethods() {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		RoadPricingScheme custom = new RoadPricingSchemeUsingTollFactor(addScheme(new RoadPricingSchemes(), 2.0),
			(personId, vehicleId, linkId, time) -> 5.0);
		RoadPricingUtils.addRoadPricingScheme(scenario, custom);

		assertNull(scenario.getScenarioElement(RoadPricingScheme.ELEMENT_NAME));
		assertSame(custom, RoadPricingUtils.getRoadPricingScheme(scenario));
		assertSame(custom, RoadPricingUtils.findRoadPricingScheme(scenario).orElseThrow());
		Link link = NetworkUtils.createLink(LINK1, null, null, null, 100, 1, 1, 1);
		assertEquals(List.of(new TollCosts.Toll("t", 10.0, false)), RoadPricingUtils.getTollCosts(scenario).getTolls(link, 10, null, null));
	}
}
