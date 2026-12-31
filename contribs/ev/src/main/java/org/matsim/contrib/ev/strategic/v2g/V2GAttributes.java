package org.matsim.contrib.ev.strategic.v2g;

import java.util.Optional;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;

public class V2GAttributes {
    public static final String OPERATOR_ATTRIBUTE = "sevc:v2gOperator";
    public static final String MINIMUM_SOC_ATTRIBUTE = "sevc:v2gMinimumSoc";
    public static final String MAXIMUM_SOC_ATTRIBUTE = "sevc:v2gMaximumSoc";
    public static final String DEPARTURE_SOC_ATTRIBUTE = "sevc:v2gDepartureSoc";

    private V2GAttributes() {
    }

    public static void setOperator(Person person, String operatorId) {
        person.getAttributes().putAttribute(OPERATOR_ATTRIBUTE, operatorId);
    }

    public static void removeOperator(Person person) {
        person.getAttributes().removeAttribute(OPERATOR_ATTRIBUTE);
    }

    public static String getOperator(Person person) {
        return (String) person.getAttributes().getAttribute(OPERATOR_ATTRIBUTE);
    }

    public static void setOperator(ChargerSpecification charger, String operatorId) {
        charger.getAttributes().putAttribute(OPERATOR_ATTRIBUTE, operatorId);
    }

    public static void removeOperator(ChargerSpecification charger) {
        charger.getAttributes().removeAttribute(OPERATOR_ATTRIBUTE);
    }

    public static String getOperator(ChargerSpecification person) {
        return (String) person.getAttributes().getAttribute(OPERATOR_ATTRIBUTE);
    }

    public static void setMinimumSoc(Person person, double value) {
        person.getAttributes().putAttribute(MINIMUM_SOC_ATTRIBUTE, value);
    }

    public static Double getMinimumSoc(Person person, double defaultValue) {
        Double value = (Double) person.getAttributes().getAttribute(MINIMUM_SOC_ATTRIBUTE);
        return value == null ? defaultValue : value;
    }

    public static void setMaximumSoc(Person person, double value) {
        person.getAttributes().putAttribute(MAXIMUM_SOC_ATTRIBUTE, value);
    }

    public static Double getMaximumSoc(Person person, double defaultValue) {
        Double value = (Double) person.getAttributes().getAttribute(MAXIMUM_SOC_ATTRIBUTE);
        return value == null ? defaultValue : value;
    }

    public static void setDepartureSoc(Activity activity, double value) {
        activity.getAttributes().putAttribute(DEPARTURE_SOC_ATTRIBUTE, value);
    }

    public static Double getDepartureSoc(Activity activity, double defaultValue) {
        Double value = (Double) activity.getAttributes().getAttribute(DEPARTURE_SOC_ATTRIBUTE);
        return value == null ? defaultValue : value;
    }
}
