package org.matsim.contrib.ev.strategic.power;

import java.io.IOException;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.ChargingAgentContext;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

public class ReplayPowerStrategy implements PowerStrategy {
    static public final String NAME = "replay";

    private final double chargeTimeStep;

    public ReplayPowerStrategy(double chargeTimeStep) {
        this.chargeTimeStep = chargeTimeStep;
    }

    @Override
    public ChargingStrategy createChargingStrategy(double now, Person person, ElectricVehicle vehicle,
            ChargingSlot slot, ChargingAgentContext context, PowerInformation information_) {
        Information information = (Information) information_;
        return new ScheduleBasedChargingStrategy(t -> information.schedule_W, chargeTimeStep);
    }

    @Override
    public PowerInformation apply(Person person, Plan plan, ChargingPlan chargingPlan) {
        Information information = new Information();
        information.schedule_W = TimeSequence.of(0.0);
        return information;
    }

    @Override
    public Class<? extends PowerInformation> getInformationType() {
        return Information.class;
    }

    static public class Information extends PowerInformation {
        @JsonSerialize(using = TimeSequenceSerializer.class)
        @JsonDeserialize(using = TimeSequenceDeserializer.class)
        public TimeSequence<Double> schedule_W;

        public Information() {
            super(NAME);
        }

        @Override
        public PowerInformation copy() {
            Information copy = new Information();
            copy.schedule_W = schedule_W.copy();
            return copy;
        }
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
