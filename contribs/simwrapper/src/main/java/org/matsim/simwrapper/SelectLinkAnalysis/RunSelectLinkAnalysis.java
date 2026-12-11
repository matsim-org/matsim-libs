package org.matsim.simwrapper.SelectLinkAnalysis;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.simwrapper.SimWrapper;
import org.matsim.simwrapper.dashboard.SelectLinkAnalysisDashboard;
import picocli.CommandLine;
import org.matsim.application.MATSimAppCommand;

import java.nio.file.Path;

@CommandLine.Command(name = "select-link-analysis", description = "Compute necessary parquet files for Select-Link-Analysis")
public class RunSelectLinkAnalysis implements MATSimAppCommand {

	private static final Logger log = LogManager.getLogger(RunSelectLinkAnalysis.class);

	@CommandLine.Option(names = "--events", description = "Input event file", required = true)
	private Path eventsPath;

	@CommandLine.Option(names = "--population", description = "Input persons file", required = true)
	private Path populationPath;

	@CommandLine.Option(names = "--output", description = "Output directory", required = true)
	private Path outputPath;

	// renamed to follow (undocumented) standards
	// add default to avoid NPE
	@CommandLine.Option(names = "--row-group-size", description = "Row group size for parquet files")
	private Integer rowGroupSize;

	public static void main(String[] args) {
		new RunSelectLinkAnalysis().execute(args);
	}

	@Override
	public Integer call() throws Exception {

		EventsManager eventsManager = EventsUtils.createEventsManager();

//		1. Initialize a config instance
		Config config = ConfigUtils.createConfig();
		config.controller().setOutputDirectory(outputPath.toString());

//		2. Create an empty population container
		Population population = PopulationUtils.createPopulation(config);

//		 3. Populate the container by reading the file
		PopulationUtils.readPopulation(population, populationPath.toString());

		AgentTable agentTable = new AgentTable(population, outputPath.toString());
		agentTable.run();

		DbEventHandler dbEventHandler = new DbEventHandler(outputPath.toString(), rowGroupSize);

		eventsManager.addHandler(dbEventHandler);

		eventsManager.initProcessing();

		EventsUtils.readEvents(eventsManager, eventsPath.toString());

		log.info("Writing sla files to {}", outputPath);

		eventsManager.finishProcessing();

		dbEventHandler.finish();

		SimWrapper sw = SimWrapper.create();
		sw.addDashboard(new SelectLinkAnalysisDashboard());
		sw.generate(outputPath, true);
		// I think generate creates only the yaml?!
		//add sw.run(PATH);?

		return null;
	}


}
