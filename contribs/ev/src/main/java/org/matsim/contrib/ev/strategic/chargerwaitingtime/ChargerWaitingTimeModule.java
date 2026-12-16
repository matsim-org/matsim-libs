package org.matsim.contrib.ev.strategic.chargerwaitingtime;

import java.io.IOException;

import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.config.groups.GlobalConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.OutputDirectoryHierarchy;

import com.google.inject.Provides;
import com.google.inject.Singleton;

/**
 * Install explicitly alongside EV charging; does not replace selectors, scoring
 * or charging logic.
 */
public final class ChargerWaitingTimeModule extends AbstractModule {

	public static final String OUTPUT_FILE = "chargerWaitingTimes.csv.gz";

	@Override
	public void install() {
		StrategicChargingConfigGroup sevcConfig = StrategicChargingConfigGroup.get(getConfig());

		if (sevcConfig != null) {
			ChargerEstimationParameters estimationParameters = sevcConfig.getEstimationParameters();

			if (estimationParameters != null) {
				installConditionally();
			}
		}
	}

	private void installConditionally() {
		bind(ChargerEstimator.class).to(DefaultChargerEstimator.class);

		addControllerListenerBinding().to(ChargerEstimationUpdater.class);
		addEventHandlerBinding().to(ChargerEstimationCollector.class);
	}

	@Provides
	@Singleton
	ChargerEstimationCollector provideChargerEstimationCollector(ChargerEstimationBinning binning,
			StrategicChargingConfigGroup sevcConfig, GlobalConfigGroup globalConfig) throws IOException {
		ChargerEstimationParameters parameters = sevcConfig.getEstimationParameters();

		ChargerEstimationCollector collector = new ChargerEstimationCollector(binning, parameters.getSmoothingFactor(),
				parameters.getMinimumObservations());

		if (parameters.getInputFile() != null) {
			ChargerEstimationContainer container = new ChargerEstimationContainer(binning);
			container.read(ConfigGroup.getInputFileURL(getConfig().getContext(), parameters.getInputFile()),
					globalConfig.getDefaultDelimiter());
			collector.setData(container);
		}

		return collector;
	}

	@Provides
	@Singleton
	ChargerEstimationBinning provideChargerEstimationBinning(StrategicChargingConfigGroup sevcConfig) {
		ChargerEstimationParameters parameters = sevcConfig.getEstimationParameters();
		return new ChargerEstimationBinning(parameters.getStartTime(), parameters.getEndTime(),
				parameters.getInterval());
	}

	@Provides
	@Singleton
	ChargerEstimationUpdater provideChargerEstimationUpdater(ChargerEstimationCollector collector,
			OutputDirectoryHierarchy outputDirectoryHierarchy, StrategicChargingConfigGroup sevcConfig,
			GlobalConfigGroup globalConfig, ControllerConfigGroup controllerConfig) {
		ChargerEstimationParameters parameters = sevcConfig.getEstimationParameters();
		return new ChargerEstimationUpdater(collector, outputDirectoryHierarchy, parameters.getWriteInterval(),
				globalConfig.getDefaultDelimiter(), controllerConfig.getCompressionType());
	}

	@Provides
	@Singleton
	DefaultChargerEstimator provideDefaultChargerEstimator(ChargerEstimationCollector collector) {
		return new DefaultChargerEstimator(collector);
	}
}
