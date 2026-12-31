package org.matsim.contrib.ev.strategic.tariff.uniform;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.base.ParameterBasedChargingTariff;

/**
 * This is the base tariff that is used when no other tariffs are available.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class UniformChargingTariff extends ParameterBasedChargingTariff {
	static public final Id<ChargingTariff> ID = Id.create("uniform", ChargingTariff.class);

	public UniformChargingTariff(UniformChargingTariffParameters parameters) {
		super(parameters);
	}

	@Override
	public Id<ChargingTariff> getId() {
		return ID;
	}
}
