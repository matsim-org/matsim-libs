package org.matsim.contrib.ev.strategic.plan;

import java.io.IOException;
import java.util.Map;

import org.matsim.contrib.ev.strategic.power.PowerInformation;
import org.matsim.utils.objectattributes.AttributeConverter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.NamedType;

/**
 * This class is used to serialize and deserialize the charging plans of an
 * agent which are saved as an attribute of regular plans.
 * 
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class ChargingPlansConverter implements AttributeConverter<ChargingPlans> {
	private final ObjectMapper objectMapper = new ObjectMapper();

	public ChargingPlansConverter(Map<String, Class<? extends PowerInformation>> powerStrategyInformationTypes) {
		NamedType[] typeList = new NamedType[powerStrategyInformationTypes.size()];

		int k = 0;
		for (var entry : powerStrategyInformationTypes.entrySet()) {
			typeList[k] = new NamedType(entry.getValue(), entry.getKey());
			k++;
		}

		objectMapper.registerSubtypes(typeList);
	}

	@Override
	public ChargingPlans convert(String value) {
		try {
			return objectMapper.readValue(value, ChargingPlans.class);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	@Override
	public String convertToString(Object o) {
		try {
			return objectMapper.writeValueAsString((ChargingPlans) o);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}
}
