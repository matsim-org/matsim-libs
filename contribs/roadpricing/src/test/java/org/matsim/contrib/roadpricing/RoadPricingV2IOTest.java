package org.matsim.contrib.roadpricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostRef;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.VehicleType;

public class RoadPricingV2IOTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	private static final String PREFER_LOCAL_DTDS = "matsim.preferLocalDtds";
	private static String originalPreferLocalDtds;

	@BeforeAll
	static void useLocalDtd() {
		// test against the DTD in the repository, independent of what is published on the website
		originalPreferLocalDtds = System.getProperty(PREFER_LOCAL_DTDS);
		System.setProperty(PREFER_LOCAL_DTDS, "true");
	}

	@AfterAll
	static void restoreDtdSetting() {
		if (originalPreferLocalDtds == null) {
			System.clearProperty(PREFER_LOCAL_DTDS);
		} else {
			System.setProperty(PREFER_LOCAL_DTDS, originalPreferLocalDtds);
		}
	}

	private static String exampleXml() {
		return """
			<?xml version="1.0" encoding="UTF-8"?>
			<!DOCTYPE roadpricing SYSTEM "http://www.matsim.org/files/dtd/roadpricing_v2.dtd">

			<roadpricing>
				<attributes>
					<attribute name="source" class="java.lang.String">some value</attribute>
				</attributes>
				<description>multiple road-pricing schemes</description>

				<costScheme id="toll-city-A-car">
					<cost startTime="00:00:00" endTime="05:30:00" amount="1.0" />
					<cost startTime="05:30:00" endTime="09:00:00" amount="3.0" />
					<cost startTime="09:00:00" endTime="15:30:00" amount="2.0" />
					<cost startTime="15:30:00" endTime="19:00:00" amount="3.0" />
					<cost startTime="19:00:00" endTime="30:00:00" amount="1.0" />
				</costScheme>

				<costScheme id="toll-city-A-freight">
					<cost startTime="00:00:00" endTime="05:30:00" amount="3.0" />
					<cost startTime="05:30:00" endTime="19:00:00" amount="5.0" />
					<cost startTime="19:00:00" endTime="30:00:00" amount="3.0" />
				</costScheme>

				<costScheme id="toll-city-B">
					<attributes>
						<attribute name="foo" class="java.lang.String">bar</attribute>
					</attributes>
					<cost startTime="00:00:00" endTime="05:30:00" amount="0.0" />
					<cost startTime="05:30:00" endTime="21:00:00" amount="0.002" />
					<cost startTime="21:00:00" endTime="30:00:00" amount="0.0" />
				</costScheme>

				<costScheme id="tunnel-toll-car">
					<cost startTime="00:00:00" endTime="30:00:00" amount="3.5" />
				</costScheme>

				<costScheme id="tunnel-toll-freight">
					<cost startTime="00:00:00" endTime="30:00:00" amount="7.5" />
				</costScheme>

				<costScheme id="cordon-toll">
					<cost startTime="00:00:00" endTime="30:00:00" amount="2.5" />
				</costScheme>

				<tollScheme id="city-A" type="area">
					<attributes>
						<attribute name="geometry" class="java.lang.String">{ "type": "Polygon", "coordinates": [ [ [4.8593002,44.9324964], [4.8806758,44.9068725], [4.9242686,44.9239166], [4.9044078,44.9514389], [4.8593002,44.9324964]] ] }</attribute>
					</attributes>
					<linkGroup>
						<costs>
							<costRef vehType="car" costScheme="toll-city-A-car" />
							<costRef vehType="freight" costScheme="toll-city-A-freight" />
						</costs>
						<links>
							<link id="123-234" />
							<link id="2345" />
							<link id="98-765" />
						</links>
					</linkGroup>
				</tollScheme>

				<tollScheme id="city-B" type="distance">
					<linkGroup>
						<costs>
							<costRef costScheme="toll-city-B" />
						</costs>
						<links>
							<link id="abc-def" />
							<link id="bcde" />
							<link id="fe-dcb" />
						</links>
					</linkGroup>
				</tollScheme>

				<tollScheme id="tunnel-1-through-alps" type="link">
					<linkGroup>
						<costs>
							<costRef vehType="car" costScheme="tunnel-toll-car" />
							<costRef vehType="freight" costScheme="tunnel-toll-freight" />
						</costs>
						<links>
							<link id="link-north-south-1" />
							<link id="link-south-north-1" />
						</links>
					</linkGroup>
				</tollScheme>

				<tollScheme id="tunnel-2-through-alps" type="link">
					<attributes>
						<attribute name="desc" class="java.lang.String">same cost for every type of vehicle</attribute>
					</attributes>
					<linkGroup>
						<costs>
							<costRef costScheme="tunnel-toll-car" />
						</costs>
						<links>
							<link id="link-north-south-2" />
							<link id="link-south-north-2" />
						</links>
					</linkGroup>
				</tollScheme>

				<tollScheme id="city-cordon" type="link">
					<attributes>
						<attribute name="geometry" class="java.lang.String">{ "type": "Polygon", "coordinates": [ [ [9.0327353,48.5256478], [9.0323385,48.5152807], [9.0451246,48.5089718], [9.072328,48.5128566], [9.0750174,48.5223189],[9.0327353,48.5256478] ] ] }</attribute>
					</attributes>
					<linkGroup>
						<costs>
							<costRef costScheme="cordon-toll" />
							<costRef vehType="freight" costScheme="cordon-toll" factor="2.0" />
							<costRef vehType="bus" costScheme="cordon-toll" factor="0.0" />
						</costs>
						<links>
							<link id="inbound-link-1" />
							<link id="inbound-link-2" />
							<link id="inbound-link-3" />
							<link id="inbound-link-4" />
							<link id="inbound-link-5" />
						</links>
					</linkGroup>
					<linkGroup>
						<costs>
							<costRef costScheme="cordon-toll" factor="0.5" />
							<costRef vehType="bus" costScheme="cordon-toll" factor="0.0" />
						</costs>
						<links>
							<link id="bypass-link-1" />
							<link id="bypass-link-2" />
						</links>
					</linkGroup>
				</tollScheme>

			</roadpricing>
			""";
	}

	@Test
	public void testReadV2() {
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		read(new RoadPricingReaderXMLv2(schemes), exampleXml());
		assertExample(schemes);
	}

	@Test
	void testWriteReadWrite() throws IOException {
		RoadPricingSchemes original = new RoadPricingSchemes();
		read(new RoadPricingReaderXMLv2(original), exampleXml());

		String file1 = this.utils.getOutputDirectory() + "roadpricing1.xml";
		new RoadPricingWriterXMLv2(original).writeFile(file1);
		RoadPricingSchemes copy = new RoadPricingSchemes();
		new RoadPricingReaderXMLv2(copy).readFile(file1);
		assertExample(copy);

		String file2 = this.utils.getOutputDirectory() + "roadpricing2.xml";
		new RoadPricingWriterXMLv2(copy).writeFile(file2);
		assertEquals(Files.readString(Path.of(file1)), Files.readString(Path.of(file2)));
	}

	@Test
	void testWriteSpecialValues() {
		String special = "a \"b\" <c> & d";
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		schemes.setDescription(special);
		CostScheme costScheme = schemes.createAndAddCostScheme(special);
		costScheme.createAndAddCost(Double.NEGATIVE_INFINITY, 0.0, 1.0);
		costScheme.createAndAddCost(0.0, 100.25, 0.1 + 0.2);
		costScheme.createAndAddCost(100.25, 100 * 3600, 1e-9);
		costScheme.createAndAddCost(100 * 3600, Double.POSITIVE_INFINITY, -1.0);
		TollScheme tollScheme = schemes.createAndAddTollScheme(special, "link");
		tollScheme.getAttributes().putAttribute("number", 42);
		LinkGroup linkGroup = tollScheme.createAndAddLinkGroup();
		linkGroup.addCostRef(Id.create(special, VehicleType.class), costScheme, 1.0 / 3.0);
		linkGroup.addLink(Id.createLinkId(special));
		tollScheme.createAndAddLinkGroup(); // without any costs or links

		String file = this.utils.getOutputDirectory() + "roadpricing.xml";
		new RoadPricingWriterXMLv2(schemes).writeFile(file);
		RoadPricingSchemes copy = new RoadPricingSchemes();
		new RoadPricingReaderXMLv2(copy).readFile(file);

		assertEquals(special, copy.getDescription());
		assertEquals(costScheme.getCosts(), copy.getCostSchemes().get(special).getCosts());
		TollScheme tollSchemeCopy = copy.getTollSchemes().get(special);
		assertEquals(42, tollSchemeCopy.getAttributes().getAttribute("number"));
		assertEquals(2, tollSchemeCopy.getLinkGroups().size());
		LinkGroup linkGroupCopy = tollSchemeCopy.getLinkGroups().get(0);
		assertEquals(1, linkGroupCopy.getCostRefs().size());
		assertCostRef(linkGroupCopy.getCostRefs().get(0), special, special, 1.0 / 3.0);
		assertEquals(linkIds(special), linkGroupCopy.getLinkIds());
		assertTrue(tollSchemeCopy.getLinkGroups().get(1).getCostRefs().isEmpty());
		assertTrue(tollSchemeCopy.getLinkGroups().get(1).getLinkIds().isEmpty());
	}

	@Test
	void testWriteEmptySchemes() {
		String file = this.utils.getOutputDirectory() + "roadpricing.xml";
		new RoadPricingWriterXMLv2(new RoadPricingSchemes()).writeFile(file);
		RoadPricingSchemes copy = new RoadPricingSchemes();
		new RoadPricingReaderXMLv2(copy).readFile(file);
		assertNull(copy.getDescription());
		assertTrue(copy.getCostSchemes().isEmpty());
		assertTrue(copy.getTollSchemes().isEmpty());
	}

	@Test
	void testWriteInvalidSchemes() {
		String file = this.utils.getOutputDirectory() + "roadpricing.xml";

		RoadPricingSchemes schemes = new RoadPricingSchemes();
		TollScheme tollScheme = schemes.createAndAddTollScheme("t", "link");
		// no link group
		assertThrows(IllegalStateException.class, () -> new RoadPricingWriterXMLv2(schemes).writeFile(file));

		// cost scheme that belongs to other schemes
		CostScheme otherCostScheme = new RoadPricingSchemes().createAndAddCostScheme("c");
		tollScheme.createAndAddLinkGroup().addCostRef(null, otherCostScheme, 1.0);
		assertThrows(IllegalStateException.class, () -> new RoadPricingWriterXMLv2(schemes).writeFile(file));

		assertFalse(Files.exists(Path.of(file)));
	}

	/** Checks that the schemes match {@link #exampleXml()}. */
	private static void assertExample(RoadPricingSchemes schemes) {
		assertEquals("some value", schemes.getAttributes().getAttribute("source"));
		assertEquals("multiple road-pricing schemes", schemes.getDescription());

		// cost schemes
		assertEquals(
			List.of("toll-city-A-car", "toll-city-A-freight", "toll-city-B", "tunnel-toll-car", "tunnel-toll-freight", "cordon-toll"),
			List.copyOf(schemes.getCostSchemes().keySet()));
		assertEquals(5, schemes.getCostSchemes().get("toll-city-A-car").getCosts().size());
		assertEquals(new Cost(5.5 * 3600, 9 * 3600, 3.0), schemes.getCostSchemes().get("toll-city-A-car").getCosts().get(1));
		assertEquals("bar", schemes.getCostSchemes().get("toll-city-B").getAttributes().getAttribute("foo"));

		// toll schemes
		assertEquals(
			List.of("city-A", "city-B", "tunnel-1-through-alps", "tunnel-2-through-alps", "city-cordon"),
			List.copyOf(schemes.getTollSchemes().keySet()));
		TollScheme cityA = schemes.getTollSchemes().get("city-A");
		assertEquals("area", cityA.getType());
		assertTrue(((String) cityA.getAttributes().getAttribute("geometry")).contains("Polygon"));
		assertEquals(linkIds("123-234", "2345", "98-765"), cityA.getTolledLinkIds());
		assertEquals("distance", schemes.getTollSchemes().get("city-B").getType());
		assertEquals("same cost for every type of vehicle",
			schemes.getTollSchemes().get("tunnel-2-through-alps").getAttributes().getAttribute("desc"));

		// link groups and factors
		TollScheme cordon = schemes.getTollSchemes().get("city-cordon");
		assertEquals("link", cordon.getType());
		assertEquals(7, cordon.getTolledLinkIds().size());
		assertEquals(2, cordon.getLinkGroups().size());
		LinkGroup inbound = cordon.getLinkGroups().get(0);
		assertEquals(5, inbound.getLinkIds().size());
		assertEquals(3, inbound.getCostRefs().size());
		assertCostRef(inbound.getCostRefs().get(0), null, "cordon-toll", 1.0);
		assertCostRef(inbound.getCostRefs().get(1), "freight", "cordon-toll", 2.0);
		assertCostRef(inbound.getCostRefs().get(2), "bus", "cordon-toll", 0.0);
		LinkGroup bypass = cordon.getLinkGroups().get(1);
		assertEquals(linkIds("bypass-link-1", "bypass-link-2"), bypass.getLinkIds());
		assertEquals(2, bypass.getCostRefs().size());
		assertCostRef(bypass.getCostRefs().get(0), null, "cordon-toll", 0.5);
	}

	@Test
	void testUndefinedTimes() {
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		read(new RoadPricingReaderXMLv2(schemes), xml("<cost amount=\"1.0\" />", "link", "", "<link id=\"1\" />"));
		assertEquals(List.of(new Cost(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 1.0)), schemes.getCostSchemes().get("c").getCosts());
	}

	@Test
	void testCustomTollType() {
		String xml = xml("", "experimental", "", "");
		assertInvalid("\"experimental\"", xml);

		RoadPricingSchemes schemes = new RoadPricingSchemes();
		read(new RoadPricingReaderXMLv2(schemes) {
			@Override
			protected void checkTollType(String tollSchemeId, String type) {
				// allow everything
			}
		}, xml);
		assertEquals("experimental", schemes.getTollSchemes().get("t").getType());
	}

	@Test
	void testInvalidCosts() {
		assertInvalid("overlap", xml("""
			<cost startTime="06:00" endTime="10:00" amount="1" /><cost startTime="09:00" endTime="12:00" amount="2" />""", "link", "", ""));
		assertInvalid("before the end time", xml("<cost startTime=\"10:00\" endTime=\"06:00\" amount=\"1\" />", "link", "", ""));
		assertInvalid("amount \"abc\"", xml("<cost amount=\"abc\" />", "link", "", ""));
	}

	@Test
	void testInvalidCostRefs() {
		assertInvalid("\"unknown\"", xml("", "link", "<costRef costScheme=\"unknown\" />", ""));
		assertInvalid("factor \"abc\"", xml("", "link", "<costRef costScheme=\"c\" factor=\"abc\" />", ""));
		assertInvalid("factor \"NaN\"", xml("", "link", "<costRef costScheme=\"c\" factor=\"NaN\" />", ""));
		assertInvalid("default costs", xml("", "link", "<costRef costScheme=\"c\" /><costRef costScheme=\"c\" />", ""));
		assertInvalid("vehType \"car\"", xml("", "link", """
			<costRef vehType="car" costScheme="c" /><costRef vehType="car" costScheme="c" />""", ""));
	}

	@Test
	void testDuplicates() {
		// the same link in two link groups of the same toll scheme
		assertInvalid("Link \"1\"", xml("", "link", "", """
			<link id="1" /></links></linkGroup><linkGroup><costs /><links><link id="1" />"""));
		assertInvalid("costScheme with id \"c\"", xml("</costScheme><costScheme id=\"c\">", "link", "", ""));
		assertInvalid("tollScheme with id \"t\"", xml("", "link", "", """
			</links></linkGroup></tollScheme><tollScheme id="t" type="link"><linkGroup><costs /><links>"""));
	}

	/** Creates a file with a cost scheme "c" and a toll scheme "t" with one link group. */
	private static String xml(String costs, String type, String costRefs, String links) {
		return """
			<?xml version="1.0" encoding="UTF-8"?>
			<!DOCTYPE roadpricing SYSTEM "http://www.matsim.org/files/dtd/roadpricing_v2.dtd">
			<roadpricing>
				<costScheme id="c">%s</costScheme>
				<tollScheme id="t" type="%s"><linkGroup><costs>%s</costs><links>%s</links></linkGroup></tollScheme>
			</roadpricing>
			""".formatted(costs, type, costRefs, links);
	}

	private static void read(RoadPricingReaderXMLv2 reader, String xml) {
		reader.readStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
	}

	private static void assertInvalid(String expectedMessagePart, String xml) {
		UncheckedIOException e = assertThrows(UncheckedIOException.class,
			() -> read(new RoadPricingReaderXMLv2(new RoadPricingSchemes()), xml));
		// the XML parser wraps exceptions from the reader; make sure it is not just a DTD validation error
		Throwable cause = e;
		while (cause != null && !(cause instanceof IllegalArgumentException)) {
			cause = cause.getCause();
		}
		assertNotNull(cause, "Expected an IllegalArgumentException as cause, but got: " + e);
		assertTrue(cause.getMessage().contains(expectedMessagePart), cause.getMessage());
	}

	private static void assertCostRef(CostRef costRef, String vehicleType, String costSchemeId, double factor) {
		if (vehicleType == null) {
			assertNull(costRef.vehicleTypeId());
		} else {
			assertEquals(Id.create(vehicleType, VehicleType.class), costRef.vehicleTypeId());
		}
		assertEquals(costSchemeId, costRef.costScheme().getId());
		assertEquals(factor, costRef.factor(), MatsimTestUtils.EPSILON);
	}

	private static Set<Id<Link>> linkIds(String... ids) {
		return Set.copyOf(List.of(ids).stream().map(Id::createLinkId).toList());
	}
}
