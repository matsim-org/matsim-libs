package org.matsim.contrib.ev.strategic.tariff.uniform;

import org.matsim.contrib.ev.strategic.tariff.base.BaseChargingTariffParameters;

/**
 * Set these cost parameters to set the charging cost struture globally for all
 * chargers based on the configuration if the parameter set is present.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class UniformChargingTariffParameters extends BaseChargingTariffParameters {
	static public final String SET_NAME = "uniform_tariff";

	public UniformChargingTariffParameters() {
		super(SET_NAME);
		setTariffName("uniform");
	}
}
