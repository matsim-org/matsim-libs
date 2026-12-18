package org.matsim.contrib.ev.strategic.tariff.attribute_based;

import java.io.IOException;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdMap;
import org.matsim.api.core.v01.IdSet;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.tariff.ChargingCostHelper;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import jakarta.annotation.Nullable;

/**
 * Tariff backed by JSON {@link TariffData} in the charger's {@code sevc:tariff}
 * attribute. Available only for chargers with tariff data; includes time-varying
 * energy prices and session, duration, blocking, and reservation costs.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class AttributeBasedChargingTariff implements ChargingTariff {
	private final static ObjectMapper objectMapper = new ObjectMapper();

	static public final Id<ChargingTariff> ID = Id.create("attribute_based", ChargingTariff.class);

	static public final String CHARGER_ATTRIBUTE = "sevc:tariff";

	private final ChargingInfrastructureSpecification infrastructure;

	private final IdMap<Charger, TariffData> cache = new IdMap<>(Charger.class);
	private final IdSet<Charger> inactive = new IdSet<>(Charger.class);

	public AttributeBasedChargingTariff(ChargingInfrastructureSpecification infrastructure) {
		this.infrastructure = infrastructure;
	}

	private TariffData getData(Id<Charger> chargerId) {
		try {
			if (inactive.contains(chargerId)) {
				return null;
			}

			TariffData data = cache.get(chargerId);

			if (data == null) {
				ChargerSpecification charger = infrastructure.getChargerSpecifications().get(chargerId);
				data = getTariffData(charger);

				if (data == null) {
					inactive.add(chargerId);
				} else {
					cache.put(chargerId, data);
				}
			}

			return data;
		} catch (JacksonException e) {
			throw new IllegalStateException(e);
		}
	}

	@Override
	public double calculateChargingCost(Id<Person> personId, Id<Charger> chargerId, double startTime, double endTime,
			TimeSequence<Double> power_W) {
		TariffData data = getData(chargerId);

		if (data == null) {
			return 0.0; // should not happen, but we fail gracefully
		}

		double duration = endTime - startTime;
		double blockingDuration_min = Math.max(duration / 60.0 - data.blockingDuration_min, 0.0);

		return duration / 60.0 * data.costPerDuration_min // duration
				+ blockingDuration_min * data.costPerBlockingDuration_min // blocking duration
				+ ChargingCostHelper.calculateChargingCost(startTime, endTime, power_W, data.chargingPrice_kWh) // energy
				+ data.costPerUse; // per use
	}

	@Override
	public double calculateReservationCost(Id<Person> personId, Id<Charger> chargerId, double duration) {
		TariffData data = getData(chargerId);

		if (data == null) {
			return 0.0; // should not happen, but we fail gracefully
		}

		return data.costPerReservation;
	}

	static public void setTariff(ChargerSpecification charger, TariffData data) throws JsonProcessingException {
		charger.getAttributes().putAttribute(CHARGER_ATTRIBUTE, objectMapper.writeValueAsString(data));
	}

	@Nullable
	static public TariffData getTariffData(ChargerSpecification charger)
			throws JsonMappingException, JsonProcessingException {
		String raw = (String) charger.getAttributes().getAttribute(CHARGER_ATTRIBUTE);

		if (raw == null) {
			return null;
		}

		return objectMapper.readValue(raw, TariffData.class);
	}

	@Override
	public Id<ChargingTariff> getId() {
		return ID;
	}

	@Override
	public boolean checkAvailability(Id<Person> personId, Id<Charger> chargerId) {
		return getData(chargerId) != null;
	}

	@Override
	public TimeSequence<Double> getChargingPrice_kWh(Id<Person> personId, Id<Charger> chargerId) {
		return getData(chargerId).chargingPrice_kWh;
	}

	public static class TariffData {
		public double costPerUse = 0.0;
		public double costPerDuration_min = 0.0;
		public double costPerBlockingDuration_min = 0.0;
		public double blockingDuration_min = 0.0;
		public double costPerReservation = 0.0;

		@JsonSerialize(using = TimeSequenceSerializer.class)
		@JsonDeserialize(using = TimeSequenceDeserializer.class)
		public TimeSequence<Double> chargingPrice_kWh = TimeSequence.of(0.0);
	}

	static public class TimeSequenceSerializer extends JsonSerializer<TimeSequence<Double>> {
		@Override
		public void serialize(TimeSequence<Double> value, JsonGenerator generator, SerializerProvider serializers)
				throws IOException {
			generator.writeString(TimeSequence.write(value));
		}
	}

	static public class TimeSequenceDeserializer extends JsonDeserializer<TimeSequence<Double>> {
		@Override
		public TimeSequence<Double> deserialize(JsonParser parser, DeserializationContext context)
				throws IOException, JacksonException {
			return TimeSequence.readDouble(parser.readValueAs(String.class));
		}
	}
}
