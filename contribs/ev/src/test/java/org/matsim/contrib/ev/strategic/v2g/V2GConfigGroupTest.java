package org.matsim.contrib.ev.strategic.v2g;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.ConfigWriter;
import org.matsim.testcases.MatsimTestUtils;

class V2GConfigGroupTest {
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @Test
    void roundTripsMultipleOperatorsAndPriceSequences() {
        var v2g = new V2GConfigGroup();
        for (var algorithm : V2GOperatorParameters.ResolutionAlgorithm.values()) {
            var operator = new V2GOperatorParameters();
            operator.setOperatorId(algorithm.name());
            operator.setTimestep(900);
            operator.setResolutionAlgorithm(algorithm);
            operator.setRawMaximumChargingPower_kW("100.0;3600=50.0");
            operator.setRawMaximumFeedingPower_kW("20.0;7200=0.0");
            operator.setMinimumProfitMargin(1.2);
            operator.setMinimumPrice_kWh(0.15);
            operator.setInitialPrice_kWh(0.3);
            operator.setRawChargingPrice_kWh("0.1;3600=0.2");
            operator.setRawFeedingPrice_kWh("0.05;7200=0.4");
            v2g.addOperator(operator);
        }
        var config = ConfigUtils.createConfig(v2g);
        String path = utils.getOutputDirectory() + "config.xml";
        new ConfigWriter(config).write(path);
        var restored = V2GConfigGroup.get(ConfigUtils.loadConfig(path, new V2GConfigGroup()));
        var operators = restored.getOperators().toList();
        assertEquals(2, operators.size());
        for (var operator : operators) {
            assertEquals(operator.getResolutionAlgorithm().name(), operator.getOperatorId());
            assertEquals(900, operator.getTimestep());
            assertEquals(100.0, operator.getMaximumChargingPower_kW().at(0.0));
            assertEquals(50.0, operator.getMaximumChargingPower_kW().at(3600.0));
            assertEquals(20.0, operator.getMaximumFeedingPower_kW().at(0.0));
            assertEquals(0.0, operator.getMaximumFeedingPower_kW().at(7200.0));
            assertEquals(1.2, operator.getMinimumProfitMargin());
            assertEquals(0.15, operator.getMinimumPrice_kWh());
            assertEquals(0.3, operator.getInitialPrice_kWh());
            assertEquals(0.1, operator.getChargingPrice_kWh().at(0.0));
            assertEquals(0.2, operator.getChargingPrice_kWh().at(3600.0));
            assertEquals(0.05, operator.getFeedingPrice_kWh().at(0.0));
            assertEquals(0.4, operator.getFeedingPrice_kWh().at(7200.0));
        }
        restored.removeOperator(operators.getFirst());
        assertEquals(1, restored.getOperators().count());
        restored.clearOperators();
        assertEquals(0, restored.getOperators().count());
    }
}
