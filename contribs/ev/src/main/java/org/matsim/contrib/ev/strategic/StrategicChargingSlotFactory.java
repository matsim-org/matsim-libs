package org.matsim.contrib.ev.strategic;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.strategic.plan.ChargingPlanActivity;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.HasChargingTariff;
import org.matsim.contrib.ev.withinday.ChargingAlternative;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.contrib.ev.withinday.ChargingSlotFactory;
import org.matsim.contrib.ev.withinday.DefaultActivityBasedChargingSlot;
import org.matsim.contrib.ev.withinday.DefaultLegBasedChargingSlot;

import com.google.common.base.Preconditions;

/** Preserves planned opportunity identity while tracking the live attempt's tariff. */
public class StrategicChargingSlotFactory implements ChargingSlotFactory {
    public ChargingSlot createLegBased(Leg leg, double duration, Charger charger,
            ChargingPlanActivity chargingPlanActivity) {
        return new LegBasedSlot(leg, duration, charger, chargingPlanActivity);
    }

    @Override
    public ChargingSlot createLegBased(Leg leg, double duration, Charger charger, ChargingSlot initial,
            ChargingAlternative alternative) {
        ChargingPlanActivity chargingPlanActivity = getChargingPlanActivity(initial);
        return new LegBasedSlot(leg, duration, charger, chargingPlanActivity, getTariff(charger, initial, alternative));
    }

    public ChargingSlot createActivityBased(Activity startActivity, Activity endActivity, Charger charger,
            ChargingPlanActivity chargingPlanActivity) {
        return new ActivityBasedSlot(startActivity, endActivity, charger, chargingPlanActivity);
    }

    @Override
    public ChargingSlot createActivityBased(Activity startActivity, Activity endActivity, Charger charger,
            ChargingSlot initial, ChargingAlternative alternative) {
        ChargingPlanActivity chargingPlanActivity = getChargingPlanActivity(initial);
        return new ActivityBasedSlot(startActivity, endActivity, charger, chargingPlanActivity, getTariff(charger, initial, alternative));
    }

    private ChargingPlanActivity getChargingPlanActivity(ChargingSlot initial) {
        return initial == null ? null : ((HasChargingPlanActivity) initial).getChargingPlanActivity();
    }

    private Id<ChargingTariff> getTariff(Charger charger, ChargingSlot initial, ChargingAlternative alternative) {
        if (alternative != null) {
            return ((HasChargingTariff) alternative).getTariffId();
        } else {
            return ((HasChargingTariff) initial).getTariffId();
        }
    }

    public static interface HasChargingPlanActivity {
        ChargingPlanActivity getChargingPlanActivity();
    }

    public static class ActivityBasedSlot extends DefaultActivityBasedChargingSlot implements HasChargingPlanActivity, HasChargingTariff {
        private final ChargingPlanActivity chargingPlanActivity;
        private final Id<ChargingTariff> tariffId;

        public ActivityBasedSlot(Activity startActivity, Activity endActivity, Charger charger,
                ChargingPlanActivity chargingPlanActivity, Id<ChargingTariff> tariffId) {
            super(startActivity, endActivity, charger);

            this.chargingPlanActivity = chargingPlanActivity;
            this.tariffId = tariffId;
        }

        public ActivityBasedSlot(Activity starActivity, Activity endActivity, Charger charger,
                ChargingPlanActivity chargingPlanActivity) {
            this(starActivity, endActivity, charger, chargingPlanActivity, chargingPlanActivity.getTariffId());
        }

        @Override
        public Id<ChargingTariff> getTariffId() {
            return tariffId;
        }

        @Override
        public ChargingPlanActivity getChargingPlanActivity() {
            return chargingPlanActivity;
        }
    }

    public static class LegBasedSlot extends DefaultLegBasedChargingSlot implements HasChargingPlanActivity, HasChargingTariff {
        private final ChargingPlanActivity chargingPlanActivity;
        private final Id<ChargingTariff> tariffId;

        public LegBasedSlot(Leg leg, double duration, Charger charger, ChargingPlanActivity chargingPlanActivity,
                Id<ChargingTariff> tariffId) {
            super(leg, duration, charger);

            this.chargingPlanActivity = chargingPlanActivity;
            this.tariffId = Preconditions.checkNotNull(tariffId);
        }

        public LegBasedSlot(Leg leg, double duration, Charger charger, ChargingPlanActivity chargingPlanActivity) {
            this(leg, duration, charger, chargingPlanActivity, chargingPlanActivity.getTariffId());
        }

        @Override
        public Id<ChargingTariff> getTariffId() {
            return tariffId;
        }

        @Override
        public ChargingPlanActivity getChargingPlanActivity() {
            return chargingPlanActivity;
        }
    }
}
