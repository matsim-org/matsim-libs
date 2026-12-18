package org.matsim.contrib.ev.strategic.replanning.innovator;

import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;

public record ChargerWithTariff(ChargerSpecification charger, ChargingTariff tariff) {

}
