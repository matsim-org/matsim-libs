/* *********************************************************************** *
 * project: org.matsim.*
 * RoadPricingReaderXMLv1.java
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Stack;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.utils.io.MatsimXmlParser;
import org.matsim.core.utils.misc.Time;
import org.xml.sax.Attributes;

/**
 * Reads XML files according to <code>roadpricing_v1.dtd</code> and converts them to {@link RoadPricingSchemes} with a single toll scheme:
 * <ul>
 *   <li>The name of the scheme is used as the id of the toll scheme.</li>
 *   <li>The first link group contains the general costs and all links without their own costs.</li>
 *   <li>Links with their own costs are part of additional link groups, one for each distinct list of costs.</li>
 * </ul>
 * Use {@link MatsimRoadPricingReader} to read files independent of their version.
 *
 * @author mrieser
 */
public final class RoadPricingReaderXMLv1 extends MatsimXmlParser  {
	// currently needs to be public. kai, sep'14

	private static final Logger log = LogManager.getLogger(RoadPricingReaderXMLv1.class);

	private final static String TAG_ROADPRICING = "roadpricing";
	private final static String TAG_DESCRIPTION = "description";
	private final static String TAG_LINK = "link";
	private final static String TAG_COST = "cost";

	private final static String ATTR_NAME = "name";
	private final static String ATTR_TYPE = "type";
	private final static String ATTR_ID = "id";
	private final static String ATTR_START_TIME = "start_time";
	private final static String ATTR_END_TIME = "end_time";
	private final static String ATTR_AMOUNT = "amount";

	private final RoadPricingSchemes schemes;

	private String name = null;
	private String type = null;
	private final List<Cost> generalCosts = new ArrayList<>();
	/** The value is <code>null</code> for links without their own costs. */
	private final Map<Id<Link>, List<Cost>> linkCosts = new LinkedHashMap<>();

	private Id<Link> currentLinkId = null;
	private boolean hasLinkCosts = false;

	/**
	 * @deprecated use {@link MatsimRoadPricingReader} instead which supports multiple versions
	 */
	@Deprecated (since = "2026.12")
	public RoadPricingReaderXMLv1(RoadPricingSchemes schemes) {
		super(ValidationType.DTD_ONLY);
		this.schemes = schemes;
	}

	@Override
	public void startTag(final String name, final Attributes atts, final Stack<String> context) {
		if (TAG_ROADPRICING.equals(name)) {
			this.name = atts.getValue(ATTR_NAME);
			this.type = atts.getValue(ATTR_TYPE);
			this.generalCosts.clear();
			this.linkCosts.clear();
		} else if (TAG_LINK.equals(name)) {
			this.currentLinkId = Id.create(atts.getValue(ATTR_ID), Link.class);
		} else if (TAG_COST.equals(name)) {
			// an undefined toll start time == -Inf
			double startTime = Time.parseOptionalTime(atts.getValue(ATTR_START_TIME)).orElse(Double.NEGATIVE_INFINITY);
			// an undefined toll end time == +Inf
			double endTime = Time.parseOptionalTime(atts.getValue(ATTR_END_TIME)).orElse(Double.POSITIVE_INFINITY);
			double amount = Double.parseDouble(atts.getValue(ATTR_AMOUNT));
			Cost cost = new Cost(startTime, endTime, amount);
			if (this.currentLinkId == null) {
				this.generalCosts.add(cost);
			} else {
				this.linkCosts.computeIfAbsent(this.currentLinkId, k -> new ArrayList<>()).add(cost);
				this.hasLinkCosts = true;
			}
		}
	}

	@Override
	public void endTag(final String name, final String content, final Stack<String> context) {
		if (TAG_DESCRIPTION.equals(name)) {
			this.schemes.setDescription(content);
		} else if (TAG_LINK.equals(name)) {
			if (!this.hasLinkCosts) {
				this.linkCosts.put(this.currentLinkId, null);
			}
			this.currentLinkId = null;
			this.hasLinkCosts = false;
		} else if (TAG_ROADPRICING.equals(name)) {
			TollScheme tollScheme = this.schemes.createAndAddTollScheme(this.name, this.type);
			addLinkGroups(this.schemes, tollScheme, this.generalCosts, this.linkCosts);
		}
	}

	/**
	 * Adds the link groups for the costs in the structure used by <code>roadpricing_v1.dtd</code>.
	 *
	 * @param generalCosts the costs for all links without their own costs
	 * @param linkCosts all tolled links with their costs, or <code>null</code> as value if the general costs apply
	 */
	static void addLinkGroups(RoadPricingSchemes schemes, TollScheme tollScheme, Iterable<Cost> generalCosts, Map<Id<Link>, List<Cost>> linkCosts) {
		String costSchemeId = tollScheme.getId() + "-costs";
		LinkGroup generalGroup = tollScheme.createAndAddLinkGroup();
		CostScheme generalCostScheme = schemes.createAndAddCostScheme(schemes.getUnusedCostSchemeId(costSchemeId));
		addCosts(generalCostScheme, generalCosts);
		generalGroup.addCostRef(null, generalCostScheme, 1.0);

		Map<List<Cost>, LinkGroup> groupPerCosts = new LinkedHashMap<>();
		linkCosts.forEach((linkId, costs) -> {
			LinkGroup linkGroup = generalGroup;
			if (costs != null) {
				// the first matching cost is used for links with their own costs, sorted by start time
				List<Cost> sortedCosts = costs.stream().sorted().toList();
				linkGroup = groupPerCosts.computeIfAbsent(sortedCosts, k -> {
					CostScheme costScheme = schemes.createAndAddCostScheme(schemes.getUnusedCostSchemeId(costSchemeId));
					addCosts(costScheme, sortedCosts);
					LinkGroup newGroup = tollScheme.createAndAddLinkGroup();
					newGroup.addCostRef(null, costScheme, 1.0);
					return newGroup;
				});
			}
			linkGroup.addLink(linkId);
		});
	}

	/**
	 * Version 1 allows overlapping costs, where the first matching one is used, and ignores costs with a start time after the end time.
	 * {@link CostScheme} supports neither of them, so only add the parts of the costs that have an effect.
	 */
	private static void addCosts(CostScheme costScheme, Iterable<Cost> costs) {
		for (Cost cost : costs) {
			List<Cost> remaining = cost.startTime < cost.endTime ? List.of(cost) : List.of();
			for (Cost existing : costScheme.getCosts()) {
				List<Cost> parts = new ArrayList<>();
				for (Cost part : remaining) {
					addIfNotEmpty(parts, part.startTime, Math.min(part.endTime, existing.startTime), part.amount);
					addIfNotEmpty(parts, Math.max(part.startTime, existing.endTime), part.endTime, part.amount);
				}
				remaining = parts;
			}
			if (!remaining.equals(List.of(cost))) {
				log.warn("In costScheme \"{}\", the cost ({}) overlaps with a previous one or has an invalid time range. Only using: {}",
					costScheme.getId(), cost, remaining);
			}
			remaining.forEach(part -> costScheme.createAndAddCost(part.startTime, part.endTime, part.amount));
		}
	}

	private static void addIfNotEmpty(List<Cost> costs, double startTime, double endTime, double amount) {
		if (startTime < endTime) {
			costs.add(new Cost(startTime, endTime, amount));
		}
	}

}
