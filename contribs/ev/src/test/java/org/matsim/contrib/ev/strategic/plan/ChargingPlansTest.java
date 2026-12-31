package org.matsim.contrib.ev.strategic.plan;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.withinday.WithinDayEvEngine;
import org.matsim.core.population.PopulationUtils;

class ChargingPlansTest {
    @Test
    void transferRebindsRuntimeMetadataButReplanningStillCopiesIt() {
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        WithinDayEvEngine.activate(person);
        var original = PopulationUtils.createPlan(person);
        original.addActivity(PopulationUtils.createActivityFromLinkId("home", Id.createLinkId("home")));
        var charging = new ChargingPlan();
        charging.addChargingActivity(new ChargingPlanActivity(0, 0, Id.create("charger", Charger.class),
                Id.create("tariff", ChargingTariff.class), false));
        var metadata = ChargingPlans.get(original);
        metadata.addChargingPlan(charging);

        var transferred = PopulationUtils.createPlan(original.getPlanElements());
        transferred.setPerson(person);
        transferred.getAttributes().putAttribute(ChargingPlans.ATTRIBUTE, metadata);
        assertSame(metadata, ChargingPlans.get(transferred));
        assertSame(charging.getChargingActivities().getFirst(),
                ChargingPlans.getSelected(transferred).getChargingActivities().getFirst());

        var replanned = PopulationUtils.createPlan(person);
        PopulationUtils.copyFromTo(transferred, replanned);
        assertNotSame(metadata, ChargingPlans.get(replanned));
        assertNotSame(charging, ChargingPlans.getSelected(replanned));
        assertNotSame(charging.getChargingActivities().getFirst(),
                ChargingPlans.getSelected(replanned).getChargingActivities().getFirst());
    }
}
