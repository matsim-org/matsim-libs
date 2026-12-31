package org.matsim.dsim.scoring;

import com.google.inject.Inject;
import org.matsim.api.core.v01.events.PersonMoneyEvent;
import org.matsim.api.core.v01.events.PersonScoreEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.TripStructureUtils.Trip;
import org.matsim.core.scoring.NewScoreAssigner;
import org.matsim.core.scoring.ScoringFunctionFactory;
import org.matsim.dsim.simulation.IterationInformation;
import org.matsim.dsim.utils.CountedWarning;

import java.util.IdentityHashMap;

/**
 * This class converts between finished backpacks and the {@link org.matsim.core.scoring.ScoringFunction} mechanism. It works on completed experienced
 * plans, as well as collected events which are relevant for scoring ({@link PersonMoneyEvent}, {@link PersonScoreEvent}, {@link PersonStuckEvent}).
 * First collected events are passed to a {@link org.matsim.api.core.v01.population.Person}'s {@link org.matsim.core.scoring.ScoringFunction}.
 * <p>
 * Afterward, the elements of the experienced plan are passed in the order they were experienced, as the events-based scoring of the QSim
 * passes them: {@link org.matsim.core.scoring.ScoringFunction#handleActivity} for every activity the agent started or ended,
 * {@link org.matsim.core.scoring.ScoringFunction#handleLeg} for every leg it completed, and
 * {@link org.matsim.core.scoring.ScoringFunction#handleTrip} for every complete {@link Trip}, just before its destination activity. The plan of
 * a stuck agent ends with the legs and stage activities of the trip it did not complete, or with the activity it was in; these are scored as
 * well.
 * <p>
 * After finishing the scoring function, {@link NewScoreAssigner#assignNewScore} is called.
 */
public class EndOfDayScoring {

	private final ScoringFunctionFactory scoringFunctionFactory;
	private final Population population;
	private final NewScoreAssigner newScoreAssigner;
	private final IterationInformation iterationInformation;

	@Inject
	public EndOfDayScoring(Population population, ScoringFunctionFactory scoringFunctionFactory, NewScoreAssigner newScoreAssigner, IterationInformation iterationInformation) {
		this.scoringFunctionFactory = scoringFunctionFactory;
		this.population = population;
		this.newScoreAssigner = newScoreAssigner;
		this.iterationInformation = iterationInformation;
	}

	public void score(FinishedBackpack backPack) {

		var person = population.getPersons().get(backPack.personId());

		// ignore persons not found in the population.
		if (person == null) {
			CountedWarning.warn("EndOfDayScoring::score", 10, "Person {} not found in population. No scoring is done.", backPack.personId());
			return;
		}

		var scoringFunction = scoringFunctionFactory.createNewScoringFunction(person);

		// replay events relevant for scoring function first
		for (var e : backPack.events()) {
			if (e instanceof PersonMoneyEvent pme) {
				scoringFunction.addMoney(pme.getAmount());
			} else if (e instanceof PersonScoreEvent pse) {
				scoringFunction.addScore(pse.getAmount());
			} else if (e instanceof PersonStuckEvent pse) {
				scoringFunction.agentStuck(pse.getTime());
			}
		}

		// We pass activities and legs as well as trips. The scoring function can decide whether to use it.
		var experiencedPlan = backPack.experiencedPlan();
		var tripsByDestination = new IdentityHashMap<Activity, Trip>();
		for (var trip : TripStructureUtils.getTrips(experiencedPlan)) {
			tripsByDestination.put(trip.getDestinationActivity(), trip);
		}
		for (var e : experiencedPlan.getPlanElements()) {
			if (e instanceof Activity a) {
				// the activity of an agent that stays where it is all day has no times, and produces no events for the QSim's scoring
				if (a.getStartTime().isUndefined() && a.getEndTime().isUndefined()) {
					continue;
				}
				var trip = tripsByDestination.get(a);
				if (trip != null) {
					scoringFunction.handleTrip(trip);
				}
				scoringFunction.handleActivity(a);
			} else if (e instanceof Leg l) {
				scoringFunction.handleLeg(l);
			}
		}

		scoringFunction.finish();

		// directly assign score to person, as this person will not be moved anymore.
		// we can do it this way, without synchronization, as an agent should only be
		// present on one partition at a time. This makes the person data structures
		// contained in the population independent of each other.
		newScoreAssigner.assignNewScore(iterationInformation.iteration(), scoringFunction, person);
	}
}
