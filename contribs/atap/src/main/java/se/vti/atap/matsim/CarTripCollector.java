package se.vti.atap.matsim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.PersonArrivalEvent;
import org.matsim.api.core.v01.events.PersonDepartureEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.events.handler.BasicEventHandler;

/**
 * Collects the completed car trips (departure and arrival time) per person from
 * an event stream, mobsim or emulated. Thread-safe, because the emulation
 * delivers events from several threads (events of one person always come from
 * one thread, in order).
 */
class CarTripCollector implements BasicEventHandler {

	record TripTimes(double departure_s, double arrival_s) {
		double travelTime_s() {
			return this.arrival_s - this.departure_s;
		}
	}

	private final Map<Id<Person>, List<TripTimes>> personId2trips = new LinkedHashMap<>();

	private final Map<Id<Person>, Double> openDepartures = new LinkedHashMap<>();

	private int stuckCnt = 0;

	@Override
	public synchronized void handleEvent(final Event event) {
		if (event instanceof PersonDepartureEvent e && TransportMode.car.equals(e.getLegMode())) {
			this.openDepartures.put(e.getPersonId(), e.getTime());
		} else if (event instanceof PersonArrivalEvent e && TransportMode.car.equals(e.getLegMode())) {
			final Double departure_s = this.openDepartures.remove(e.getPersonId());
			if (departure_s != null) {
				this.personId2trips.computeIfAbsent(e.getPersonId(), id -> new ArrayList<>())
						.add(new TripTimes(departure_s, e.getTime()));
			}
		} else if (event instanceof PersonStuckEvent) {
			this.stuckCnt++;
		}
	}

	@Override
	public synchronized void reset(final int iteration) {
		this.clear();
	}

	synchronized void clear() {
		this.personId2trips.clear();
		this.openDepartures.clear();
		this.stuckCnt = 0;
	}

	synchronized Map<Id<Person>, List<TripTimes>> getPersonId2trips() {
		return new LinkedHashMap<>(this.personId2trips);
	}

	synchronized int getStuckCnt() {
		return this.stuckCnt;
	}
}
