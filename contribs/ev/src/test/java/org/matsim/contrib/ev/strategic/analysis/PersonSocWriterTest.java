package org.matsim.contrib.ev.strategic.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup.CompressionType;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.utils.io.IOUtils;

class PersonSocWriterTest {
    @Test
    void gzipIsCompleteWhenIterationEnds(@TempDir Path directory) throws IOException {
        var population = PopulationUtils.createPopulation(ConfigUtils.createConfig());
        var person = population.getFactory().createPerson(Id.createPersonId("driver"));
        StrategicChargingUtils.setMinimumSoc(person, 0.2);
        population.addPerson(person);
        var output = new OutputDirectoryHierarchy(directory.toString(), OverwriteFileSetting.overwriteExistingFiles,
                CompressionType.gzip);
        var writer = new PersonSocWriter(population, output, CompressionType.gzip);

        writer.notifyIterationEnds(new IterationEndsEvent(null, 0, false));

        String path = output.getOutputFilename(PersonSocWriter.OUTPUT_FILE, CompressionType.gzip);
        try (var reader = IOUtils.getBufferedReader(path)) {
            assertEquals("person_id;minimum_soc;minimum_end_soc;target_soc", reader.readLine());
            assertEquals("driver;0.2;null;null", reader.readLine());
            assertNull(reader.readLine());
        }
    }
}
