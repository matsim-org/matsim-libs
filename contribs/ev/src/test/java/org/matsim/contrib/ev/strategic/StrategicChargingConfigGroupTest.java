package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.tariff.config_based.ConfigBasedChargingTariffParameters;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.ConfigWriter;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.testcases.MatsimTestUtils;

public class StrategicChargingConfigGroupTest {
	@RegisterExtension
	public MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	public void testPlanningHorizonUsesFallbackOnlyWithoutQSimEndTime() {
		var strategic = new StrategicChargingConfigGroup();
		var qsim = new QSimConfigGroup();
		assertEquals(30.0 * 3600.0, strategic.getPlanningEndTime(qsim));
		strategic.setFallbackEndTime(36.0 * 3600.0);
		assertEquals(36.0 * 3600.0, strategic.getPlanningEndTime(qsim));
		for (double end : new double[] { 24.0 * 3600.0, 48.0 * 3600.0 }) {
			qsim.setEndTime(end);
			assertEquals(end, strategic.getPlanningEndTime(qsim));
		}
	}

	@Test
	public void testFallbackEndTimeRoundTrip() {
		var strategic = new StrategicChargingConfigGroup();
		strategic.setFallbackEndTime(36.0 * 3600.0);
		var config = ConfigUtils.createConfig(strategic);
		String path = utils.getOutputDirectory() + "config.xml";
		new ConfigWriter(config).write(path);
		var raw = ConfigUtils.loadConfig(path).getModules().get(StrategicChargingConfigGroup.GROUP_NAME);
		assertEquals(Double.toString(36.0 * 3600.0), raw.getValue("fallbackEndTime"));
		assertFalse(raw.getParams().containsKey("optimizationEndTime"));
		var restored = StrategicChargingConfigGroup.get(ConfigUtils.loadConfig(path, new StrategicChargingConfigGroup()));
		assertEquals(strategic.getFallbackEndTime(), restored.getFallbackEndTime());
	}

	@Test
	public void testAnalysisIntervalRoundTrip() {
		var strategic = new StrategicChargingConfigGroup();
		assertEquals(900, strategic.getAnalysisInterval());
		strategic.setAnalysisInterval(1800);
		var config = ConfigUtils.createConfig(strategic);
		String path = utils.getOutputDirectory() + "config.xml";
		new ConfigWriter(config).write(path);
		var restored = StrategicChargingConfigGroup.get(ConfigUtils.loadConfig(path, new StrategicChargingConfigGroup()));
		assertEquals(1800, restored.getAnalysisInterval());
	}

	@Test
	public void testChargingPricesRoundTrip() {
		TimeSequence<Double> chargingPrice = TimeSequence.builder(0.5)
			.breakpoint(8.0 * 3600.0, 0.8)
			.breakpoint(18.0 * 3600.0, 0.4)
			.build();
		assertPricesRoundTrip(chargingPrice);
	}

	@Test
	public void testConstantPricesRoundTrip() {
		assertPricesRoundTrip(TimeSequence.of(0.5));
	}

	@Test
	public void testZeroPriceRoundTrip() {
		assertPricesRoundTrip(TimeSequence.of(0.0));
	}

	@Test
	public void testChargingPricesMinimalRoundTrip() {
		assertPricesRoundTrip(TimeSequence.of(0.5), ConfigWriter.Verbosity.minimal);
	}

	@Test
	public void testMultipleTariffsRoundTrip() {
		var strategic = new StrategicChargingConfigGroup();
		var config = ConfigUtils.createConfig(strategic);
		for (String name : java.util.List.of("work", "public")) {
			var tariff = new ConfigBasedChargingTariffParameters();
			tariff.setTariffName(name);
			tariff.setChargingPrice_kWh(0.3);
			tariff.setSubscriptions(java.util.Set.of("subscription"));
			strategic.addParameterSet(tariff);
		}
		String path = utils.getOutputDirectory() + "config.xml";
		new ConfigWriter(config).write(path);
		var restored = StrategicChargingConfigGroup.get(ConfigUtils.loadConfig(path, new StrategicChargingConfigGroup()));
		var tariffs = restored.getParameterSets(ConfigBasedChargingTariffParameters.SET_NAME);
		assertEquals(2, tariffs.size());
		assertEquals(java.util.Set.of("work", "public"), tariffs.stream()
			.map(t -> ((ConfigBasedChargingTariffParameters) t).getTariffName()).collect(java.util.stream.Collectors.toSet()));
		for (var tariff : tariffs) {
			assertEquals(java.util.Set.of("subscription"), ((ConfigBasedChargingTariffParameters) tariff).getSubscriptions());
		}
	}

	private void assertPricesRoundTrip(TimeSequence<Double> chargingPrice) {
		assertPricesRoundTrip(chargingPrice, ConfigWriter.Verbosity.all);
	}

	private void assertPricesRoundTrip(TimeSequence<Double> chargingPrice,
	                                  ConfigWriter.Verbosity verbosity) {
		StrategicChargingConfigGroup strategicConfig = new StrategicChargingConfigGroup();
		Config config = ConfigUtils.createConfig(strategicConfig);
		UniformChargingTariffParameters costs = new UniformChargingTariffParameters();
		costs.setChargingPrice_kWh(chargingPrice);
		strategicConfig.addParameterSet(costs);

		String path = utils.getOutputDirectory() + "config.xml";
		new ConfigWriter(config, verbosity).write(path);

		// Read as a generic module first to check the values actually written to XML.
		Config rawConfig = ConfigUtils.loadConfig(path);
		var rawCosts = rawConfig.getModules().get(StrategicChargingConfigGroup.GROUP_NAME)
			.getParameterSets(UniformChargingTariffParameters.SET_NAME).iterator().next();
		assertEquals(TimeSequence.write(chargingPrice), rawCosts.getValue("chargingPrice_kWh"));
		assertFalse(rawCosts.getParams().containsKey("feedingPrice_kWh"), "Customer tariffs no longer expose export prices");

		Config restoredConfig = ConfigUtils.loadConfig(path, new StrategicChargingConfigGroup());
		UniformChargingTariffParameters restoredCosts = assertInstanceOf(UniformChargingTariffParameters.class,
			StrategicChargingConfigGroup.get(restoredConfig).getUniformTariffParameters());
		assertPriceEquals("chargingPrice_kWh", chargingPrice, restoredCosts.getChargingPrice_kWh());
	}

	private static void assertPriceEquals(String parameter, TimeSequence<Double> expected, TimeSequence<Double> actual) {
		assertNotNull(actual, parameter);
		assertEquals(expected.baseValue(), actual.baseValue());
		assertEquals(expected.breakpoints(), actual.breakpoints());
	}
}
