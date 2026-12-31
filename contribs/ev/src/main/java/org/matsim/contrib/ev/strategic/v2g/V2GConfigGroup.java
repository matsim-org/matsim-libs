package org.matsim.contrib.ev.strategic.v2g;

import java.util.stream.Stream;

import org.matsim.contrib.common.util.ReflectiveConfigGroupWithConfigurableParameterSets;
import org.matsim.core.config.Config;

public class V2GConfigGroup extends ReflectiveConfigGroupWithConfigurableParameterSets {
    static public final String GROUP_NAME = "v2g";

    public V2GConfigGroup() {
        super(GROUP_NAME);

        addMultiDefinition(V2GOperatorParameters.SET_NAME, V2GOperatorParameters::new);
    }

    public void addOperator(V2GOperatorParameters operator) {
        addParameterSet(operator);
    }

    public void removeOperator(V2GOperatorParameters operator) {
        removeParameterSet(operator);
    }

    public Stream<V2GOperatorParameters> getOperators() {
        return getParameterSets(V2GOperatorParameters.SET_NAME).stream().map(
                V2GOperatorParameters.class::cast);
    }

    public void clearOperators() {
        clearParameterSetsForType(V2GOperatorParameters.SET_NAME);
    }

    static public V2GConfigGroup get(Config config) {
        return (V2GConfigGroup) config.getModules().get(GROUP_NAME);
    }
}
