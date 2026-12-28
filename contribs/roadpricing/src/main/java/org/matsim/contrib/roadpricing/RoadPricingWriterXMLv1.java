/* *********************************************************************** *
 * project: org.matsim.*
 * RoadPricingWriterXMLv1.java
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2007 by the members listed in the COPYING,        *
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

import static org.matsim.core.utils.io.XmlUtils.encodeAttributeValue;
import static org.matsim.core.utils.io.XmlUtils.encodeContent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.utils.io.MatsimXmlWriter;
import org.matsim.core.utils.misc.Time;

/**
 * Writes {@link RoadPricingSchemes} to a file according to <code>roadpricing_v1.dtd</code>.
 * <p>
 * This format only supports a single toll scheme without vehicle types. If there are costs for specific vehicle types, they are
 * ignored and only the default costs are written. Use {@link RoadPricingWriterXMLv2} to write all the data.
 *
 * @author mrieser
 */
public final class RoadPricingWriterXMLv1 extends MatsimXmlWriter {
	// needs to be public. kai, sep'14

	private static final Logger log = LogManager.getLogger(RoadPricingWriterXMLv1.class);

	private final RoadPricingSchemes schemes;

	public RoadPricingWriterXMLv1(final RoadPricingSchemes schemes) {
		this.schemes = schemes;
	}

	/**
	 * @throws IllegalStateException if there is not exactly one toll scheme. No file is written in this case.
	 */
	public void writeFile(final String filename) throws UncheckedIOException {
		TollScheme tollScheme = getTollScheme();
		openFile(filename);
		try {
			writeXmlHead();
			writeDoctype("roadpricing", DEFAULT_DTD_LOCATION + "roadpricing_v1.dtd");
			write(tollScheme);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		} finally {
			close();
		}
	}

	private TollScheme getTollScheme() {
		Map<String, TollScheme> tollSchemes = this.schemes.getTollSchemes();
		if (tollSchemes.size() != 1) {
			throw new IllegalStateException("The format roadpricing_v1 requires exactly one toll scheme, but there are " + tollSchemes.size()
				+ ": " + tollSchemes.keySet() + ". Please use the format roadpricing_v2 instead.");
		}
		TollScheme tollScheme = tollSchemes.values().iterator().next();
		if (tollScheme.hasVehicleTypeCosts()) {
			log.warn("The toll scheme \"{}\" has costs for specific vehicle types, which are not supported by the format roadpricing_v1."
				+ " Only the default costs are written.", tollScheme.getId());
		}
		return tollScheme;
	}

	private void write(TollScheme tollScheme) throws IOException {
		this.writer.write("<roadpricing type=\"" + encodeAttributeValue(tollScheme.getType())
			+ "\" name=\"" + encodeAttributeValue(tollScheme.getName()) + "\">\n");

		// description
		if (tollScheme.getDescription() != null) {
			this.writer.write("\t<description>" + encodeContent(tollScheme.getDescription()) + "</description>\n");
		}

		// links
		this.writer.write("\t<links>\n");
		for (Map.Entry<Id<Link>, List<Cost>> entry : tollScheme.getTypicalCostsForLink().entrySet()) {
			List<Cost> costs = entry.getValue();
			String link = "\t\t<link id=\"" + encodeAttributeValue(entry.getKey().toString()) + "\"";
			if (costs == null) {
				this.writer.write(link + "/>\n");
			} else if (!costs.isEmpty()) { // the general costs would apply to a link without costs, although it has no toll
				this.writer.write(link + ">\n");
				for (Cost cost : costs) {
					writeCost(cost, "\t\t\t");
				}
				this.writer.write("\t\t</link>\n");
			}
		}
		this.writer.write("\t</links>\n");

		// cost
		switch (tollScheme.getType()) {
			case RoadPricingScheme.TOLL_TYPE_DISTANCE -> this.writer.write("\t<!-- amount: [monetary unit] / [link length unit] -->\n");
			case RoadPricingScheme.TOLL_TYPE_AREA -> this.writer.write("\t<!-- amount: [monetary unit] / [simulation] -->\n");
			case RoadPricingScheme.TOLL_TYPE_CORDON, RoadPricingScheme.TOLL_TYPE_LINK ->
				this.writer.write("\t<!-- amount: [monetary unit] / [travelling across a tolled link] -->\n");
			default -> { /* unknown unit */ }
		}
		for (Cost cost : tollScheme.getTypicalCosts()) {
			writeCost(cost, "\t");
		}

		// finish
		this.writer.write("</roadpricing>");
	}

	private void writeCost(Cost cost, String indent) throws IOException {
		this.writer.write(indent + "<cost ");
		if (cost.startTime > Double.NEGATIVE_INFINITY) {
			this.writer.write("start_time=\"" + Time.writeTime(cost.startTime) + "\" ");
		}
		if (cost.endTime < Double.POSITIVE_INFINITY) {
			this.writer.write("end_time=\"" + Time.writeTime(cost.endTime) + "\" ");
		}
		this.writer.write("amount=\"" + cost.amount + "\" />\n");
	}

}
