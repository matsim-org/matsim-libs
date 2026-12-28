package org.matsim.contrib.roadpricing;

import static org.matsim.core.utils.io.XmlUtils.encodeAttributeValue;
import static org.matsim.core.utils.io.XmlUtils.encodeContent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.Cost;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostRef;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.CostScheme;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.LinkGroup;
import org.matsim.contrib.roadpricing.RoadPricingSchemes.TollScheme;
import org.matsim.core.utils.io.MatsimXmlWriter;
import org.matsim.core.utils.misc.Time;
import org.matsim.utils.objectattributes.AttributeConverter;
import org.matsim.utils.objectattributes.attributable.AttributesXmlWriterDelegate;

/**
 * Writes {@link RoadPricingSchemes} to a file according to <code>roadpricing_v2.dtd</code>.
 */
public final class RoadPricingWriterXMLv2 extends MatsimXmlWriter {

	private final RoadPricingSchemes schemes;
	private final AttributesXmlWriterDelegate attributesWriter = new AttributesXmlWriterDelegate();

	public RoadPricingWriterXMLv2(RoadPricingSchemes schemes) {
		this.schemes = schemes;
	}

	public void putAttributeConverters(Map<Class<?>, AttributeConverter<?>> converters) {
		this.attributesWriter.putAttributeConverters(converters);
	}

	/**
	 * @throws IllegalStateException if the schemes cannot be represented as a valid file. No file is written in this case.
	 */
	public void writeFile(String filename) throws UncheckedIOException {
		checkSchemes();
		openFile(filename);
		try {
			writeXmlHead();
			writeDoctype("roadpricing", DEFAULT_DTD_LOCATION + "roadpricing_v2.dtd");
			writeSchemes();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		} finally {
			close();
		}
	}

	private void checkSchemes() {
		for (TollScheme tollScheme : this.schemes.getTollSchemes().values()) {
			if (tollScheme.getLinkGroups().isEmpty()) {
				throw new IllegalStateException("The tollScheme \"" + tollScheme.getId() + "\" must have at least one linkGroup.");
			}
			for (LinkGroup linkGroup : tollScheme.getLinkGroups()) {
				for (CostRef costRef : linkGroup.getCostRefs()) {
					String costSchemeId = costRef.costScheme().getId();
					if (this.schemes.getCostSchemes().get(costSchemeId) != costRef.costScheme()) {
						throw new IllegalStateException("The costScheme \"" + costSchemeId + "\" used in tollScheme \"" + tollScheme.getId()
							+ "\" is not part of the schemes to be written.");
					}
				}
			}
		}
	}

	private void writeSchemes() throws IOException {
		this.writer.write("\n<roadpricing>\n");
		this.attributesWriter.writeAttributes("\t", this.writer, this.schemes.getAttributes());
		if (this.schemes.getDescription() != null) {
			this.writer.write("\t<description>" + encodeContent(this.schemes.getDescription()) + "</description>\n");
		}
		for (CostScheme costScheme : this.schemes.getCostSchemes().values()) {
			writeCostScheme(costScheme);
		}
		for (TollScheme tollScheme : this.schemes.getTollSchemes().values()) {
			writeTollScheme(tollScheme);
		}
		this.writer.write("\n</roadpricing>\n");
	}

	private void writeCostScheme(CostScheme costScheme) throws IOException {
		this.writer.write("\n\t<costScheme" + attribute("id", costScheme.getId()) + ">\n");
		this.attributesWriter.writeAttributes("\t\t", this.writer, costScheme.getAttributes());
		for (Cost cost : costScheme.getCosts()) {
			this.writer.write("\t\t<cost");
			if (cost.startTime != Double.NEGATIVE_INFINITY) {
				this.writer.write(attribute("startTime", formatTime(cost.startTime)));
			}
			if (cost.endTime != Double.POSITIVE_INFINITY) {
				this.writer.write(attribute("endTime", formatTime(cost.endTime)));
			}
			this.writer.write(attribute("amount", Double.toString(cost.amount)) + " />\n");
		}
		this.writer.write("\t</costScheme>\n");
	}

	private void writeTollScheme(TollScheme tollScheme) throws IOException {
		this.writer.write("\n\t<tollScheme" + attribute("id", tollScheme.getId()) + attribute("type", tollScheme.getType()) + ">\n");
		this.attributesWriter.writeAttributes("\t\t", this.writer, tollScheme.getAttributes());
		for (LinkGroup linkGroup : tollScheme.getLinkGroups()) {
			writeLinkGroup(linkGroup);
		}
		this.writer.write("\t</tollScheme>\n");
	}

	private void writeLinkGroup(LinkGroup linkGroup) throws IOException {
		this.writer.write("\t\t<linkGroup>\n");
		this.writer.write("\t\t\t<costs>\n");
		for (CostRef costRef : linkGroup.getCostRefs()) {
			this.writer.write("\t\t\t\t<costRef");
			if (costRef.vehicleTypeId() != null) {
				this.writer.write(attribute("vehType", costRef.vehicleTypeId().toString()));
			}
			this.writer.write(attribute("costScheme", costRef.costScheme().getId()));
			if (costRef.factor() != 1.0) {
				this.writer.write(attribute("factor", Double.toString(costRef.factor())));
			}
			this.writer.write(" />\n");
		}
		this.writer.write("\t\t\t</costs>\n");
		this.writer.write("\t\t\t<links>\n");
		for (Id<Link> linkId : linkGroup.getLinkIds()) {
			this.writer.write("\t\t\t\t<link" + attribute("id", linkId.toString()) + " />\n");
		}
		this.writer.write("\t\t\t</links>\n");
		this.writer.write("\t\t</linkGroup>\n");
	}

	private static String attribute(String name, String value) {
		return " " + name + "=\"" + encodeAttributeValue(value) + "\"";
	}

	/** Uses the format HH:mm:ss if possible, and plain seconds for fractions of seconds, which would be lost otherwise. */
	private static String formatTime(double time) {
		if (time == Math.rint(time)) {
			return Time.writeTime(time, Time.TIMEFORMAT_HHMMSS);
		}
		return Double.toString(time);
	}

}
