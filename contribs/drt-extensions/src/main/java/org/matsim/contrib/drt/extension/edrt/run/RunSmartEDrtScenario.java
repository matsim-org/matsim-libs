package org.matsim.contrib.drt.extension.edrt.run;

import org.matsim.api.core.v01.Id;
import org.matsim.contrib.drt.extension.edrt.smart.SmartChargingStrategy;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.dvrp.fleet.DvrpVehicle;
import org.matsim.contrib.dvrp.fleet.FleetSpecification;
import org.matsim.contrib.dvrp.run.AbstractDvrpModeModule;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.charging.ChargingStrategy;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.core.config.Config;
import org.matsim.core.controler.Controler;

/** Example wiring only: no changes to the standard eDRT modules or defaults. */
public class RunSmartEDrtScenario {
    public static Controler createControler(Config config, boolean otfvis,
            TimeSequence<Double> price_kWh, double absoluteSlack, double relativeSlack) {
        Controler controler = RunEDrtScenario.createControler(config, otfvis);
        for (var drt : MultiModeDrtConfigGroup.get(config).getModalElements()) {
            controler.addOverridingModule(new AbstractDvrpModeModule(drt.getMode()) {
                @Override
                public void install() {
                    bindModal(ChargingStrategy.Factory.class).toInstance(new SmartChargingStrategy.Factory(
                        price_kWh, // price trajectory
                        0.8, // maximum soc
                        EvConfigGroup.get(config).getChargeTimeStep(), //
                        absoluteSlack, relativeSlack // slack
                    ));
                }
            });
        }
        return controler;
    }

    public static void run(Config config, boolean otfvis, TimeSequence<Double> price_kWh, double absoluteSlack, double relativeSlack) {
        createControler(config, otfvis, price_kWh, absoluteSlack, relativeSlack).run();
    }
}
