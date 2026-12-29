/* *********************************************************************** *
 * project: org.matsim.*
 * RoadPricingIOTest.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2008 by the members listed in the COPYING,        *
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

package org.matsim.contrib.roadpricing;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.vehicles.VehicleType;
import org.matsim.core.utils.misc.CRCChecksum;
import org.matsim.testcases.MatsimTestUtils;

/**
 * Tests Parsers and Writers for RoadPricingSchemes.
 *
 * @author mrieser
 */
public class RoadPricingIOTest {

	@RegisterExtension
	private MatsimTestUtils utils = new MatsimTestUtils();


	/**
	 * Tests reader and writer to ensure that reading and writing does not modify the schemes.
	 */
	@Test
	void testWriteReadWrite() {
		final String origFile = utils.getClassInputDirectory() + "roadpricing1.xml";
		final String tmpFile1 = utils.getOutputDirectory() + "roadpricing1.xml";
		final String tmpFile2 = utils.getOutputDirectory() + "roadpricing2.xml";

		final Id<Link> id1 = Id.create(1, Link.class);
		final Id<Link> id2 = Id.create(2, Link.class);
		final Id<Link> id3 = Id.create(3, Link.class);

		// first, read the scheme from file
		RoadPricingSchemes schemes1 = new RoadPricingSchemes();
		new RoadPricingReaderXMLv1(schemes1).readFile(origFile);
		TollScheme scheme1 = RoadPricingUtils.getSingleTollScheme(schemes1);

		// compare it with what's expected
		assertEquals("distance-toll-1", scheme1.getName());
		assertEquals("distance toll for org.matsim.contrib.roadpricing.RoadPricingTestUtils.createNetwork1().", scheme1.getDescription());
		assertEquals(3, scheme1.getTolledLinkIds().size());
		assertTrue(scheme1.getTolledLinkIds().contains(id1));
		assertTrue(scheme1.getTolledLinkIds().contains(id2));
		assertTrue(scheme1.getTolledLinkIds().contains(id3));
		assertEquals(3, scheme1.getTypicalCosts().size());
		Iterator<RoadPricingSchemes.Cost> costIter = scheme1.getTypicalCosts().iterator();
		RoadPricingSchemes.Cost cost = costIter.next();
		assertEquals(6*3600.0, cost.startTime, MatsimTestUtils.EPSILON);
		assertEquals(10*3600.0, cost.endTime, MatsimTestUtils.EPSILON);
		assertEquals(0.00020, cost.amount, MatsimTestUtils.EPSILON);
		cost = costIter.next();
		assertEquals(10*3600.0, cost.startTime, MatsimTestUtils.EPSILON);
		assertEquals(15*3600.0, cost.endTime, MatsimTestUtils.EPSILON);
		assertEquals(0.00010, cost.amount, MatsimTestUtils.EPSILON);
		cost = costIter.next();
		assertEquals(15*3600.0, cost.startTime, MatsimTestUtils.EPSILON);
		assertEquals(19*3600.0, cost.endTime, MatsimTestUtils.EPSILON);
		assertEquals(0.00020, cost.amount, MatsimTestUtils.EPSILON);
		assertFalse(costIter.hasNext());
		assertTrue(scheme1.getTypicalCostsForLink().containsKey(id1));
		assertNull(scheme1.getTypicalCostsForLink().get(id1));
		assertTrue(scheme1.getTypicalCostsForLink().containsKey(id2));
		assertNull(scheme1.getTypicalCostsForLink().get(id2));
		assertTrue(scheme1.getTypicalCostsForLink().containsKey(id3));
		assertNotNull(scheme1.getTypicalCostsForLink().get(id3));

		// write the scheme to a file
		RoadPricingWriterXMLv1 writer1 = new RoadPricingWriterXMLv1(schemes1);
		writer1.writeFile(tmpFile1);
		assertTrue(new File(tmpFile1).length() > 0); // make sure the file is not empty

		/* we cannot yet compare the written file with the original file, as the
		 * original file may have be edited manually and may have other indentation
		 * than the written one. Thus, read this file again and write it again and
		 * compare them.
		 */
		RoadPricingSchemes schemes2 = new RoadPricingSchemes();
		RoadPricingReaderXMLv1 reader2 = new RoadPricingReaderXMLv1(schemes2);
		reader2.readFile(tmpFile1);

		// write the scheme to a file
		RoadPricingWriterXMLv1 writer2 = new RoadPricingWriterXMLv1(schemes2);
		writer2.writeFile(tmpFile2);

		// now compare the two files
		long cksum1 = CRCChecksum.getCRCFromFile(tmpFile1);
		long cksum2 = CRCChecksum.getCRCFromFile(tmpFile2);

		assertEquals(cksum1, cksum2);
	}

	/** Links with the same costs share a link group, and overlapping costs are resolved such that the first one is used. */
	@Test
	void testConversionToLinkGroups() throws IOException {
		RoadPricingSchemes schemes = read("""
			<roadpricing type="link" name="test">
				<links>
					<link id="1" />
					<link id="2"><cost start_time="06:00" end_time="10:00" amount="5" /></link>
					<link id="3"><cost start_time="06:00" end_time="10:00" amount="5" /></link>
					<link id="4"><cost amount="7" /></link>
				</links>
				<cost start_time="08:00" end_time="09:00" amount="2" />
				<cost start_time="07:00" end_time="10:00" amount="1" />
				<cost start_time="12:00" end_time="11:00" amount="9" />
			</roadpricing>
			""");

		assertNull(schemes.getDescription());
		TollScheme toll = schemes.getTollSchemes().get("test");
		assertEquals("link", toll.getType());
		assertEquals(List.of(Set.of(Id.createLinkId("1")), Set.of(Id.createLinkId("2"), Id.createLinkId("3")), Set.of(Id.createLinkId("4"))),
			toll.getLinkGroups().stream().map(LinkGroup::getLinkIds).toList());
		assertEquals(List.of(new Cost(7 * 3600, 8 * 3600, 1), new Cost(8 * 3600, 9 * 3600, 2), new Cost(9 * 3600, 10 * 3600, 1)), toll.getTypicalCosts());

		assertEquals(2, toll.getTypicalLinkCostInfo(Id.createLinkId("1"), 8.5 * 3600).amount);
		assertEquals(5, toll.getTypicalLinkCostInfo(Id.createLinkId("3"), 8.5 * 3600).amount);
		assertEquals(7, toll.getTypicalLinkCostInfo(Id.createLinkId("4"), 0).amount);
		assertNull(toll.getTypicalLinkCostInfo(Id.createLinkId("1"), 11.5 * 3600));
		assertNull(toll.getTypicalLinkCostInfo(Id.createLinkId("5"), 8.5 * 3600));
	}

	/** Files are read with the reader matching the doctype. */
	@Test
	void testVersionIndependentReader() {
		String originalSetting = System.getProperty("matsim.preferLocalDtds");
		System.setProperty("matsim.preferLocalDtds", "true"); // needed until roadpricing_v2.dtd is published
		try {
			RoadPricingSchemes v1 = new RoadPricingSchemes();
			new MatsimRoadPricingReader(v1).readFile(this.utils.getClassInputDirectory() + "roadpricing1.xml");
			assertEquals(Set.of("distance-toll-1"), v1.getTollSchemes().keySet());

			// convert it to v2
			String filename = this.utils.getOutputDirectory() + "v2.xml";
			new RoadPricingWriterXMLv2(v1).writeFile(filename);
			RoadPricingSchemes v2 = new RoadPricingSchemes();
			new MatsimRoadPricingReader(v2).readFile(filename);
			TollScheme expected = v1.getTollSchemes().get("distance-toll-1");
			TollScheme actual = v2.getTollSchemes().get("distance-toll-1");
			assertEquals(v1.getDescription(), v2.getDescription());
			assertEquals(expected.getTypicalCosts(), actual.getTypicalCosts());
			assertEquals(expected.getTypicalCostsForLink(), actual.getTypicalCostsForLink());
		} finally {
			if (originalSetting == null) {
				System.clearProperty("matsim.preferLocalDtds");
			} else {
				System.setProperty("matsim.preferLocalDtds", originalSetting);
			}
		}
	}

	@Test
	void testWriterRequiresSingleTollScheme() {
		String filename = this.utils.getOutputDirectory() + "toll.xml";
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		assertThrows(IllegalStateException.class, () -> new RoadPricingWriterXMLv1(schemes).writeFile(filename));
		schemes.createAndAddTollScheme("a", "link");
		schemes.createAndAddTollScheme("b", "link");
		assertThrows(IllegalStateException.class, () -> new RoadPricingWriterXMLv1(schemes).writeFile(filename));
		assertFalse(new File(filename).exists());
	}

	/** Only the default costs are written, and links without default costs must not get the general costs. */
	@Test
	void testWriterIgnoresVehicleTypes() {
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		schemes.setDescription("a < b");
		CostScheme costs = schemes.createAndAddCostScheme("c");
		costs.createAndAddCost(3600, 7200, 3.0);
		TollScheme toll = schemes.createAndAddTollScheme("x & y", "link");
		Id<VehicleType> truck = Id.create("truck", VehicleType.class);
		addLinkGroup(toll, "1", costs, 1.0).addCostRef(truck, costs, 10.0);
		addLinkGroup(toll, "2", costs, 2.0);
		LinkGroup onlyTrucks = toll.createAndAddLinkGroup();
		onlyTrucks.addCostRef(truck, costs, 10.0);
		onlyTrucks.addLink(Id.createLinkId("3"));

		String filename = this.utils.getOutputDirectory() + "toll.xml";
		new RoadPricingWriterXMLv1(schemes).writeFile(filename);

		RoadPricingSchemes result = new RoadPricingSchemes();
		new MatsimRoadPricingReader(result).readFile(filename);
		assertEquals("a < b", result.getDescription());
		TollScheme resultToll = result.getTollSchemes().get("x & y");
		assertEquals(Set.of(Id.createLinkId("1"), Id.createLinkId("2")), resultToll.getTolledLinkIds());
		assertEquals(new Cost(3600, 7200, 3.0), resultToll.getTypicalLinkCostInfo(Id.createLinkId("1"), 3600));
		assertEquals(new Cost(3600, 7200, 6.0), resultToll.getTypicalLinkCostInfo(Id.createLinkId("2"), 3600));
		assertFalse(resultToll.hasVehicleTypeCosts());
	}

	private static LinkGroup addLinkGroup(TollScheme toll, String linkId, CostScheme costs, double factor) {
		LinkGroup linkGroup = toll.createAndAddLinkGroup();
		linkGroup.addCostRef(null, costs, factor);
		linkGroup.addLink(Id.createLinkId(linkId));
		return linkGroup;
	}

	private RoadPricingSchemes read(String content) throws IOException {
		Path file = Path.of(this.utils.getOutputDirectory(), "input.xml");
		Files.writeString(file, "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
			+ "<!DOCTYPE roadpricing SYSTEM \"http://www.matsim.org/files/dtd/roadpricing_v1.dtd\">\n" + content);
		RoadPricingSchemes schemes = new RoadPricingSchemes();
		new MatsimRoadPricingReader(schemes).readFile(file.toString());
		return schemes;
	}
}
