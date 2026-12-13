package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlansConverter;
import org.matsim.contrib.ev.strategic.power.ReplayPowerStrategy;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;

import com.fasterxml.jackson.databind.ObjectMapper;

public class ChargingPlansConverterTest {
    @Test
    public void testChargingPlansConverterWithPowerSchedule() throws Exception {
        ChargingPlans chargingPlans = new ChargingPlans();

        ChargingPlan chargingPlan = new ChargingPlan();
        chargingPlans.addChargingPlan(chargingPlan);

        TimeSequence<Double> powerSchedule = TimeSequence.<Double>builder(0.0)
                .breakpoint(32400.0, 7200.0)
                .breakpoint(36000.0, 0.0)
                .breakpoint(46800.0, 3600.0)
                .breakpoint(54000.0, 0.0)
                .build();

        ReplayPowerStrategy.Information information = new ReplayPowerStrategy.Information();
        information.schedule_W = powerSchedule;
        chargingPlan.setPowerInformation(information);

        ChargingPlanActivity activity = new ChargingPlanActivity(5, 6, Id.create("charger", Charger.class), UniformChargingTariff.ID, false);
        chargingPlan.addChargingActivity(activity);
        chargingPlan.addChargingActivity(new ChargingPlanActivity(7, 600.0, Id.create("enroute", Charger.class), UniformChargingTariff.ID, true));

        ChargingPlansConverter converter = new ChargingPlansConverter(Collections.singletonMap(ReplayPowerStrategy.NAME, ReplayPowerStrategy.Information.class));
        String representation = converter.convertToString(chargingPlans);
        var serializedPlan = new ObjectMapper().readTree(representation).get("plans").get(0);
        String expectedPower = "0.0;32400.0=7200.0;36000.0=0.0;46800.0=3600.0;54000.0=0.0";
        assertEquals(expectedPower, serializedPlan.get("power").get("schedule_W").textValue());

        ChargingPlans restored = converter.convert(representation);
        var restoredActivities = restored.getChargingPlans().get(0).getChargingActivities();
        assertEquals(2, restoredActivities.size());
        ChargingPlanActivity restoredActivity = restoredActivities.get(0);
        assertEquals(5, restoredActivity.getStartActivityIndex());
        assertEquals(6, restoredActivity.getEndActivityIndex());
        assertEquals("charger", restoredActivity.getChargerId().toString());
        assertEquals(UniformChargingTariff.ID, restoredActivity.getTariffId());
        assertFalse(restoredActivity.isReserved());
        assertFalse(restoredActivity.isEnroute());
        assertEquals(powerSchedule.baseValue(), ((ReplayPowerStrategy.Information) restored.getSelectedPlan().getPowerInformation()).schedule_W.baseValue());
        assertEquals(powerSchedule.breakpoints(), ((ReplayPowerStrategy.Information) restored.getSelectedPlan().getPowerInformation()).schedule_W.breakpoints());

        ChargingPlanActivity restoredEnroute = restoredActivities.get(1);
        assertEquals(7, restoredEnroute.getFollowingActivityIndex());
        assertEquals(600.0, restoredEnroute.getDuration());
        assertEquals("enroute", restoredEnroute.getChargerId().toString());
        assertEquals(UniformChargingTariff.ID, restoredEnroute.getTariffId());
        assertTrue(restoredEnroute.isReserved());
        assertTrue(restoredEnroute.isEnroute());
        assertEquals(powerSchedule.baseValue(), ((ReplayPowerStrategy.Information) restored.getSelectedPlan().getPowerInformation()).schedule_W.baseValue());
        assertEquals(powerSchedule.breakpoints(), ((ReplayPowerStrategy.Information) restored.getSelectedPlan().getPowerInformation()).schedule_W.breakpoints());
    }

    @Test
    public void testLegacyChargingPlansWithoutChargingSlotInformation() {
        // A fixed legacy fixture: neither activity has a powerSchedule property.
        String representation = """
                {
                  "plans": [{
                    "score": 0.0,
                    "activities": [{
                      "startActivityIndex": 5,
                      "endActivityIndex": 6,
                      "followingActivityIndex": -1,
                      "duration": 0.0,
                      "chargerId": "charger",
                      "reserved": false
                    }, {
                      "startActivityIndex": -1,
                      "endActivityIndex": -1,
                      "followingActivityIndex": 7,
                      "duration": 600.0,
                      "chargerId": "enroute",
                      "reserved": true
                    }]
                  }],
                  "selected": 0
                }
                """;

        ChargingPlansConverter converter = new ChargingPlansConverter(Collections.emptyMap());
        ChargingPlans restored = converter.convert(representation);
        var activities = restored.getSelectedPlan().getChargingActivities();
        assertEquals(2, activities.size());
        assertEquals(5, activities.get(0).getStartActivityIndex());
        assertEquals(6, activities.get(0).getEndActivityIndex());
        assertEquals("charger", activities.get(0).getChargerId().toString());
        assertFalse(activities.get(0).isReserved());
        assertNull(restored.getSelectedPlan().getPowerInformation());
        assertEquals(7, activities.get(1).getFollowingActivityIndex());
        assertEquals(600.0, activities.get(1).getDuration());
        assertEquals("enroute", activities.get(1).getChargerId().toString());
        assertTrue(activities.get(1).isReserved());
        assertNull(restored.getSelectedPlan().getPowerInformation());

        // Writing the restored legacy plan and reading it again must retain null schedules.
        ChargingPlans reread = converter.convert(converter.convertToString(restored));
        assertNull(reread.getSelectedPlan().getPowerInformation());
    }
}
