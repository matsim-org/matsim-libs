package org.matsim.contrib.ev.strategic.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.matsim.contrib.ev.strategic.power.PowerInformation;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import jakarta.annotation.Nullable;

/**
 * This class represents a charging plan. It allows to track the score of a
 * charging plan and indicates the individual charging activities that are to be
 * implemented throghout the day.
 * 
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class ChargingPlan {
	@JsonProperty("activities")
	private final List<ChargingPlanActivity> activities = new ArrayList<>();

	@JsonProperty("score")
	private double score = Double.NaN;

	@JsonProperty
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "strategy", visible = true)
	private PowerInformation power = null;

	@Nullable
	@JsonProperty("power")
	public PowerInformation getPowerInformation() {
		return power;
	}

	@JsonProperty("power")
	public void setPowerInformation(@Nullable PowerInformation power) {
		this.power = power;
	}

	public void setScore(double score) {
		this.score = score;
	}

	public double getScore() {
		return score;
	}

	@JsonIgnore
	public List<ChargingPlanActivity> getChargingActivities() {
		return Collections.unmodifiableList(activities);
	}

	public void addChargingActivity(ChargingPlanActivity activity) {
		activities.add(activity);
	}

	ChargingPlan createCopy() {
		ChargingPlan copyPlan = new ChargingPlan();
		copyPlan.setScore(score);

		for (ChargingPlanActivity activity : activities) {
			ChargingPlanActivity copyActivity = activity.createCopy();
			copyPlan.addChargingActivity(copyActivity);
		}

		if (power != null) {
			copyPlan.power = power.copy();
		}

		return copyPlan;
	}
}
