package org.matsim.contrib.drt.extension.edrt.smart;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.contrib.drt.extension.edrt.run.RunSmartEDrtScenario;
import org.matsim.contrib.drt.run.MultiModeDrtConfigGroup;
import org.matsim.contrib.dvrp.passenger.PassengerPickedUpEvent;
import org.matsim.contrib.dvrp.run.DvrpConfigGroup;
import org.matsim.contrib.ev.EvConfigGroup;
import org.matsim.contrib.ev.charging.ChargingEndEvent;
import org.matsim.contrib.ev.charging.ChargingStartEvent;
import org.matsim.contrib.ev.charging.EnergyChargedEvent;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.examples.ExamplesUtils;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vis.otfvis.OTFVisConfigGroup;

class RunSmartEDrtScenarioIT {
    @RegisterExtension
    public MatsimTestUtils utils = new MatsimTestUtils();

    @Test
    void myopicChargingWorksWithPassengerServiceAndPrefersCheapEnergy() {
        var url = IOUtils.extendUrl(ExamplesUtils.getTestScenarioURL("mielec"), "mielec_edrt_config.xml");
        var config = ConfigUtils.loadConfig(url, new MultiModeDrtConfigGroup(), new DvrpConfigGroup(),
                new OTFVisConfigGroup(), new EvConfigGroup());
        config.controller().setLastIteration(0);
        config.controller().setOutputDirectory(utils.getOutputDirectory());
        EvConfigGroup.get(config).setChargeTimeStep(60);
        var builder = TimeSequence.builder(0.8);
        for (int time = 900; time <= 30 * 3600; time += 900) {
            builder.breakpoint(time, (time / 900) % 2 == 1 ? 0.2 : 0.8);
        }
        var price = builder.build();
        var controller = RunSmartEDrtScenario.createControler(config, false, price, 0.0, 2.0);
        // These two vehicles start away from the depots. Force them to recharge,
        // while the rest of the fleet remains available for passenger requests.
        controller.getScenario().getVehicles().getVehicles().values()
                .stream().filter(vehicle -> vehicle.getId().toString().startsWith("drt_veh_3_"))
                .forEach(vehicle -> ElectricFleetUtils.setInitialSoc(vehicle, 0.1));
        List<EnergyChargedEvent> transfers = new ArrayList<>();
        List<ChargingStartEvent> starts = new ArrayList<>();
        List<ChargingEndEvent> ends = new ArrayList<>();
        int[] pickups = {0};
        controller.addOverridingModule(new AbstractModule() {
            @Override
            public void install() {
                addEventHandlerBinding().toInstance((BasicEventHandler) event -> {
                    if (event instanceof EnergyChargedEvent transfer) {
                        transfers.add(transfer);
                    } else if (event instanceof ChargingStartEvent start) {
                        starts.add(start);
                    } else if (event instanceof ChargingEndEvent end) {
                        ends.add(end);
                    } else if (event instanceof PassengerPickedUpEvent) {
                        pickups[0]++;
                    }
                });
            }
        });
        controller.run();

        assertTrue(pickups[0] > 0, "Smart charging must coexist with actual eDRT passenger service");
        assertFalse(starts.isEmpty());
        assertEquals(starts.size(), ends.size(), "Finite deadlines must release all charging sessions");
        assertFalse(transfers.isEmpty());
        double cheapEnergy = 0.0;
        double expensiveEnergy = 0.0;
        for (var event : transfers) {
            assertTrue(event.getEnergy() > 0.0);
            assertEquals(0.0, event.getTime() % 60.0);
            if (price.at(event.getTime()) == 0.2) {
                cheapEnergy += event.getEnergy();
            } else {
                expensiveEnergy += event.getEnergy();
            }
        }
        assertTrue(cheapEnergy > expensiveEnergy, "Most energy should be shifted to cheap intervals");
        for (var start : starts) {
            assertTrue(ends.stream().anyMatch(end -> end.getVehicleId().equals(start.getVehicleId())
                    && end.getTime() > start.getTime()));
        }
    }
}
