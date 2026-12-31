package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;

import com.google.common.collect.ImmutableMap;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructure;
import org.matsim.contrib.ev.strategic.StrategicChargingSlotFactory.HasChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;
import org.matsim.contrib.ev.withinday.ChargingSlotFinder;
import org.matsim.contrib.ev.withinday.WithinDayEvEngine;
import org.matsim.core.population.PopulationUtils;

class StrategicChargingSlotProviderTest {
    @Test
    void skippedOpportunitiesDoNotRenumberActivityOrLegReferences() {
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        WithinDayEvEngine.activate(person);
        var plan = PopulationUtils.createPlan(person);
        person.addPlan(plan);
        var home = PopulationUtils.createActivityFromCoord("home", new Coord(0, 0));
        var work = PopulationUtils.createActivityFromCoord("work", new Coord(1, 1));
        var leg = PopulationUtils.createLeg("car");
        plan.addActivity(home);
        plan.addLeg(leg);
        plan.addActivity(work);
        var charger = mock(Charger.class);
        when(charger.getId()).thenReturn(Id.create("charger", Charger.class));
        var chargingPlan = new ChargingPlan();
        chargingPlan.addChargingActivity(new ChargingPlanActivity(0, 0, charger.getId(), UniformChargingTariff.ID, false));
        chargingPlan.addChargingActivity(new ChargingPlanActivity(1, 1, charger.getId(), UniformChargingTariff.ID, false));
        chargingPlan.addChargingActivity(new ChargingPlanActivity(1, 120.0, charger.getId(), UniformChargingTariff.ID, false));
        ChargingPlans.get(plan).addChargingPlan(chargingPlan);
        var finder = mock(ChargingSlotFinder.class);
        when(finder.findActivityBased(person, plan))
                .thenReturn(List.of(new ChargingSlotFinder.ActivityBasedCandidate(work, work)));
        when(finder.findLegBased(person, plan))
                .thenReturn(List.of(new ChargingSlotFinder.LegBasedCandidate(leg, work)));
        var infrastructure = mock(ChargingInfrastructure.class);
        var chargerMap = ImmutableMap.of(charger.getId(), charger);
        when(infrastructure.getChargers()).thenReturn(chargerMap);

        var slots = new StrategicChargingSlotProvider(infrastructure, finder, new StrategicChargingSlotFactory(), Optional.empty())
                .findSlots(person, plan, mock(ElectricVehicle.class));

        assertEquals(2, slots.size());
        assertEquals(chargingPlan.getChargingActivities().get(1), ((HasChargingPlanActivity) slots.get(0)).getChargingPlanActivity());
        assertEquals(chargingPlan.getChargingActivities().get(2), ((HasChargingPlanActivity) slots.get(1)).getChargingPlanActivity());
        assertSame(work, slots.get(0).getStartActivity());
        assertSame(leg, slots.get(1).getLeg());
    }
}
