package org.matsim.contrib.roadpricing;

import java.util.HashMap;
import java.util.Map;
import java.util.Stack;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.core.utils.io.MatsimXmlParser;
import org.matsim.utils.objectattributes.AttributeConverter;
import org.xml.sax.Attributes;

/**
 * A reader for road pricing files of MATSim. This reader recognizes the format of the file and uses
 * the correct reader for the specific version, without manual setting.
 */
public final class MatsimRoadPricingReader extends MatsimXmlParser {

	private static final Logger log = LogManager.getLogger(MatsimRoadPricingReader.class);

	private static final String ROADPRICING_V1 = "roadpricing_v1.dtd";
	private static final String ROADPRICING_V2 = "roadpricing_v2.dtd";

	private final RoadPricingSchemes schemes;
	private final Map<Class<?>, AttributeConverter<?>> attributeConverters = new HashMap<>();
	private MatsimXmlParser delegate = null;

	/**
	 * @param schemes the container to store the loaded data in
	 */
	public MatsimRoadPricingReader(RoadPricingSchemes schemes) {
		super(ValidationType.DTD_ONLY);
		this.schemes = schemes;
	}

	public void putAttributeConverter(Class<?> clazz, AttributeConverter<?> converter) {
		this.attributeConverters.put(clazz, converter);
	}

	public void putAttributeConverters(Map<Class<?>, AttributeConverter<?>> converters) {
		this.attributeConverters.putAll(converters);
	}

	@Override
	public void startTag(String name, Attributes atts, Stack<String> context) {
		this.delegate.startTag(name, atts, context);
	}

	@Override
	public void endTag(String name, String content, Stack<String> context) {
		this.delegate.endTag(name, content, context);
	}

	@Override
	protected void setDoctype(String doctype) {
		super.setDoctype(doctype);
		switch (doctype) {
			case ROADPRICING_V1 -> {
				this.delegate = new RoadPricingReaderXMLv1(this.schemes);
				log.info("using roadpricing_v1-reader.");
			}
			case ROADPRICING_V2 -> {
				RoadPricingReaderXMLv2 reader = new RoadPricingReaderXMLv2(this.schemes);
				this.attributeConverters.forEach(reader::putAttributeConverter);
				this.delegate = reader;
				log.info("using roadpricing_v2-reader.");
			}
			default -> throw new IllegalArgumentException("Doctype \"" + doctype + "\" not known.");
		}
	}

}
