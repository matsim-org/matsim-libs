package se.vti.atap.matsim;

import org.matsim.core.controler.AbstractModule;

import se.vti.atap.matsim.EmulationGapListener.ReplanningSettings;

/**
 * Adds {@link EmulationGapListener} to a MATSim run. Requires
 * {@link se.vti.emulation.EmulationModule} to be installed as well.
 */
public class EmulationGapModule extends AbstractModule {

	private final ReplanningSettings replanningSettings;

	/** Measures the gap with the replanning of the MATSim run. */
	public EmulationGapModule() {
		this(null);
	}

	/**
	 * @param replanningSettings if not null, the gap is measured with this
	 *                           replanning, independent of the run's own
	 */
	public EmulationGapModule(final ReplanningSettings replanningSettings) {
		this.replanningSettings = replanningSettings;
	}

	@Override
	public void install() {
		final EmulationGapListener listener = new EmulationGapListener(this.replanningSettings);
		this.addControlerListenerBinding().toInstance(listener);
		this.addEventHandlerBinding().toInstance(listener.getMobsimTripCollector());
	}
}
