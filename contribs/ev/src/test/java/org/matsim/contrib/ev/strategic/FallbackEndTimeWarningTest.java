package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.mobsim.framework.events.MobsimBeforeSimStepEvent;
import org.matsim.core.mobsim.framework.events.MobsimInitializedEvent;
import org.mockito.ArgumentCaptor;

class FallbackEndTimeWarningTest {
    private final Logger logger = (Logger) LogManager.getLogger(FallbackEndTimeWarning.class);
    private final Appender appender = mock(Appender.class);
    private Level previousLevel;

    @BeforeEach
    void captureWarnings() {
        previousLevel = logger.getLevel();
        logger.setLevel(Level.WARN);
        when(appender.getName()).thenReturn("fallbackEndTimeTest");
        when(appender.isStarted()).thenReturn(true);
        logger.addAppender(appender);
    }

    @AfterEach
    void restoreLogging() {
        logger.removeAppender(appender);
        logger.setLevel(previousLevel);
    }

    @Test
    void warnsOnlyAfterHorizonAndOncePerIteration() {
        var config = new StrategicChargingConfigGroup();
        config.setFallbackEndTime(100);
        var listener = new FallbackEndTimeWarning(new QSimConfigGroup(), config);
        listener.notifyMobsimInitialized(new MobsimInitializedEvent<>(null));
        tick(listener, 99);
        tick(listener, 100);
        verify(appender, never()).append(any());
        tick(listener, 101);
        tick(listener, 102);
        verify(appender, times(1)).append(any());
        // The controller-scoped listener is reused for subsequent iterations.
        listener.notifyMobsimInitialized(new MobsimInitializedEvent<>(null));
        tick(listener, 0);
        tick(listener, 100);
        verify(appender, times(1)).append(any());
        tick(listener, 101);
        tick(listener, 102);
        var event = ArgumentCaptor.forClass(LogEvent.class);
        verify(appender, times(2)).append(event.capture());
        assertTrue(event.getValue().getMessage().getFormattedMessage().contains("fallbackEndTime"));
    }

    @Test
    void doesNotWarnWhenQSimEndTimeIsDefined() {
        var config = new StrategicChargingConfigGroup();
        config.setFallbackEndTime(100);
        var qsim = new QSimConfigGroup();
        qsim.setEndTime(200);
        var listener = new FallbackEndTimeWarning(qsim, config);
        tick(listener, 101);
        tick(listener, 201);
        verify(appender, never()).append(any());
    }

    private static void tick(FallbackEndTimeWarning listener, double time) {
        listener.notifyMobsimBeforeSimStep(new MobsimBeforeSimStepEvent<>(null, time));
    }
}
