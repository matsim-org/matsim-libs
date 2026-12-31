package org.matsim.contrib.ev.strategic.replanning.innovator;

import java.util.ArrayList;
import java.util.List;

import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.contrib.ev.charging.BatteryCharging;
import org.matsim.contrib.ev.charging.ChargingPower;
import org.matsim.contrib.ev.discharging.DriveEnergyConsumption;
import org.matsim.contrib.ev.fleet.ElectricFleetSpecification;
import org.matsim.contrib.ev.fleet.ElectricFleetUtils;
import org.matsim.contrib.ev.fleet.ElectricVehicle;
import org.matsim.contrib.ev.fleet.ElectricVehicleSpecification;
import org.matsim.contrib.ev.infrastructure.ChargingInfrastructureSpecification;
import org.matsim.contrib.ev.strategic.PlanEnergyForecast;
import org.matsim.contrib.ev.strategic.StrategicChargingUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;

public class ChargingPlanCalculatorFactory {
    private final double estimationFactor;
    private final double simulationEndTime;
    private final String chargingMode;

    private final TimeInterpretation timeInterpretation;
    private final Network network;
    private final TravelTime travelTime;

    private final ElectricFleetSpecification electricFleetSpecification;
    private final ChargingInfrastructureSpecification chargingInfrastructureSpecification;
    private final DriveEnergyConsumption.Factory driveEnergyConsumptionFactory;
    private final ChargingPower.Factory chargingPowerFactory;

    public ChargingPlanCalculatorFactory(TimeInterpretation timeInterpretation,
            Network network, TravelTime travelTime,
            ElectricFleetSpecification electricFleetSpecification,
            ChargingInfrastructureSpecification chargingInfrastructureSpecification,
            DriveEnergyConsumption.Factory driveEnergyConsumptionFactory, ChargingPower.Factory chargingPowerFactory,
            double estimationFactor, double simulationEndTime, String chargingMode) {
        this.timeInterpretation = timeInterpretation;
        this.network = network;
        this.travelTime = travelTime;

        this.electricFleetSpecification = electricFleetSpecification;
        this.chargingInfrastructureSpecification = chargingInfrastructureSpecification;
        this.driveEnergyConsumptionFactory = driveEnergyConsumptionFactory;
        this.chargingPowerFactory = chargingPowerFactory;

        this.estimationFactor = estimationFactor;
        this.simulationEndTime = simulationEndTime;
        this.chargingMode = chargingMode;
    }

    public ChargingPlanCalculator createCalculator(Plan plan) {
        Person person = plan.getPerson();

        // VEHICLE INFORMATION

        // obtain vehicle information
        ElectricVehicleSpecification electricVehicleSpecification = electricFleetSpecification
                .getVehicleSpecifications()
                .get(VehicleUtils.getVehicleId(person, chargingMode));
        Vehicle vehicle = electricVehicleSpecification.getMatsimVehicle();

        // A private forecasting vehicle keeps mutable model state out of the live fleet.
        ElectricVehicle electricVehicle = ElectricFleetUtils.create(electricVehicleSpecification,
                driveEnergyConsumptionFactory, ev -> (a, b, c) -> 0.0, chargingPowerFactory);

        PlanEnergyForecast forecast = PlanEnergyForecast.calculate(plan, chargingMode, network, travelTime,
                timeInterpretation, vehicle, electricVehicle.getDriveEnergyConsumption(), estimationFactor, simulationEndTime);
        List<Double> consumedEnergy = new ArrayList<>(forecast.startTimes().size());
        for (int i = 0; i < forecast.startTimes().size(); i++) {
            double next = i + 1 < forecast.startTimes().size()
                    ? forecast.consumptionBeforeActivity().get(i + 1) : forecast.totalConsumption();
            consumedEnergy.add(next - forecast.consumptionBeforeActivity().get(i));
        }

        BatteryCharging batteryCharging = (BatteryCharging) electricVehicle.getChargingPower();

        Double maximumSoc = StrategicChargingUtils.getMaximumSoc(vehicle);

        if (maximumSoc == null) {
            maximumSoc = 1.0;
        }

        double maximumEnergy = maximumSoc * electricVehicleSpecification.getBatteryCapacity();

        return new ChargingPlanCalculator(chargingInfrastructureSpecification,
                batteryCharging, simulationEndTime, maximumEnergy,
                consumedEnergy, forecast.startTimes(), forecast.endTimes());
    }
}
