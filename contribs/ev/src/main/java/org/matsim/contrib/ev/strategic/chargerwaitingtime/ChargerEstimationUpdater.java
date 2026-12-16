package org.matsim.contrib.ev.strategic.chargerwaitingtime;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;

import org.matsim.core.config.groups.ControllerConfigGroup.CompressionType;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.ShutdownEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.ShutdownListener;

import com.google.common.io.Files;

public class ChargerEstimationUpdater implements IterationEndsListener, ShutdownListener {
    static public final String OUTPUT_FILE = "sevc_charger_estimation.csv";

    private final ChargerEstimationCollector collector;
    private final OutputDirectoryHierarchy outputHierarchy;

    private final int writeInterval;
    private final String delimiter;
    private final CompressionType compressionType;

    public ChargerEstimationUpdater(ChargerEstimationCollector collector, OutputDirectoryHierarchy outputHierarchy,
            int writeInterval, String delimiter, CompressionType compressionType) {
        this.collector = collector;
        this.outputHierarchy = outputHierarchy;
        this.writeInterval = writeInterval;
        this.delimiter = delimiter;
        this.compressionType = compressionType;
    }

    @Override
    public void notifyIterationEnds(IterationEndsEvent event) {
        collector.update();

        if (writeInterval > 0 && (event.getIteration() % writeInterval == 0) || event.isLastIteration()) {
            File outputPath = new File(
                    outputHierarchy.getIterationFilename(event.getIteration(), OUTPUT_FILE, compressionType));

            ChargerEstimationContainer container = collector.getData();

            try {
                container.write(outputPath.toURI().toURL(), delimiter);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @Override
    public void notifyShutdown(ShutdownEvent event) {
        File iterationPath = new File(
                outputHierarchy.getIterationFilename(event.getIteration(),
                        OUTPUT_FILE, compressionType));

        File outputPath = new File(
                outputHierarchy.getOutputFilename(OUTPUT_FILE, compressionType));

        try {
            Files.copy(iterationPath, outputPath);
        } catch (IOException ignored) {
        }
    }
}
