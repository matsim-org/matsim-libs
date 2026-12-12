package org.matsim.contrib.ev.strategic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.ev.EvUnits;
import org.matsim.contrib.ev.charging.TimeSequence;
import org.matsim.contrib.ev.infrastructure.Charger;
import org.matsim.contrib.ev.infrastructure.ChargerSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.reservation.ChargerReservability;
import org.matsim.contrib.ev.strategic.StrategicChargingConfigGroup.AlternativeSearchStrategy;
import org.matsim.contrib.ev.strategic.plan.ChargingPlans;
import org.matsim.contrib.ev.strategic.plan.ChargingPlansConverter;
import org.matsim.contrib.ev.strategic.replanning.innovator.RandomChargingPlanInnovator;
import org.matsim.contrib.ev.strategic.replanning.innovator.chargers.MinimalCostChargerSelector;
import org.matsim.contrib.ev.strategic.reservation.StrategicChargingReservationEngine;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffRegistry;
import org.matsim.contrib.ev.strategic.tariff.ChargingTariffSource;
import org.matsim.contrib.ev.strategic.tariff.attribute_based.AttributeBasedChargingTariff;
import org.matsim.contrib.ev.strategic.tariff.uniform.UniformChargingTariffParameters;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder;
import org.matsim.contrib.ev.strategic.utils.TestScenarioBuilder.TestScenario;
import org.matsim.contrib.ev.withinday.WithinDayEvConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.population.io.PopulationReader;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.testcases.MatsimTestUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class StrategicChargingTest {
	@RegisterExtension
	public MatsimTestUtils utils = new MatsimTestUtils();

	@Test
	public void testChargingAtActivity() {
		TestScenario scenario = new TestScenarioBuilder(utils) //
			.enableStrategicCharging(1) //
			.addWorkCharger(8, 8, 1, 1.0, "default") //
			.setElectricVehicleRange(10000.0) //
			.addPerson("person", 0.5) // SoC goes to zero after leaving from work
			.addActivity("home", 0, 0, 10.0 * 3600.0) //
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			.build();

		StrategicChargingConfigGroup config = StrategicChargingConfigGroup.get(scenario.config());
		config.addParameterSet(new UniformChargingTariffParameters());
		config.setScoreTrackingInterval(1);
		config.getScoringParameters().setZeroSoc(-1000.0); // incentivize agent to charge at work
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setActivityInclusionProbability(1.0);

		// motivate agent to charge at activity
		config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);

		Controler controller = scenario.controller();
		controller.run();

		assertEquals(1, scenario.tracker().startChargingProcessEvents.size());
		assertEquals(1, scenario.tracker().finishChargingProcessEvents.size());
		assertEquals(0, scenario.tracker().abortCharingProcessEvents.size());

		assertEquals(1, scenario.tracker().startChargingAttemptEvents.size());
		assertEquals(0, scenario.tracker().updateChargingAttemptEvents.size());
		assertEquals(1, scenario.tracker().finishChargingAttemptEvents.size());
		assertEquals(0, scenario.tracker().abortCharingAttemptEvents.size());

		assertFalse(scenario.tracker().startChargingAttemptEvents.getFirst().isEnroute());

		assertEquals(1, scenario.tracker().chargingStartEvents.size());
		assertEquals(1, scenario.tracker().chargingEndEvents.size());

		// test output of charging plans
		Config outputConfig = ConfigUtils.createConfig();
		Scenario ouptutScenario = ScenarioUtils.createScenario(outputConfig);

		PopulationReader reader = new PopulationReader(ouptutScenario);
		reader.putAttributeConverter(ChargingPlans.class, new ChargingPlansConverter(Collections.emptyMap()));
		reader.readFile(utils.getOutputDirectory() + "/output_plans.xml.gz");

		Object value = ouptutScenario.getPopulation().getPersons().values().iterator().next().getSelectedPlan()
			.getAttributes().getAttribute(ChargingPlans.ATTRIBUTE);

		assertTrue(value != null);
		assertTrue(value instanceof ChargingPlans);
	}

	@Test
	public void testChargingPrice() {
		TestScenario scenario = new TestScenarioBuilder(utils) //
			.enableStrategicCharging(1) //
			.addWorkCharger(8, 8, 1, 0.1, "default") // avoid filling the battery during work
			.setElectricVehicleRange(10000.0) //
			.addPerson("person", 0.5) //
			.addActivity("home", 0, 0, 10.0 * 3600.0) //
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			.build();

		StrategicChargingConfigGroup config = StrategicChargingConfigGroup.get(scenario.config());
		config.getScoringParameters().setZeroSoc(-1000.0);
		config.getScoringParameters().setCost(-2.0);
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setActivityInclusionProbability(1.0);
		config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);

		double pricePerKWh = 0.5;
		UniformChargingTariffParameters costs = new UniformChargingTariffParameters();
		costs.setChargingPrice_kWh(TimeSequence.of(pricePerKWh));
		config.addParameterSet(costs);

		scenario.controller().run();

		assertEquals(1, scenario.tracker().chargingStartEvents.size());
		assertEquals(1, scenario.tracker().chargingEndEvents.size());
		assertEquals(0, scenario.tracker().abortCharingProcessEvents.size());

		double chargedEnergy = scenario.tracker().chargingEndEvents.getFirst().getCharge()
			- scenario.tracker().chargingStartEvents.getFirst().getCharge();
		assertTrue(chargedEnergy > 0.0);
		double expectedCost = EvUnits.J_to_kWh(chargedEnergy) * pricePerKWh;
		Person person = scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("person"));
		assertEquals(expectedCost * config.getScoringParameters().getCost(),
			ChargingPlans.get(person.getSelectedPlan()).getSelectedPlan().getScore(), 1e-10);
	}

	@Test
	public void testChargingEnroute() {
		TestScenario scenario = new TestScenarioBuilder(utils) //
			.enableStrategicCharging(1) //
			.addPublicCharger("charger", 6, 6, 1, 1.0, "default") //
			.setElectricVehicleRange(10000.0) //
			.addPerson("person", 0.5) // SoC goes to zero after leaving from work
			.addActivity("home", 0, 0, 10.0 * 3600.0) //
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			.build();

		StrategicChargingConfigGroup config = StrategicChargingConfigGroup.get(scenario.config());
		config.addParameterSet(new UniformChargingTariffParameters());
		config.getScoringParameters().setZeroSoc(-1000.0); // incentivize agent to charge
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setLegInclusionProbability(1.0);

		// motivate agent to charge enroute (both on way there and back)
		config.setMaximumActivityChargingDuration(0.0);
		config.setMinimumEnrouteDriveTime(0.0);

		// define charging duration
		config.setMinimumEnrouteChargingDuration(1800.0);
		config.setMaximumEnrouteChargingDuration(1800.0);

		Controler controller = scenario.controller();
		controller.run();

		assertEquals(2, scenario.tracker().startChargingProcessEvents.size());
		assertEquals(2, scenario.tracker().finishChargingProcessEvents.size());
		assertEquals(0, scenario.tracker().abortCharingProcessEvents.size());

		assertEquals(2, scenario.tracker().startChargingAttemptEvents.size());
		assertEquals(0, scenario.tracker().updateChargingAttemptEvents.size());
		assertEquals(2, scenario.tracker().finishChargingAttemptEvents.size());
		assertEquals(0, scenario.tracker().abortCharingAttemptEvents.size());

		assertTrue(scenario.tracker().startChargingAttemptEvents.getFirst().isEnroute());

		assertEquals(2, scenario.tracker().chargingStartEvents.size());
		assertEquals(2, scenario.tracker().chargingEndEvents.size());
	}

	@Test
	public void testCriticalCharging() {
		TestScenario scenario = new TestScenarioBuilder(utils) //
			.enableStrategicCharging(0) //
			.addPublicCharger("charger", 2, 2, 1, 1.0, "default") //
			.setElectricVehicleRange(10000.0) //
			.addPerson("person", 0.5) // SoC goes to zero after leaving from work
			.addActivity("home", 0, 0, 10.0 * 3600.0) //
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			.build();

		WithinDayEvConfigGroup wdConfig = WithinDayEvConfigGroup.get(scenario.config());
		wdConfig.setAllowSpoantaneousCharging(true);

		StrategicChargingConfigGroup config = StrategicChargingConfigGroup.get(scenario.config());
		config.addParameterSet(new UniformChargingTariffParameters());
		config.getScoringParameters().setZeroSoc(-1000.0); // incentivize agent to charge

		// disallow enroute and activity charging
		config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);
		config.setMinimumActivityChargingDuration(Double.POSITIVE_INFINITY);

		// set critical soc
		scenario.scenario().getPopulation().getPersons().get(Id.createPersonId("person")).getAttributes()
			.putAttribute(CriticalAlternativeProvider.CRITICAL_SOC_PERSON_ATTRIBUTE, 0.1);

		Controler controller = scenario.controller();
		controller.run();

		assertEquals(1, scenario.tracker().startChargingProcessEvents.size());
		assertEquals(1, scenario.tracker().finishChargingProcessEvents.size());
		assertEquals(0, scenario.tracker().abortCharingProcessEvents.size());

		assertEquals(1, scenario.tracker().startChargingAttemptEvents.size());
		assertEquals(0, scenario.tracker().updateChargingAttemptEvents.size());
		assertEquals(1, scenario.tracker().finishChargingAttemptEvents.size());
		assertEquals(0, scenario.tracker().abortCharingAttemptEvents.size());

		assertTrue(scenario.tracker().startChargingAttemptEvents.getFirst().isEnroute());

		assertEquals(1, scenario.tracker().chargingStartEvents.size());
		assertEquals(1, scenario.tracker().chargingEndEvents.size());
	}

	@Test
	public void testMinimalCostChargerSelector() throws Exception {
		TestScenario scenario = new TestScenarioBuilder(utils) //
			.enableStrategicCharging(1) //
			.addPublicCharger("chargerA", 8, 8, 1, 1.0, "default") //
			.addPublicCharger("chargerB", 8, 8, 1, 1.0, "default") //
			.setElectricVehicleRange(10000.0) //
			.addPerson("person", 0.5) // SoC goes to zero after leaving from work
			.addActivity("home", 0, 0, 10.0 * 3600.0) //
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			.build();

		StrategicChargingConfigGroup config = StrategicChargingConfigGroup.get(scenario.config());
		config.setScoreTrackingInterval(1);
		config.getScoringParameters().setZeroSoc(-1000.0); // incentivize agent to charge at work
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setActivityInclusionProbability(1.0);

		// motivate agent to charge at activity
		config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);

		// minimize cost
		config.setChargerSelector(MinimalCostChargerSelector.NAME);

		Controler controller = scenario.controller();

		ChargingInfrastructureSpecification infrastructure = (ChargingInfrastructureSpecification) scenario.scenario()
			.getScenarioElement("infrastructure");
		for (ChargerSpecification charger : infrastructure.getChargerSpecifications().values()) {
			var tariff = new AttributeBasedChargingTariff.TariffData();
			tariff.costPerUse = charger.getId().toString().endsWith("chargerA") ? 100.0 : 0.0;
			AttributeBasedChargingTariff.setTariff(charger, tariff);
		}

		controller.run();

		assertEquals(1, scenario.tracker().chargingStartEvents.size());
		assertEquals("charger:publicchargerB",
			scenario.tracker().chargingStartEvents.getFirst().getChargerId().toString());
	}

	@Test
	public void testConstrainedReplanning() {
		TestScenario scenario = new TestScenarioBuilder(utils) //
			.enableStrategicCharging(1) //
			.addWorkCharger(8, 8, 1, 1.0, "default") //
			.setElectricVehicleRange(10000.0) //
			.addPerson("person", 0.5) // SoC goes to zero after leaving from work
			.addActivity("home", 0, 0, 10.0 * 3600.0) //
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			.build();

		StrategicChargingConfigGroup config = StrategicChargingConfigGroup.get(scenario.config());
		config.addParameterSet(new UniformChargingTariffParameters());
		config.setScoreTrackingInterval(1);
		config.getScoringParameters().setZeroSoc(-1000.0); // incentivize agent to charge at work

		// very infrequent
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setActivityInclusionProbability(0.1);

		// but constrained
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setConstraintIterations(1000);

		// motivate agent to charge at activity
		config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);

		Controler controller = scenario.controller();
		controller.run();

		assertEquals(1, scenario.tracker().chargingStartEvents.size());
	}

	@Test
	public void testPriorityForAdvanceReservation() {
		/*
		 * Here we have two persons with the same charging demand. Usually, personA
		 * would arrive earlier than personB and thus occupy the charger. However,
		 * personB has advance reservation enabled, so the priority is inversed!
		 */
		TestScenario scenario = new TestScenarioBuilder(utils) //
			.enableStrategicCharging(1) //
			.addWorkCharger(8, 8, 1, 1.0, "default") //
			.setElectricVehicleRange(10000.0) //
			//
			.addPerson("personA", 0.5) // SoC goes to zero after leaving from work
			.addActivity("home", 0, 0, 10.0 * 3600.0) //
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			//
			.addPerson("personB", 0.5) // SoC goes to zero after leaving from work
			.addActivity("home", 0, 0, 10.0 * 3600.0 + 60.0) // a bit later
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			.build();

		StrategicChargingConfigGroup config = StrategicChargingConfigGroup.get(scenario.config());
		config.addParameterSet(new UniformChargingTariffParameters());
		config.setOnlineSearchStrategy(AlternativeSearchStrategy.ReservationBased);
		config.setScoreTrackingInterval(1);
		config.getScoringParameters().setZeroSoc(-1000.0); // incentivize agent to charge at work
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setActivityInclusionProbability(1.0);

		// only for persons with a slack set
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setReservationProbability(1.0);

		// motivate agent to charge at activity
		config.setMinimumEnrouteDriveTime(Double.POSITIVE_INFINITY);

		Controler controller = scenario.controller();

		ChargingInfrastructureSpecification infrastructure = (ChargingInfrastructureSpecification) scenario
			.scenario().getScenarioElement("infrastructure");
		for (ChargerSpecification charger : infrastructure.getChargerSpecifications().values()) {
			ChargerReservability.setReservable(charger, true);
		}

		Person personB = controller.getScenario().getPopulation().getPersons()
			.get(Id.createPersonId("personB"));
		StrategicChargingReservationEngine.setReservationSlack(personB, 7200.0);

		controller.run();

		assertEquals(1, scenario.tracker().chargingStartEvents.size());
		assertEquals("personB", scenario.tracker().chargingStartEvents.getLast().getVehicleId().toString());
	}

	@Test
	public void testActivityRetention() {
		TestScenario scenario = new TestScenarioBuilder(utils) //
			.enableStrategicCharging(5) //
			.addWorkCharger(8, 8, 1, 1.0, "default") //
			.setElectricVehicleRange(10000.0) //
			.addPerson("person", 0.5) // SoC goes to zero after leaving from work
			.addActivity("home", 0, 0, 10.0 * 3600.0) //
			.addActivity("work", 8, 8, 18.0 * 3600.0) //
			.addActivity("home", 0, 0) //
			.build();

		StrategicChargingConfigGroup config = StrategicChargingConfigGroup.get(scenario.config());
		config.addParameterSet(new UniformChargingTariffParameters());
		config.setScoreTrackingInterval(1);
		config.getScoringParameters().setZeroSoc(-1000.0); // incentivize agent to charge at work

		// always innovate
		config.setSelectionProbability(0.0);

		// frequent
		((RandomChargingPlanInnovator.Parameters) config.getInnovationParameters())
			.setRetentionProbability(0.9);

		Controler controller = scenario.controller();
		controller.run();

		assertEquals(1, scenario.tracker().chargingStartEvents.size());
	}
}
