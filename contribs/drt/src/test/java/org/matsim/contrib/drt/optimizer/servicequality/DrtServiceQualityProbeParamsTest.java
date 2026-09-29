package org.matsim.contrib.drt.optimizer.servicequality;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.matsim.contrib.drt.optimizer.insertion.repeatedselective.RepeatedSelectiveInsertionSearchParams;
import org.matsim.contrib.drt.run.DrtConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DrtServiceQualityProbeParamsTest {

	@ParameterizedTest
	@EnumSource(DrtServiceQualityProbeParams.SpatialResolution.class)
	void serviceQualityProbeParamsRoundTrip(DrtServiceQualityProbeParams.SpatialResolution resolution) {
		Config config = ConfigUtils.createConfig();
		DrtConfigGroup drt = new DrtConfigGroup();
		DrtServiceQualityProbeParams params = new DrtServiceQualityProbeParams();
		assertEquals(false, params.isServiceQualityProbeSkipInvalidLinkPairs());
		params.setServiceQualityProbeSkipInvalidLinkPairs(true);
		params.setWriteServiceQualityProbes(true);
		params.setServiceQualityProbeTimes("28800, 32400");
		params.setServiceQualityProbeSpatialResolution(resolution);
		params.setServiceQualityProbeStopPairInputFiles("pairs.csv");
		params.setServiceQualityProbeZoneCellSize(5000.);
		drt.addParameterSet(params);
		config.addModule(drt);

		ConfigUtils.writeConfig(config, "target/service-quality-probe-config.xml");
		Config loaded = ConfigUtils.loadConfig("target/service-quality-probe-config.xml", new DrtConfigGroup());
		DrtServiceQualityProbeParams loadedParams = ConfigUtils.addOrGetModule(loaded, DrtConfigGroup.class)
			.getDrtServiceQualityProbeParams().orElseThrow();

		assertEquals(true, loadedParams.isServiceQualityProbeSkipInvalidLinkPairs());
		assertEquals("28800, 32400", loadedParams.getServiceQualityProbeTimes());
		assertEquals(resolution, loadedParams.getServiceQualityProbeSpatialResolution());
		assertEquals("pairs.csv", loadedParams.getServiceQualityProbeStopPairInputFiles());
		assertEquals(5000., loadedParams.getServiceQualityProbeZoneCellSize());
	}

	@Test
	void repeatedSelectiveSearchIsRejectedWhenProbeIsEnabled() {
		Config config = ConfigUtils.createConfig();
		DrtConfigGroup drt = new DrtConfigGroup();
		DrtServiceQualityProbeParams probe = new DrtServiceQualityProbeParams();
		probe.setWriteServiceQualityProbes(true);
		probe.setServiceQualityProbeTimes("28800");
		drt.addParameterSet(probe);
		drt.addParameterSet(new RepeatedSelectiveInsertionSearchParams());
		config.addModule(drt);

		assertThrows(RuntimeException.class, config::checkConsistency);
	}
}
