package se.vti.atap.matsim;

import org.matsim.core.controler.AbstractModule;

/**
 * Adds {@link EmulationGapListener} to a MATSim run. Requires
 * {@link se.vti.emulation.EmulationModule} to be installed as well.
 */
public class EmulationGapModule extends AbstractModule {

	@Override
	public void install() {
		this.addControlerListenerBinding().to(EmulationGapListener.class).asEagerSingleton();
	}
}
