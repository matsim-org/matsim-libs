# Strategic electric vehicle charging (SEVC)

See the [EV overview](../../../../../../../../README.md) for WEVC lifecycle,
extension APIs, energy/event conventions, and vehicle/per-plug feeding limits.

## Setup and power strategies

Install `EvModule`, `WithinDayEvModule`, and `StrategicChargingModule`, configure
their config groups, and activate participating persons with
`WithinDayEvUtils.activate(person)`. `StrategicChargingUtils.configure(config)`
prepares SEVC configuration and scoring; replanning can also be configured with
the standalone helpers in that class.

Charging-plan innovation chooses **where and when to plug**. A power strategy
controls **how much power to transfer while plugged**. Choose the strategy used
when generating new charging plans with
`StrategicChargingUtils.setPowerStrategy(person, "daily")` (person attribute
`sevc:powerStrategy`). Existing plans retain their stored power information until
replaced/regenerated.

| Strategy | Behavior |
| --- | --- |
| `default` (also used when no strategy is selected) | Charge up to the vehicle's `wevc:maximumSoc`, default `1.0`. |
| `myopic` | Minimize energy cost within the current session, targeting maximum SoC at the estimated departure. |
| `daily` | Optimize energy acquisition over the day's planned charging opportunities, then use session targets for dispatch. |
| `minmax` | Charge below a lower SoC bound, feed above an upper bound, and otherwise idle. Bounds are stored in power information; newly generated information defaults to `0.0` and `1.0`, not person attributes. |
| `replay` | Replay the `schedule_W` time sequence in stored power information. Newly generated information contains a zero-power schedule; selecting this strategy alone does not supply a useful schedule. |

Daily planning forecasts full-day driving consumption and activity/leg timing
from the plan. It uses a constant charging-power approximation evaluated at the
forecast vehicle's initial SoC, not a fully simulated charging curve throughout
the optimization. It uses minimum SoC/end-SoC requirements and the vehicle's
maximum SoC. The preferred terminal requirement is `sevc:targetSoc` if provided,
otherwise `sevc:minimumEndSoc`, otherwise minimum SoC; it is never lower than an
explicit minimum end-SoC requirement. Infeasible problems progressively relax
the end requirement, then policy bounds, then energy constraints. Execution still
enforces physical battery limits, but an impossible itinerary cannot be made
feasible by the planner. Unplanned
recovery sessions without a daily target use myopic full charging.

Departure estimates are queried at dispatch time through `ChargingAgentContext`,
not cached when the strategy is constructed. Daily planning bounds departures
by its planning horizon. Myopic planning requires a defined departure and does
not substitute that horizon for an undefined estimate.

Unknown `sevc:powerStrategy` values fail during innovation. Separately,
`ignoreMissingPowerStrategy` controls execution of a stored plan whose strategy
is no longer installed: by default it falls back to `default`; set it to `false`
to fail instead. Custom strategies can be registered with
`PowerStrategiesModule.bindPowerStrategy(binder, name, informationType)`.

## Daily/myopic planning with managed V2G sessions

Daily and myopic customers can use V2G without selecting the `v2g` power
strategy. Keep their normal strategy (`daily` or `myopic`), configure a V2G
operator, and enroll the person and participating charger with
`V2GAttributes.setOperator(..., operatorId)`. When a charging opportunity selects
that operator's `v2g:<operatorId>` tariff, dispatch is delegated to the operator.
Ordinary tariffs retain ordinary charging dispatch. Enrollment alone does not
select a tariff, grant charger access, or delegate nonparticipating sessions.

This is an explicit `ManagedChargingTariff` capability, not a tariff-ID naming
convention. The customer planner supplies only the current session's desired
departure energy and estimated departure time. Daily planning derives the target
from the whole-day energy problem; myopic planning requests its usual maximum
SoC. No per-activity V2G departure attribute is required for these delegated
sessions. The legacy `v2g` power strategy has been removed: existing configurations
must select `daily` or `myopic` and select the operator's managed tariff instead.

Daily planning uses the advertised customer tariff and service power limits,
not the operator's wholesale prices or internal trading schedule. Advertised
power is an upper bound, not a reservation of shared fleet capacity. The operator
can trade within a session while respecting the departure agreement and its
safety bands, or charge best-effort if the target cannot be delivered.

Agreements are finalized at the first actual charging tick, after driving energy
has been applied. At subsequent charging decisions, the daily planner compares
actual arrival SoC with its forecast and reoptimizes only the remaining
opportunities when they differ. This can compensate a V2G shortfall at an ordinary
charger, or avoid unnecessary charging after an energy surplus. It retains the
customer's forecasts of future travel consumption and slot times; it neither
reveals the remaining itinerary to the operator nor negotiates future V2G offers.
Forecasts are copied and serialized with daily power information. Legacy daily
plans without forecasts continue using their stored targets until regenerated.

### V2G customer pricing

Each operator sets `minimumProfitMargin` (formerly `profitMargin`) and
`minimumPrice_kWh` (default `0.0`). The margin retains the multiplier convention:
`1.2` requests a 20% markup on positive net grid costs. After each iteration,
the next customer price is the greater of the minimum price and
`minimumProfitMargin * max(0, purchasingCost - feedingRevenue) / netDeliveredEnergy_kWh`.
The price floor may therefore generate more profit than the requested margin;
profitable grid trading reduces the price only as far as this floor. The initial
price is also floored. With no positive net energy delivered, the operator
retains its previous price because a volumetric cost-recovery price cannot be
calculated. Prices remain fixed within an iteration, so the requested margin is
based on the preceding iteration's realized costs, not a guarantee for the next.

### V2G setup example

The following Java fragment assumes an EV/WEVC/SEVC scenario and controller are
already configured, with a charging opportunity at `charger` for `person`.
`StrategicChargingModule` installs V2G support; configure operators in the `v2g`
config group using `v2g:operator` parameter sets:

```java
EvConfigGroup.get(config).setChargeTimeStep(60);
var operator = new V2GOperatorParameters();
operator.setOperatorId("workplace");
operator.setTimestep(300); // multiple of the EV charging interval, in seconds
operator.setMinimumProfitMargin(1.1);
operator.setMinimumPrice_kWh(0.05);
operator.setInitialPrice_kWh(0.10);
operator.setChargingPrice_kWh(TimeSequence.of(0.10)); // grid purchase price
operator.setFeedingPrice_kWh(TimeSequence.readDouble("0.05;43200=0.30;64800=0.05"));
operator.setMaximumChargingPower_kW(TimeSequence.of(100.0));
operator.setMaximumFeedingPower_kW(TimeSequence.of(50.0));
operator.setResolutionAlgorithm(V2GOperatorParameters.ResolutionAlgorithm.Joint);
var v2g = new V2GConfigGroup();
v2g.addOperator(operator);
config.addModule(v2g);

WithinDayEvUtils.activate(person);
StrategicChargingUtils.setPowerStrategy(person, "daily"); // or "myopic"
V2GAttributes.setOperator(person, "workplace");
V2GAttributes.setOperator(charger, "workplace");
V2GAttributes.setMinimumSoc(person, 0.2);
V2GAttributes.setMaximumSoc(person, 0.9);
```

Enrollment makes `v2g:workplace` available to this member/charger pair. The session
is delegated only if that tariff is actually selected; it is not forced by the
fragment. The charger must still be discoverable and accessible under the normal
SEVC search/access rules. See `ManagedChargingIntegrationTest` for a runnable
daily/myopic example under both QSim and single-node DSim.

The operator `timestep` must be a positive multiple of `chargeTimeStep`.
`maximumChargingPower_kW` and `maximumFeedingPower_kW` are independent aggregate
**gross** limits across participating sessions, enforced on each EV tick without
banking unused capacity or netting charging against feeding. Their breakpoints
must align with EV charging ticks. Both default to positive infinity. These are
in **kW**, unlike the vehicle's `maximumFeedingPower_W` and the charger's
per-plug `feedingPlugPower_W`, which are in **W** and must be finite/nonnegative.

`Joint` optimizes sessions together; `Sequential` plans them sequentially.
Both enforce shared limits. Customer safety bands can be overridden with person
attributes `sevc:v2gMinimumSoc` and `sevc:v2gMaximumSoc`; without them, the operator
uses the ordinary minimum SoC and vehicle maximum SoC where provided (otherwise
`0.0` and `1.0`). `sevc:v2gDepartureSoc` is an activity attribute for direct
operator use; daily/myopic delegated sessions provide their own departure target
and do not require it.

## Tariff and V2G analysis

`analysisInterval` in `strategic_charging` controls all tariff/V2G time profiles
(default `900` seconds). It must be a positive, finite multiple of the EV
`chargeTimeStep`. Bins are anchored at simulation time zero, are half-open
`[start, end)`, and do not wrap at midnight. Profiles include zero-valued bins
for registered tariffs/operators through the simulation's last step or last
fully applied charging tick, whichever is later.

The following semicolon-separated CSVs are written automatically:

| File | Location | Rows |
| --- | --- | --- |
| `sevc_charging_tariffs.csv` | Per iteration | One row per attempt in `wevc_charging_attempts.csv`, linked by `person_id`, `vehicle_id`, `process_index`, `attempt_index`. |
| `sevc_tariff_analysis.csv` | Output root, appended per iteration | Total imported/exported energy and customer expenditure per tariff and iteration. |
| `sevc_tariff_time_profiles.csv` | Per iteration | Imported/exported energy and customer expenditure per tariff and analysis interval. |
| `sevc_v2g_cost_time_profiles.csv` | Per iteration | Imported/exported energy, grid purchasing cost and grid feeding revenue per V2G operator, tariff and analysis interval. |

Energy columns are `import_energy_kWh` and `export_energy_kWh`: separate gross,
nonnegative quantities, not net energy. `expenditure_EUR` is always the customer-facing
bill in EUR (assuming tariff prices are specified in EUR), including connection, duration/blocking and
reservation fees. V2G export credits reduce this bill and can make it negative.
Operator-side `purchasing_cost` and `feeding_revenue` appear only in the V2G file;
negative grid prices can make these signed monetary amounts negative.

Time profiles use differences of cumulative tariff bills, with the original
session start retained: connection fees enter the first bin, duration/blocking
fees accrue over their applicable duration, and energy prices follow the realized
power profile. For custom non-additive tariffs this convention assigns changes
in the cumulative bill to the interval in which they arise. The final bin is
reconciled to the actual total bill. Bills are collected before the iteration-end
V2G price update. Already-applied charging ticks are included in full even if
unplugging occurs mid-tick. Reservation fees enter the booking-time bin.

The detail file contains only attempts known to WEVC, including overnight and
whole-day charging. Start/end times describe the attempt, not its energy-transfer
window. Attempts without a charging bill have an empty tariff and zero energy
and expenditure. There are no separate session or reservation rows. Reservation
fees remain included in the global and time-profile expenditure at booking time,
so these totals can exceed the sum of attempt-level expenditure. Likewise, a bill
without a matching WEVC attempt contributes only to the aggregate outputs.

<<<<<<< HEAD
## Plugging-state continuity between iterations

By default, each iteration starts without a remembered plugging state. Set
`propagateChargingState = true` in `strategic_charging` to continue eligible
vehicles that are **actually plugged** at the end of one iteration at the same
charger at the beginning of the next. This is useful when interpreting successive
iterations as consecutive days, rather than independent repetitions of one day.
It also changes initial charger occupancy, not just the vehicle's charging plan.

### Setup

In an otherwise configured EV/WEVC/SEVC run, enable both battery and plugging-state
continuity before starting the controller:

```java
EvConfigGroup.get(config).setInitialSocBehavior(
    EvConfigGroup.InitialSocBehavior.UpdateAfterIteration);
StrategicChargingConfigGroup.get(config).setPropagateChargingState(true);
```
Enabling it requires
`controller.mobsim = qsim` and `ev.initialSocBehavior = UpdateAfterIteration`;
configuration consistency checks reject other combinations. **DSim is not
supported**.
=======
## Charger waiting-time and failure estimation

The optional `strategic.estimation` package learns charger-specific waiting times
and queue-abandonment probabilities between iterations. It provides forecasts for
custom charger selectors, charging-plan innovators, or other consumers through
`ChargerEstimator`. Installing it does **not** change charger selection, scoring,
reservations, or charging/queue behavior automatically.

### Setup and querying

In an otherwise configured EV/WEVC/SEVC run, add the `estimation` parameter set to
`strategic_charging`.

```java
var estimation = new ChargerEstimationParameters();
estimation.setStartTime(0);
estimation.setEndTime(30 * 3600);
estimation.setInterval(900);
estimation.setSmoothingFactor(0.3);
estimation.setMinimumObservations(5);
StrategicChargingConfigGroup.get(config).addParameterSet(estimation);
```

The estimation classes are in
`org.matsim.contrib.ev.strategic.estimation`. Consumers can inject
`ChargerEstimator` and call:

```java
double wait_s = estimator.estimateWaitingTime(chargerId, time);
double failureProbability = estimator.estimateFailureProbability(chargerId, time);
```

Both `time` and the returned waiting time are in **seconds**; failure probability
is in `[0, 1]`. Estimates remain unchanged during Mobsim and are updated at
iteration end for subsequent use. Without a warm start they initially return
zero. Unknown chargers also return zero: this means no learned congestion, not a
guarantee that a charger is available. Estimates are keyed only by charger ID and
time bin, not by person, tariff, connector class or individual plug.

### Observations and learning

- `QueuedAtChargerEvent` records the start of a vehicle's wait.
- `ChargingStartEvent` completes a successful attempt. Its waiting sample is the
  elapsed queue time, or zero if it starts without a preceding queue event.
- `QuitQueueAtChargerEvent` completes a failed attempt. Its elapsed wait does
  **not** enter the waiting-time mean.
- Attempts still queued at iteration end contribute neither a success nor a
  failure; unfinished queue tracking is discarded on reset.

At each iteration end, each charger/bin is updated independently using
`newEstimate = smoothingFactor * observation + (1 - smoothingFactor) * oldEstimate`.
Waiting time requires at least `minimumObservations` successful starts in that
iteration/bin; failure probability requires at least that many completed
attempts. If the respective threshold is not met, its old estimate is retained.

### Output and warm starts

Updated snapshots are written as `sevc_charger_estimation.csv` in the selected
iteration directories. To reuse a snapshot, set `inputFile` to a previous output file and use the same
`startTime`, `endTime` and `interval`: the CSV stores bin indices but no time-grid
metadata and does not resample or check grid compatibility. Missing chargers and
missing bin rows default to zero. Waiting times must be finite and nonnegative,
and probabilities finite and in `[0,1]`. Learning continues from the loaded values;
the file does not restore unfinished queues or observation counts.
>>>>>>> main

## Configuration parameters

A range of configuration options control the generation of new charging plans:

- `minimumActivityChargingDuration` (*Double*, default `900`, seconds): defines the shortest possible activity or chain of activities during which charging may be planned

- `maximumActivityChargingDuration` (*Double*, default `Inf`, seconds): defines the longest possible activity or chain of activities during which charging may be planned

- `minimumEnrouteDriveTime` (*Double*, default `3600`, seconds): defines the shortest possible drive during which enroute charging may be planned

- `minimumEnrouteChargingDuration` (*Double*, default `3600`, seconds): defines the shortest possible charging slot that may be generated enroute

- `maximumEnrouteChargingDuration` (*Double*, default `3600`, seconds): defines the longest possible charging slot that may be generated enroute

- `activityBasedChargerSearchRadius` (*Double*, default `1000`, meters): Euclidean search radius for activity-based charging

- `legBasedChargerSearchRadius` (*Double*, default `1000`, meters): Euclidean search radius for leg-based charging

- `chargerSelector` (*String*, default `Random`): charger selection during innovation; `MinimalCost` selects by estimated charging cost

- `fallbackEndTime` (*Double*, default `108000`, seconds): planning/optimization horizon **only when QSim end time is undefined**. An explicit QSim end time takes precedence. This does not stop the simulation; if it exceeds the fallback, plans/schedules may no longer cover it and a warning is logged once per iteration.

- `ignoreMissingPowerStrategy` (*Boolean*, default `true`): fall back to the default strategy when executing stored power information whose strategy is no longer installed

The following parameters control the selection / innovation process for charging plans:

- `selectionProbability` (*Double*, default `0.8`): defines the frequency with which charging plans are switched rather than newly generated

- `exponentialSelectionBeta` (*Double*, default `0.1`): scaling factor for exponential charging-plan selection

- `selectionStrategy` (*Exponential|Random|Best*, default `Exponential`): defines the way that plans are selected from the plan memory, based on their charging score

- `maximumChargingPlans` (*Integer*, default `4`): size of the charging plan memory

The following parameters control scoring of charging plans:

- `chargingScoreWeight` (*Double*, default `0.0`): defines with which factor the calculated charging score for a plan is fed back into the score of the regular plan

- `scoreTrackingInterval` (*Integer*, default `0`): defines how often detailed information on the scoring process is written out (`0` means never, any other value produces surely an output in the last iteration)

The following parameters control the online search process during the simulation:

- `maximumAlternatives` (*Integer*, default `2`): maximum alternative attempts, excluding the initial attempt, before the search is aborted

- `maximumQueueTime` is configured in `WithinDayEvConfigGroup`, not `StrategicChargingConfigGroup`; it can be overridden with the person's `wevc:maximumQueueTime` attribute.

- `useProactiveOnlineSearch` (*Boolean*, default `true`): defines if agents consider potential alternatives proactively upon starting the leg that leads to a planned charging activity

- `onlineSearchStrategy` (*Naive|OccupancyBased|ReservationBased*, default `Naive`): defines how agents choose alternative chargers

- *Naive*: agents select a random alternative charger 
- *OccupancyBased*: agents select a random alternative charger that has a free spot
- *ReservationBased*: agents select a random alternative charger and reserve it for the planned duration

- `alternativeCacheSize` (*Integer*, default `-1`): `-1` disables precomputed alternatives; otherwise precompute viable alternatives for planned charging activities. Caching requires `maximumAlternatives = 1`.

## Scoring parameters

- `cost` (*Double*, default `-1.0`): weight the monetary cost units incurred from charging

- `waitTime_min` (*Double*, default `0.0`): weight the time waited in a queue for charging

- `detourTime_min` (*Double*, default `0.0`): weighs the travel time reduced by the planned travel time of the base plan. Evaluation is mostly relevant compared to the detour component of another charging plan.

- `detourDistance_km` (*Double*, default `0.0`): weighs the detour distance in kilometres relative to the base plan

- `zeroSoc` (*Double*, default `-100.0`): penalty added when the SoC of the agent drops to zero

- `failedChargingAttempt` (*Double*, default `-10.0`): penalty added when a charging attempt of the agent fails (probably followed by an alternative attempt)

- `failedChargingProcess` (*Double*, default `-100.0`): penalty added when a charging process fails (no new alternative is found)

- `belowMinimumSoc` (*Double*, default `0.0`): penalty added when the SoC of a person falls below an attributable value (see person attributes)

- `belowMinimumEndSoc` (*Double*, default `0.0`): penalty added when the SoC of the person at the end of the simulation is below an attributable value (see person attributes)

- `failedReservation` (*Double*, default `-100.0`): penalty for an unsuccessful reservation

- `targetSoc` (*Double*, default `0.0`): weight applied to the absolute difference between end-of-day SoC and the person's `sevc:targetSoc`

## Tariffs and billing

The former `costs` parameter sets and cost-calculator implementations have been
replaced by `ChargingTariff` and `ChargingTariffSource`. Built-in sources coexist:

| Source | Setup and availability |
| --- | --- |
| Uniform | Add a `uniform_tariff` parameter set to `strategic_charging`; tariff ID `uniform`. Available globally when configured. |
| Attribute-based | Set JSON tariff data on a charger with `AttributeBasedChargingTariff.setTariff(charger, data)`; attribute `sevc:tariff`, tariff ID `attribute_based`. |
| Config-based | Add a `tariff` parameter set with a unique `tariffName`; assign it using `StrategicChargingUtils.addTariff(charger, name)` (attribute `sevc:tariffs`). Optional tariff subscriptions restrict eligible persons. |
| Managed V2G | Configure operators in `v2g`; tariffs `v2g:<operatorId>` are available to enrolled member/charger pairs. |

Uniform/config-based parameters include `chargingPrice_kWh`, `costPerUse`,
`costPerDuration_min`, `costPerBlockingDuration_min`, `blockingDuration_min` (free
period before blocking charges), and `costPerReservation`. All prices/costs
default to zero. Attribute-based `TariffData` exposes the same cost fields.
Time-varying energy prices use `TimeSequence` strings, for example
`"0.30;3600=0.10;7200=0.40"`: price 0.30 before 01:00, 0.10 until 02:00,
then 0.40. Breakpoint times are simulation seconds, prices monetary units/kWh.

For example, after preparing SEVC configuration:

```java
var tariff = new UniformChargingTariffParameters();
tariff.setChargingPrice_kWh(TimeSequence.readDouble("0.30;3600=0.10;7200=0.40"));
StrategicChargingConfigGroup.get(config).addParameterSet(tariff);
```

Charger access and tariff availability are separate checks. The default
`CheapestChargingTariffChooser` compares whole-session costs using a constant
average-power estimate limited by battery headroom and compatible charging power.
It does **not** jointly optimize tariff choice and the subsequent power schedule.
The chosen tariff is stored with the opportunity; online alternatives can replace
it, and execution/billing use the resulting live slot's tariff.

Daily/myopic dispatch uses the package-private `ChargingStrategyResolver` to
delegate selected `ManagedChargingTariff` sessions or construct local dispatch.
Daily energy optimization uses per-kWh prices and advertised managed-service
power, not a full optimization of session, blocking, or reservation fees. Billing
still applies the selected tariff's full cost model. Energy billing includes the
full applied forward tick even if unplugging occurs before its end; see the EV
overview for sign, unit, and event conventions.


## Charger and person attributes

### Chargers

Charger categories narrow the search for viable enroute or activity-based charging opportunities:

- `sevc:facilities` (*String*, optional): Chargers that have this attribute are proposed during charger search when the activity during which an agent wants to charge takes place at one of the listed facilities.

- `sevc:persons` (*String*, optional): Chargers that have this attribute are proposed during charger search when the agent is in the provided list of persons.

- `sevc:public` (*Boolean*, default `false`): By default, all chargers are not public and only found if they fall in one of the previous categories. Only chargers for which is attribute is `true` are provided in a spatial search around the planned enroute or fixed charging activities of an agent, additionally to the categories above.

For public chargers (but, potentially, also for workplace chargers and others) an additional layer of access verification is performed. Each charger can have a list of subscriptions of which a user must have one in order to be allowed to charge:

- `sevc:subscriptions` (*String*, comma-separated, optional): required subscriptions; the person must hold at least one. With no required subscriptions, the charger is accessible to everyone.

Additional attributes:

- `sevc:analysisTypes` (*String*, comma-separated, optional): categories for charger analysis; set with `StrategicChargingUtils.addAnalysisType(...)`.

- `sevc:tariff`: attribute-based JSON tariff data; use `AttributeBasedChargingTariff.setTariff(...)`.

- `sevc:tariffs` (*String*, comma-separated, optional): config-based tariff names; use `StrategicChargingUtils.addTariff(...)`.

- `sevc:v2gOperator`: V2G operator membership; distinct from analysis categories and normal charger access.

- `feedingPlugPower_W`: optional finite nonnegative export limit per plug in watts; defaults to charging plug power. See the EV overview.

### Persons

Activate each participating person using `WithinDayEvUtils.activate(person)`.
The same activation controls within-day charging and SEVC participation.

- `wevc:active` (*Boolean*, default `false`): enables participation in within-day charging and strategic charging replanning/scoring

Further, the person's access to chargers can be defined:

- `sevc:subscriptions` (*String*, comma-separated, optional): a list of subscription that the persons owns. In case a charger requires a subscription, it must be present in the list for the person to be eligible.

Some parameters relevant for the simulation dynamics:

- `sevc:criticalSoc` (*Double*, optional): when configured and spontaneous charging is enabled, predicted SoC below this threshold along a departing leg triggers a search for enroute charging

- `wevc:maximumQueueTime` (*Double*, default from WEVC config): maximum queue time in seconds before searching for an alternative

- `sevc:powerStrategy` (*String*, optional): strategy used when generating new charging plans; see above

Some parameters are relevant for scoring of the charging plans:

- `sevc:minimumSoc` (*Double*, optional): if provided, crossing below this SoC triggers the configurable scoring penalty; also used as a daily planning requirement

- `sevc:minimumEndSoc` (*Double*, optional): if provided, falling below this end-of-day SoC triggers the configurable scoring penalty; also used as a daily planning requirement

- `sevc:targetSoc` (*Double*, optional): target for the absolute end-of-day SoC deviation scoring component; also the daily planner's preferred terminal requirement, bounded below by an explicit `sevc:minimumEndSoc`

### Vehicles

- `wevc:maximumSoc` (*Double*, default `1.0` for default/myopic/daily strategies): maximum charging SoC; set with `WithinDayEvUtils.setMaximumSoc(...)` or `StrategicChargingUtils.setMaximumSoc(...)`.

- `maximumFeedingPower_W` (*Double*, optional): finite nonnegative export capability in watts. `0` disables feeding. If absent, the legacy charging-power-based approximation is used. See the EV overview for interaction with per-plug and operator limits.

Battery capacity, initial energy, and compatible charger types are configured
through the core EV fleet/vehicle attributes, not through SEVC tariff or power
strategy attributes. Use `ElectricFleetUtils` for those attributes.
