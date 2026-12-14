package org.matsim.dsim.scoring;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Message;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.population.PopulationUtils;
import org.matsim.vehicles.Vehicle;

import java.util.Map;

/**
 * A backpack plan is collecting information about what a person has experienced during the simulation. Over the course
 * of the simulation it produces an experienced plan, which can be used for scoring.
 */
class BackpackPlan {

	private final Plan experiencedPlan;
	private final Map<String, BackpackRouteProvider> providers;

	private BackpackActivity currentActivity;
	private BackpackLeg currentLeg;

	BackpackPlan(Msg msg, Map<String, BackpackRouteProvider> providers) {
		if (msg.actState() != null) {
			currentActivity = new BackpackActivity(msg.actState());
		}
		if (msg.legState() != null) {
			var mode = msg.legState().getMode();
			var provider = providers.get(mode);
			var routeBuilder = provider.get(msg.legState().routeBuilderData());
			var legData = msg.legState().data();
			currentLeg = new BackpackLeg(legData, routeBuilder);
		}
		experiencedPlan = msg.experiencedPlan();
		this.providers = providers;
	}

	BackpackPlan(Map<String, BackpackRouteProvider> providers) {
		this.providers = providers;
		this.experiencedPlan = PopulationUtils.createPlan();
	}

	void handleEvent(Event e) {

		switch (e) {
			case PersonDepartureEvent pde -> handlePersonDeparture(pde);
			case PersonArrivalEvent pae -> handlePersonArrival(pae);
			case ActivityStartEvent ase -> handleActivityStart(ase);
			case ActivityEndEvent aee -> handleActivityEnd(aee);
			case PersonStuckEvent _ -> handleStuck();
			default -> dispatchToBuilders(e);
		}
	}

	private void handlePersonDeparture(PersonDepartureEvent e) {
		if (currentLeg != null)
			throw new IllegalStateException("Agent already performs a leg.");

		var provider = providers.get(e.getLegMode());

		if (provider == null) {
			throw new IllegalStateException("No route builder registered for mode " + e.getLegMode() +
				" an implementation of ExperiencedRouteBuilder interface must be bound for each mode in the simulation.");
		}

		var routeBuilder = provider.get();
		currentLeg = new BackpackLeg(routeBuilder);
		currentLeg.handleEvent(e);
	}

	private void handlePersonArrival(PersonArrivalEvent e) {
		if (currentLeg == null) {
			throw new IllegalStateException("Agent arrives but leg was not started.");
		}

		currentLeg.handleEvent(e);
		var leg = currentLeg.finishLeg();
		experiencedPlan.addLeg(leg);
		currentLeg = null;
	}

	/**
	 * Starts the experienced plan with the agent's first planned activity. This way, agents which never end their first activity still
	 * have an experienced plan.
	 */
	void startWithActivity(Activity plannedActivity) {
		if (currentActivity != null || currentLeg != null || !experiencedPlan.getPlanElements().isEmpty())
			throw new IllegalStateException("Backpack plan was already started.");
		currentActivity = new BackpackActivity(plannedActivity);
	}

	void handleActivityStart(ActivityStartEvent e) {
		if (currentActivity != null) throw new IllegalStateException("Agent already performs an activity.");
		currentActivity = new BackpackActivity();
		currentActivity.handleEvent(e);
	}

	void handleActivityEnd(ActivityEndEvent e) {
		if (currentActivity == null) {
			currentActivity = new BackpackActivity();
		}
		currentActivity.handleEvent(e);
		var act = currentActivity.finishActivity();
		experiencedPlan.addActivity(act);
		currentActivity = null;
	}

	/**
	 * Treats a stuck agent as the events-based scoring of the QSim does ({@code EventsToLegs}, {@code EventsToActivities}): the leg in
	 * progress is not part of the experienced plan. An activity the agent started stays, and is closed when the plan is finished, like the
	 * last activity of any plan. The first activity of a plan, which the agent never left, has no start and stays out.
	 */
	void handleStuck() {
		this.currentLeg = null;
		if (this.currentActivity != null && !this.currentActivity.isStarted()) {
			this.currentActivity = null;
		}
	}

	void dispatchToBuilders(Event e) {
		if (currentLeg != null)
			currentLeg.handleEvent(e);
		if (currentActivity != null)
			currentActivity.handleEvent(e);
	}

	void finishLegAndActivity() {
		if (currentLeg != null) {
			var leg = currentLeg.finishLeg();
			experiencedPlan.addLeg(leg);
			currentLeg = null;
		}
		if (currentActivity != null) {
			var act = currentActivity.finishActivity();
			experiencedPlan.addActivity(act);
			currentActivity = null;
		}
	}

	Plan finishPlan() {
		finishLegAndActivity();
		return experiencedPlan;
	}

	Id<Vehicle> getCurrentVehicle() {
		return currentLeg.getCurrentVehicleId();
	}

	boolean isInVehicle() {
		return currentLeg != null && currentLeg.getCurrentVehicleId() != null;
	}

	Msg toMessage() {
		var actMsg = currentActivity == null ? null : currentActivity.toMessage();
		var legMsg = currentLeg == null ? null : currentLeg.toMessage();
		return new Msg(experiencedPlan, actMsg, legMsg);
	}

	record Msg(Plan experiencedPlan, BackpackActivity.Msg actState,
			   BackpackLeg.Msg legState) implements Message {
	}
}
