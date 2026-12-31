package org.matsim.contrib.ev.strategic;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.mobsim.framework.events.MobsimBeforeSimStepEvent;
import org.matsim.core.mobsim.framework.events.MobsimInitializedEvent;
import org.matsim.core.mobsim.framework.listeners.MobsimBeforeSimStepListener;
import org.matsim.core.mobsim.framework.listeners.MobsimInitializedListener;

import com.google.inject.Inject;

/** Controller-scoped listener: warn at most once per simulation iteration. */
class FallbackEndTimeWarning implements MobsimBeforeSimStepListener, MobsimInitializedListener {
    private static final Logger logger = LogManager.getLogger(FallbackEndTimeWarning.class);

    private final boolean usingFallback;
    private final double fallbackEndTime;
    private boolean warned;

    @Inject
    FallbackEndTimeWarning(QSimConfigGroup qsimConfig, StrategicChargingConfigGroup chargingConfig) {
        usingFallback = !qsimConfig.getEndTime().isDefined();
        fallbackEndTime = chargingConfig.getFallbackEndTime();
    }

    @Override
    public void notifyMobsimInitialized(MobsimInitializedEvent event) {
        warned = false;
    }

    @Override
    public void notifyMobsimBeforeSimStep(MobsimBeforeSimStepEvent event) {
        if (usingFallback && !warned && event.getSimulationTime() > fallbackEndTime) {
            warned = true;
            logger.warn("Simulation time {} exceeds strategic charging fallbackEndTime {}. "
                    + "Charging planning and optimization only cover the fallback horizon. "
                    + "Set the QSim end time or increase fallbackEndTime.",
                    event.getSimulationTime(), fallbackEndTime);
        }
    }
}
