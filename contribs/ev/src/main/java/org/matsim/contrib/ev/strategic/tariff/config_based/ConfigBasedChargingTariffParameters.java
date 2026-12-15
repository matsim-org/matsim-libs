package org.matsim.contrib.ev.strategic.tariff.config_based;

import java.util.HashSet;
import java.util.Set;

import org.matsim.contrib.ev.strategic.tariff.base.BaseChargingTariffParameters;

/**
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class ConfigBasedChargingTariffParameters extends BaseChargingTariffParameters {
	static public final String SET_NAME = "tariff";

	@Parameter
	private Set<String> subscriptions = new HashSet<>();

	public ConfigBasedChargingTariffParameters() {
		super(SET_NAME);
	}

	public Set<String> getSubscriptions() {
		return subscriptions;
	}

	public void setSubscriptions(Set<String> subscriptions) {
		this.subscriptions = subscriptions;
	}
}
