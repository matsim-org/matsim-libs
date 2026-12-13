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
feasible by the planner. Unplanned recovery sessions without a daily target use
myopic full charging.

At a daily charging decision, actual arrival energy is compared with the forecast.
If they differ, only the remaining charging opportunities are reoptimized, using
the customer's stored travel-consumption and availability forecasts. Forecasts
are copied and serialized with daily power information. Legacy daily plans without
forecasts continue using their stored targets until regenerated.

Departure estimates are queried at dispatch time through `ChargingAgentContext`,
not cached when the strategy is constructed. Daily planning bounds departures
by its planning horizon. Myopic planning requires a defined departure and does
not substitute that horizon for an undefined estimate.

Myopic optimization is deferred to the first actual power query, after arrival
energy has been applied. It obtains the live battery charge, compatible charging
power, selected tariff's energy prices, and departure estimate through
`ChargingAgentContext`. It selects the cheapest grid-aligned charging intervals
and may use fractional power in the final selected interval. The resulting local
schedule is cached for that session; it is not continuously reoptimized as the
battery or plan changes. A defined departure estimate is required; no planning
horizon is substituted for an undefined estimate. This minimizes energy prices,
not the session's duration, use or reservation fees.

For `minmax`, set useful lower/upper SoC bounds in stored power information;
the defaults leave a battery between zero and full idle. Export respects the
vehicle and per-plug feeding limits. A `replay` schedule uses absolute simulation
times with breakpoints aligned to `chargeTimeStep`. Both keep unplugging under
the within-day engine's control, including idle gaps.

Custom tariff sources may implement `ManagedChargingTariff` to provide an
explicitly managed charging service. Daily/myopic dispatch delegates such a session
through the package-private `ChargingStrategyResolver`, supplying only the desired
departure energy and a live departure-time callback, not the remaining itinerary.
Targets must be resolved at dispatch, not while merely queueing. This is a tariff
capability, not an inference from its ID. No built-in operator is installed here.
Daily planning respects the service's advertised charging-power bound; that is
not a reservation of shared capacity or a guarantee of delivery. It uses the
customer tariff's per-kWh prices, not a full optimization of session, blocking
or reservation fees; billing still applies the full cost model.

Unknown `sevc:powerStrategy` values fail during innovation. Separately,
`ignoreMissingPowerStrategy` controls execution of a stored plan whose strategy
is no longer installed: by default it falls back to `default`; set it to `false`
to fail instead. Custom strategies can be registered with
`PowerStrategiesModule.bindPowerStrategy(binder, name)`.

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
| Config-based | Add a `tariff` parameter set with a unique `tariffName`; assign it using `StrategicChargingUtils.addTariff(charger, name)`. Optional tariff subscriptions restrict eligible persons. |

**Compatibility note:** the current config-based implementation spells its
charger attribute `sevc:tarrifs`, not `sevc:tariffs`. Prefer the helper above rather
than writing the raw key. This is an implementation typo, not a recommended new
naming convention; it has not been renamed here.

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

Billing applies the selected tariff's full cost model. Energy billing includes the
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

- `maximumFeedingPower_W` (*Double*, optional): finite nonnegative export capability in watts. `0` disables feeding. If absent, the legacy charging-power-based approximation is used. See the EV overview for interaction with per-plug limits.

Battery capacity, initial energy, and compatible charger types are configured
through the core EV fleet/vehicle attributes, not through SEVC tariff or power
strategy attributes. Use `ElectricFleetUtils` for those attributes.
