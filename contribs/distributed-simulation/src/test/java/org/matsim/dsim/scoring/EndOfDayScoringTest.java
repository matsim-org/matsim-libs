package org.matsim.dsim.scoring;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.TeleportationArrivalEvent;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scoring.EventsToScore;
import org.matsim.core.scoring.NewScoreAssigner;
import org.matsim.core.scoring.ScoringFunction;
import org.matsim.core.scoring.ScoringFunctionFactory;
import org.matsim.core.scoring.functions.CharyparNagelScoringFunctionFactory;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.dsim.simulation.IterationInformation;
import org.matsim.facilities.ActivityFacility;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EndOfDayScoringTest {

	@Test
	void simpleTrip() {

		var personId = Id.createPersonId("p1");
		var link1 = Id.createLinkId("l1");
		var link2 = Id.createLinkId("l2");

		var population = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		var person = population.getFactory().createPerson(personId);
		population.addPerson(person);

		var network = NetworkUtils.createNetwork();
		var node1 = network.getFactory().createNode(Id.createNodeId("n1"), new Coord(0, 0));
		var node2 = network.getFactory().createNode(Id.createNodeId("n2"), new Coord(1001, 0));
		var node3 = network.getFactory().createNode(Id.createNodeId("n3"), new Coord(2002, 0));
		network.addNode(node1);
		network.addNode(node2);
		network.addNode(node3);
		network.addLink(network.getFactory().createLink(Id.createLinkId(link1), node1, node2));
		network.addLink(network.getFactory().createLink(Id.createLinkId(link2), node2, node3));

		Map<String, BackpackRouteProvider> providers = new HashMap<>();
		providers.put(TransportMode.walk, new BackpackGenericRouteProvider());

		var startFacilityId = Id.create("f1", ActivityFacility.class);
		var backpack = new Backpack(personId, 0, providers);
		backpack.backpackPlan().handleEvent(new ActivityEndEvent(10, personId, link1, startFacilityId, "start", new Coord(0, 0)));
		backpack.backpackPlan().handleEvent(new PersonDepartureEvent(10., personId, link1, "walk", "walk"));
		backpack.backpackPlan().handleEvent(new TeleportationArrivalEvent(25, personId, 339, "walk"));
		backpack.backpackPlan().handleEvent(new PersonArrivalEvent(25, personId, link2, "walk"));
		backpack.backpackPlan().handleEvent(new ActivityStartEvent(25, personId, link2, null, "last", new Coord(1001, 0)));
		backpack.addSpecialScoringEvent(new PersonMoneyEvent(10, personId, -10, "pay", "partner", "ref"));
		backpack.addSpecialScoringEvent(new PersonScoreEvent(10, personId, -100, "special kind"));
		backpack.addSpecialScoringEvent(new PersonStuckEvent(10, personId, link2, "stuckMode", "some reason"));

		// we have collected all the data but not yet scored the plan.
		var plan = backpack.backpackPlan().finishPlan();
		assertNull(plan.getScore());

		NewScoreAssigner newScoreAssigner = (_, _, p) -> assertEquals(personId, p.getId());
		var scoringFunction = new TestScoringFunction();
		ScoringFunctionFactory sff = _ -> scoringFunction;
		var eods = new EndOfDayScoring(population, sff, newScoreAssigner, new IterationInformation());
		var finishedBackpack = new FinishedBackpack(personId, 0, backpack.specialScoringEvents(), plan);
		eods.score(finishedBackpack);

		assertEquals(2, scoringFunction.activities.size());
		assertEquals(1, scoringFunction.legs.size());
		assertEquals(1, scoringFunction.trips.size());
		assertEquals("start", scoringFunction.activities.getFirst().getType());
		assertEquals("last", scoringFunction.activities.getLast().getType());
		assertEquals("walk", scoringFunction.legs.getFirst().getMode());
		// now compare the trip to the individual plan elements
		assertEquals(scoringFunction.activities.getFirst(), scoringFunction.trips.getFirst().getOriginActivity());
		assertEquals(scoringFunction.activities.getLast(), scoringFunction.trips.getFirst().getDestinationActivity());
		assertEquals(1, scoringFunction.trips.getFirst().getTripElements().size());
		assertEquals(scoringFunction.legs.getFirst(), scoringFunction.trips.getFirst().getTripElements().getFirst());
		assertTrue(scoringFunction.isFinished);
		assertTrue(scoringFunction.isStuck);
		assertEquals(-100, scoringFunction.score);
		assertEquals(-10, scoringFunction.money);
	}

	@Test
	void stayHome() {

		var personId = Id.createPersonId("p1");
		var population = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		population.addPerson(population.getFactory().createPerson(personId));

		var backpack = new Backpack(personId, 0, new HashMap<>());
		backpack.backpackPlan().startWithActivity(PopulationUtils.createActivityFromLinkId("home", Id.createLinkId("l1")));
		backpack.addSpecialScoringEvent(new PersonMoneyEvent(10, personId, -10, "pay", "partner", "ref"));
		var plan = backpack.backpackPlan().finishPlan();

		var scoringFunction = new TestScoringFunction();
		var assigned = new ArrayList<Id<?>>();
		NewScoreAssigner newScoreAssigner = (_, _, p) -> assigned.add(p.getId());
		var eods = new EndOfDayScoring(population, _ -> scoringFunction, newScoreAssigner, new IterationInformation());
		eods.score(new FinishedBackpack(personId, 0, backpack.specialScoringEvents(), plan));

		// a single activity is not a trip, so only the special scoring events contribute to the score
		assertEquals(1, plan.getPlanElements().size());
		assertTrue(scoringFunction.activities.isEmpty());
		assertTrue(scoringFunction.legs.isEmpty());
		assertTrue(scoringFunction.trips.isEmpty());
		assertEquals(-10, scoringFunction.money);
		assertTrue(scoringFunction.isFinished);
		assertEquals(List.of(personId), assigned);
	}

	@Test
	void completeDayScoresAsInTheQSim() {
		var home = Id.createLinkId("home");
		var work = Id.createLinkId("work");
		assertScoresAsInTheQSim(List.of(
			new ActivityEndEvent(8 * 3600, PERSON, home, null, "home", null),
			new PersonDepartureEvent(8 * 3600, PERSON, home, "walk", "walk"),
			new TeleportationArrivalEvent(8 * 3600 + 600, PERSON, 800, "walk"),
			new PersonArrivalEvent(8 * 3600 + 600, PERSON, work, "walk"),
			new ActivityStartEvent(8 * 3600 + 600, PERSON, work, null, "work", null),
			new ActivityEndEvent(16 * 3600, PERSON, work, null, "work", null),
			new PersonDepartureEvent(16 * 3600, PERSON, work, "walk", "walk"),
			new TeleportationArrivalEvent(16 * 3600 + 600, PERSON, 800, "walk"),
			new PersonArrivalEvent(16 * 3600 + 600, PERSON, home, "walk"),
			new ActivityStartEvent(16 * 3600 + 600, PERSON, home, null, "home", null)
		));
	}

	/**
	 * The legs and stage activities of the trip the agent did not complete are scored, the leg it is stuck in is not.
	 */
	@Test
	void stuckInATripScoresAsInTheQSim() {
		var home = Id.createLinkId("home");
		var parking = Id.createLinkId("parking");
		assertScoresAsInTheQSim(List.of(
			new ActivityEndEvent(8 * 3600, PERSON, home, null, "home", null),
			new PersonDepartureEvent(8 * 3600, PERSON, home, "walk", "car"),
			new TeleportationArrivalEvent(8 * 3600 + 600, PERSON, 800, "walk"),
			new PersonArrivalEvent(8 * 3600 + 600, PERSON, parking, "walk"),
			new ActivityStartEvent(8 * 3600 + 600, PERSON, parking, null, "car interaction", null),
			new ActivityEndEvent(8 * 3600 + 600, PERSON, parking, null, "car interaction", null),
			new PersonDepartureEvent(8 * 3600 + 600, PERSON, parking, "car", "car"),
			new PersonStuckEvent(36 * 3600, PERSON, parking, "car")
		));
	}

	/**
	 * An agent that is in an activity with an end time when the simulation ends is stuck; the activity is scored like the last one of a day.
	 */
	@Test
	void stuckInAnActivityScoresAsInTheQSim() {
		var home = Id.createLinkId("home");
		var work = Id.createLinkId("work");
		assertScoresAsInTheQSim(List.of(
			new ActivityEndEvent(8 * 3600, PERSON, home, null, "home", null),
			new PersonDepartureEvent(8 * 3600, PERSON, home, "walk", "walk"),
			new TeleportationArrivalEvent(8 * 3600 + 600, PERSON, 800, "walk"),
			new PersonArrivalEvent(8 * 3600 + 600, PERSON, work, "walk"),
			new ActivityStartEvent(8 * 3600 + 600, PERSON, work, null, "work", null),
			new PersonStuckEvent(36 * 3600, PERSON, work, null)
		));
	}

	// created per test: the id caches may be reset between test classes
	private final Id<Person> PERSON = Id.createPersonId("p1");

	/**
	 * Scores the events once with the events-based scoring of the QSim and once through the backpack, as the DSim does.
	 */
	private void assertScoresAsInTheQSim(List<Event> events) {
		var config = ConfigUtils.createConfig();
		config.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams("home").setTypicalDuration(12 * 3600));
		config.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams("work").setTypicalDuration(8 * 3600));
		config.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams("car interaction").setScoringThisActivityAtAll(false));
		var scenario = ScenarioUtils.createScenario(config);
		scenario.getPopulation().addPerson(scenario.getPopulation().getFactory().createPerson(PERSON));
		var scoringFunctionFactory = new CharyparNagelScoringFunctionFactory(scenario);

		var eventsManager = EventsUtils.createEventsManager();
		var eventsToScore = EventsToScore.createWithoutScoreUpdating(scenario, scoringFunctionFactory, eventsManager);
		eventsToScore.beginIteration(0, false);
		eventsManager.initProcessing();
		events.forEach(eventsManager::processEvent);
		eventsManager.finishProcessing();
		eventsToScore.finish();
		double qsim = eventsToScore.getAgentScore(PERSON);

		Map<String, BackpackRouteProvider> providers = Map.of(
			TransportMode.walk, new BackpackGenericRouteProvider(),
			TransportMode.car, new BackpackGenericRouteProvider());
		var backpack = new Backpack(PERSON, 0, providers);
		backpack.backpackPlan().startWithActivity(PopulationUtils.createActivityFromLinkId("home", Id.createLinkId("home")));
		for (var e : events) {
			backpack.backpackPlan().handleEvent(e);
			if (Backpack.isRelevantForScoring(e)) {
				backpack.addSpecialScoringEvent(e);
			}
		}
		var dsim = new double[1];
		new EndOfDayScoring(scenario.getPopulation(), scoringFunctionFactory, (_, sf, _) -> dsim[0] = sf.getScore(), new IterationInformation())
			.score(backpack.finish());

		assertEquals(qsim, dsim[0], 1e-9);
	}

	private static class TestScoringFunction implements ScoringFunction {

		final List<Activity> activities = new ArrayList<>();
		final List<Leg> legs = new ArrayList<>();
		final List<TripStructureUtils.Trip> trips = new ArrayList<>();
		double money = 0;
		double score = 0;
		boolean isStuck = false;
		boolean isFinished = false;

		@Override
		public void handleActivity(Activity activity) {
			activities.add(activity);
		}

		@Override
		public void handleLeg(Leg leg) {
			legs.add(leg);
		}

		@Override
		public void agentStuck(double time) {
			isStuck = true;
		}

		@Override
		public void addMoney(double amount) {
			this.money += amount;
		}

		@Override
		public void addScore(double amount) {
			this.score += amount;
		}

		@Override
		public void finish() {
			isFinished = true;
		}

		@Override
		public double getScore() {
			return 42;
		}

		@Override
		public void handleEvent(Event event) {

		}

		@Override
		public void handleTrip(TripStructureUtils.Trip trip) {
			trips.add(trip);
		}
	}

}
