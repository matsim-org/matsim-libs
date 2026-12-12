package org.matsim.contrib.ev.strategic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.plan.ChargingPlan;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlansConverter;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariff;

public class ChargingPlansConverterTest {
    @Test
    public void testChargingPlansConverterWithTariffs() throws Exception {
        ChargingPlans chargingPlans = new ChargingPlans();

        ChargingPlan chargingPlan = new ChargingPlan();
        chargingPlans.addChargingPlan(chargingPlan);

        ChargingPlanActivity activity = new ChargingPlanActivity(5, 6, Id.create("charger", Charger.class), UniformChargingTariff.ID, false);
        chargingPlan.addChargingActivity(activity);
        chargingPlan.addChargingActivity(new ChargingPlanActivity(7, 600.0, Id.create("enroute", Charger.class), UniformChargingTariff.ID, true));

        ChargingPlansConverter converter = new ChargingPlansConverter(Collections.emptyMap());
        String representation = converter.convertToString(chargingPlans);

        ChargingPlans restored = converter.convert(representation);
        var restoredActivities = restored.getChargingPlans().get(0).getChargingActivities();
        assertEquals(2, restoredActivities.size());
        ChargingPlanActivity restoredActivity = restoredActivities.get(0);
        assertEquals(5, restoredActivity.getStartActivityIndex());
        assertEquals(6, restoredActivity.getEndActivityIndex());
        assertEquals("charger", restoredActivity.getChargerId().toString());
        assertFalse(restoredActivity.isReserved());
        assertFalse(restoredActivity.isEnroute());
        assertEquals(UniformChargingTariff.ID, restoredActivity.getTariffId());

        ChargingPlanActivity restoredEnroute = restoredActivities.get(1);
        assertEquals(7, restoredEnroute.getFollowingActivityIndex());
        assertEquals(600.0, restoredEnroute.getDuration());
        assertEquals("enroute", restoredEnroute.getChargerId().toString());
        assertTrue(restoredEnroute.isReserved());
        assertTrue(restoredEnroute.isEnroute());
        assertEquals(UniformChargingTariff.ID, restoredEnroute.getTariffId());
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
