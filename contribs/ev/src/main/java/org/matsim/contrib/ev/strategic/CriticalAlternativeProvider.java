package org.matsim.contrib.ev.strategic;

import com.google.common.base.Preconditions;
import com.google.inject.Inject;
import com.google.inject.name.Named;
import jakarta.annotation.Nullable;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.BatteryCharging;
import org.matsim.contrib.ev.discharging.DriveEnergyConsumption;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.strategic.infrastructure.ChargerProvider;
import org.matsim.contrib.ev.strategic.infrastructure.ChargerProvider.ChargerRequest;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffChooser;
import org.matsim.contrib.ev.withinday.ChargingAlternative;
import org.matsim.contrib.ev.withinday.ChargingAlternativeProvider;
import org.matsim.contrib.ev.withinday.ChargingSlot;
import org.matsim.core.mobsim.framework.PlanAgent;
import org.matsim.core.mobsim.qsim.agents.WithinDayAgentUtils;
import org.matsim.core.mobsim.qsim.interfaces.Netsim;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.util.TravelTime;
import org.matsim.vehicles.Vehicle;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * This class is a special case that is implemented optionally in the
 * alternative charger search startegy in strategic electric vehicle charging
 * (SEVC). In particular, it treats the case in which an agent, for every leg
 * using the car, checks whether he might want to charge along the way. We apply
 * a sophisticated logic in which energy consumption along the trip is
 * calculated and the agent tries to charge once it gets clear that a
 * configurable "critical SoC" will be reached. To find a charger, the
 * ChargingProvider logic is used.
 *
 * The critical SoC for an agent must be defined as an agent attribute.
 *
 * @author Sebastian Hörl (sebhoerl), IRT SystemX
 */
public class CriticalAlternativeProvider implements ChargingAlternativeProvider {
	static public final String CRITICAL_SOC_PERSON_ATTRIBUTE = "sevc:criticalSoc";

	private final Network network;
	private final TravelTime travelTime;
	private final ChargerProvider chargerProvider;
	private final double minimumDuration;
	private final Netsim netsim;
	private final ChargingTariffChooser tariffChooser;


	@Inject
	public CriticalAlternativeProvider(Network network, @Named("car") TravelTime travelTime,
	                                   ChargerProvider chargerProvider,
	                                   StrategicChargingConfigGroup config, Netsim netsim, ChargingTariffChooser tariffChooser) {
		this.network = network;
		this.travelTime = travelTime;
		this.chargerProvider = chargerProvider;
		this.minimumDuration = config.getMinimumEnrouteChargingDuration();
		this.netsim = netsim;
		this.tariffChooser = tariffChooser;
	}

	@Override
	@Nullable
	public ChargingAlternative findAlternative(double now, Person person, Plan plan, ElectricVehicle vehicle,
	                                           ChargingSlot slot, List<ChargingAlternative> trace) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void findEnrouteAlternativeAsync(double now, PlanAgent agent, ElectricVehicle electricVehicle,
	                                        @Nullable ChargingSlot slot, Consumer<Optional<ChargingAlternative>> callback) {

		var plan = agent.getCurrentPlan();
		var person = plan.getPerson();
		var leg = (Leg) agent.getCurrentPlanElement();
		var result = findLegAlternative(now, person, plan, leg, electricVehicle, slot);
		callback.accept(Optional.ofNullable(result));
	}

	private ChargingAlternative findLegAlternative(double now, Person person, Plan plan, Leg leg, ElectricVehicle electricVehicle, ChargingSlot slot) {
		Preconditions.checkArgument(slot == null);

		Double criticalSoc = getCriticalSoc(person);
		if (criticalSoc != null) {

			double initialCharge = electricVehicle.getBattery().getCharge();
			double targetCharge = criticalSoc * electricVehicle.getBattery().getCapacity();

			// a priori no additional charge needed right now if zero
			double deltaCharge = Math.max(0.0, targetCharge - initialCharge);

			if (deltaCharge == 0.0) {
				// Can we obtain the vehicle parameter from somewhere here? For time
				// calculation?
				double consumption = calculateConsumption(now, person, leg, electricVehicle, null);
				double finalCharge = initialCharge - consumption;

				// maybe not enough at the end
				deltaCharge = Math.max(0.0, targetCharge - finalCharge);
			}

			if (deltaCharge > 0.0) {
				// we need to charge, otherwise we don't get to the next activity
				BatteryCharging calculator = (BatteryCharging) electricVehicle.getChargingPower();

				Collection<ChargerSpecification> chargers = chargerProvider.findChargers(person, plan,
					new ChargerRequest(leg));

				ChargingAlternative best = null;
				double bestChargingTime = Double.POSITIVE_INFINITY;
				for (ChargerSpecification charger : chargers) {
					double chargingTime = calculator.calcChargingTime(charger, deltaCharge);
					double duration = Math.max(minimumDuration, chargingTime);
					var tariff = tariffChooser.chooseTariff(now, person, electricVehicle, charger, now + duration);
					if (tariff.isPresent() && chargingTime < bestChargingTime) {
						bestChargingTime = chargingTime;
						best = new StrategicChargingAlternative(charger.getId(), duration, tariff.get().getId());
					}
				}
				return best;
			}
		}

		return null;
	}

	@Override
	@Nullable
	public ChargingAlternative findEnrouteAlternative(double now, Person person, Plan plan,
	                                                  ElectricVehicle electricVehicle,
	                                                  @Nullable ChargingSlot slot) {
		Leg leg = (Leg) WithinDayAgentUtils.getCurrentPlanElement(netsim.getAgents().get(person.getId()));
		return findLegAlternative(now, person, plan, leg, electricVehicle, slot);
	}

	private double calculateConsumption(double now, Person person, Leg leg, ElectricVehicle electricVehicle,
	                                    Vehicle vehicle) {
		double consumption = 0.0;

		DriveEnergyConsumption calculator = electricVehicle.getDriveEnergyConsumption();
		for (Id<Link> linkId : ((NetworkRoute) leg.getRoute()).getLinkIds()) {
			Link link = network.getLinks().get(linkId);
			double linkTravelTime = travelTime.getLinkTravelTime(link, now, person, vehicle);

			consumption += calculator.calcEnergyConsumption(link, linkTravelTime, now);
			now += linkTravelTime;
		}

		return consumption;
	}

	/**
	 * Sets the critical SoC for an agent.
	 */
	static public void setCriticalSoC(Person person, double criticalSoc) {
		person.getAttributes().putAttribute(CRITICAL_SOC_PERSON_ATTRIBUTE, criticalSoc);
	}

	/**
	 * Retrieves the critical SoC from an agent.
	 */
	static public Double getCriticalSoc(Person person) {
		return (Double) person.getAttributes().getAttribute(CRITICAL_SOC_PERSON_ATTRIBUTE);
	}
}
