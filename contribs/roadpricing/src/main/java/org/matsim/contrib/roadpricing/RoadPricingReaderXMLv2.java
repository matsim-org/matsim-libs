package org.matsim.contrib.roadpricing;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.Stack;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.utils.io.MatsimXmlParser;
import org.matsim.core.utils.misc.Time;
import org.matsim.utils.objectattributes.AttributeConverter;
import org.matsim.utils.objectattributes.attributable.Attributable;
import org.matsim.utils.objectattributes.attributable.AttributesXmlReaderDelegate;
import org.matsim.vehicles.VehicleType;
import org.xml.sax.Attributes;

/**
 * Reads XML files containing {@link RoadPricingSchemes} according to <code>roadpricing_v2.dtd</code>.
 * <p>
 * To experiment with additional toll types, override {@link #checkTollType(String, String)}.
 */
public class RoadPricingReaderXMLv2 extends MatsimXmlParser {

	private static final Logger log = LogManager.getLogger(RoadPricingReaderXMLv2.class);

	private static final String TAG_ROADPRICING = "roadpricing";
	private static final String TAG_DESCRIPTION = "description";
	private static final String TAG_COST_SCHEME = "costScheme";
	private static final String TAG_COST = "cost";
	private static final String TAG_TOLL_SCHEME = "tollScheme";
	private static final String TAG_LINK_GROUP = "linkGroup";
	private static final String TAG_COST_REF = "costRef";
	private static final String TAG_LINK = "link";
	private static final String TAG_ATTRIBUTES = "attributes";
	private static final String TAG_ATTRIBUTE = "attribute";

	private static final String ATTR_ID = "id";
	private static final String ATTR_TYPE = "type";
	private static final String ATTR_START_TIME = "startTime";
	private static final String ATTR_END_TIME = "endTime";
	private static final String ATTR_AMOUNT = "amount";
	private static final String ATTR_VEH_TYPE = "vehType";
	private static final String ATTR_COST_SCHEME = "costScheme";
	private static final String ATTR_FACTOR = "factor";

	private static final Set<String> SUPPORTED_TOLL_TYPES = Set.of(
		RoadPricingScheme.TOLL_TYPE_DISTANCE, RoadPricingScheme.TOLL_TYPE_AREA, RoadPricingScheme.TOLL_TYPE_LINK);

	private final RoadPricingSchemes schemes;
	private final AttributesXmlReaderDelegate attributesReader = new AttributesXmlReaderDelegate();
	/** The toll type each cost scheme was first used with, as the type determines the unit of the amounts. */
	private final Map<CostScheme, String> tollTypePerCostScheme = new HashMap<>();

	private Attributable currentAttributable = null;
	private CostScheme currentCostScheme = null;
	private TollScheme currentTollScheme = null;
	private LinkGroup currentLinkGroup = null;

	public RoadPricingReaderXMLv2(RoadPricingSchemes schemes) {
		super(ValidationType.DTD_ONLY);
		this.schemes = schemes;
	}

	public void putAttributeConverter(Class<?> clazz, AttributeConverter<?> converter) {
		this.attributesReader.putAttributeConverter(clazz, converter);
	}

	/**
	 * Checks if the type of a toll scheme is supported. Override this method to allow additional types.
	 *
	 * @throws IllegalArgumentException if the type is not supported
	 */
	protected void checkTollType(String tollSchemeId, String type) {
		if (!SUPPORTED_TOLL_TYPES.contains(type)) {
			throw new IllegalArgumentException("The type \"" + type + "\" of tollScheme \"" + tollSchemeId + "\" is not supported.");
		}
	}

	@Override
	public final void startTag(String name, Attributes atts, Stack<String> context) {
		switch (name) {
			case TAG_ROADPRICING -> this.currentAttributable = this.schemes;
			case TAG_COST_SCHEME -> {
				this.currentCostScheme = this.schemes.createAndAddCostScheme(atts.getValue(ATTR_ID));
				this.currentAttributable = this.currentCostScheme;
			}
			case TAG_COST -> startCost(atts);
			case TAG_TOLL_SCHEME -> startTollScheme(atts);
			case TAG_LINK_GROUP -> this.currentLinkGroup = this.currentTollScheme.createAndAddLinkGroup();
			case TAG_COST_REF -> startCostRef(atts);
			case TAG_LINK -> this.currentLinkGroup.addLink(Id.create(atts.getValue(ATTR_ID), Link.class));
			case TAG_ATTRIBUTES, TAG_ATTRIBUTE ->
				this.attributesReader.startTag(name, atts, context, this.currentAttributable.getAttributes());
			default -> { /* nothing to do for elements without attributes */ }
		}
	}

	@Override
	public final void endTag(String name, String content, Stack<String> context) {
		switch (name) {
			case TAG_DESCRIPTION -> this.schemes.setDescription(content);
			case TAG_TOLL_SCHEME -> endTollScheme();
			case TAG_ATTRIBUTE -> this.attributesReader.endTag(name, content, context);
			default -> { /* nothing to do */ }
		}
	}

	private void startCost(Attributes atts) {
		// undefined times mean that the costs are not limited in that direction
		double startTime = Time.parseOptionalTime(atts.getValue(ATTR_START_TIME)).orElse(Double.NEGATIVE_INFINITY);
		double endTime = Time.parseOptionalTime(atts.getValue(ATTR_END_TIME)).orElse(Double.POSITIVE_INFINITY);
		double amount = parseNumber(atts.getValue(ATTR_AMOUNT), ATTR_AMOUNT, "costScheme \"" + this.currentCostScheme.getId() + "\"");
		this.currentCostScheme.createAndAddCost(startTime, endTime, amount);
	}

	private void startTollScheme(Attributes atts) {
		String id = atts.getValue(ATTR_ID);
		String type = atts.getValue(ATTR_TYPE);
		checkTollType(id, type);
		this.currentTollScheme = this.schemes.createAndAddTollScheme(id, type);
		this.currentAttributable = this.currentTollScheme;
	}

	private void endTollScheme() {
		if (RoadPricingScheme.TOLL_TYPE_AREA.equals(this.currentTollScheme.getType()) && this.currentTollScheme.getLinkGroups().size() > 1) {
			log.warn("The area toll \"{}\" has more than one linkGroup. It is not clear which costs apply to the area.", this.currentTollScheme.getId());
		}
	}

	private void startCostRef(Attributes atts) {
		String tollSchemeId = this.currentTollScheme.getId();
		String costSchemeId = atts.getValue(ATTR_COST_SCHEME);
		CostScheme costScheme = this.schemes.getCostSchemes().get(costSchemeId);
		if (costScheme == null) {
			throw new IllegalArgumentException("The costScheme \"" + costSchemeId + "\" used in tollScheme \"" + tollSchemeId + "\" does not exist.");
		}

		String type = this.currentTollScheme.getType();
		String otherType = this.tollTypePerCostScheme.putIfAbsent(costScheme, type);
		if (otherType != null && !otherType.equals(type)) {
			log.warn("The costScheme \"{}\" is used by toll schemes of type \"{}\" and \"{}\", but the unit of the amounts depends on the type.",
				costSchemeId, otherType, type);
		}

		String vehType = atts.getValue(ATTR_VEH_TYPE);
		String factorValue = atts.getValue(ATTR_FACTOR);
		// the default value is provided by the DTD, but not if validation is disabled
		double factor = factorValue == null ? 1.0 : parseNumber(factorValue, ATTR_FACTOR, "tollScheme \"" + tollSchemeId + "\"");
		this.currentLinkGroup.addCostRef(vehType == null ? null : Id.create(vehType, VehicleType.class), costScheme, factor);
	}

	private static double parseNumber(String value, String attribute, String location) {
		double number;
		try {
			number = Double.parseDouble(value);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("The " + attribute + " \"" + value + "\" in " + location + " is not a number.", e);
		}
		if (!Double.isFinite(number)) {
			throw new IllegalArgumentException("The " + attribute + " \"" + value + "\" in " + location + " must be a finite number.");
		}
		return number;
	}

}
