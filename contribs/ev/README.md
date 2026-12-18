# EV: Electric Vehicle functionality for MATSim

https://github.com/matsim-org/matsim-libs/pull/3635 introduced two major packages into the `ev` contrib:

- *Within-day electric vehicle charging (WEVC)* provides a comprehensive framework for letting MATSim agents charge during the simulation. It supports planned charging activities and custom logic for changing plans during the day, reacting to occupied chargers, etc. It is a low-level framework that requires code-based configuration.

- *Strategic electric vehicle charging (SEVC)* provides high-level functionality for simulating rich charging behavior of agents. It adds a second replanning layer (with dedicated *charging plans*) on top of MATSim's standard replanning, which optimizes charging decisions (when, where, ...) in an evolutionary way. Charging plans are scored like regular MATSim plans, reacting to zero SoC events, minimum reached SoCs, charging costs, and other components. The package provides rich functionality to analyze in detail the scoring components, define access rules (subscriptions) between persons and chargers, and detailed tariffs for chargers. 

See the [SEVC guide](src/main/java/org/matsim/contrib/ev/strategic/README.md) for
configuration, tariffs, power strategies, and managed V2G setup.

### Power and energy conventions

Charging power is positive when energy enters the vehicle battery and negative
when the vehicle feeds energy back to the infrastructure. Strategy power is in
watts (W); battery energy and `EnergyChargedEvent.energy` are in joules (J).
Tariff energy prices are monetary units per kWh; 1 kWh = 3,600,000 J.

An `EnergyChargedEvent` at time `t` represents the energy applied over
`[t, t + chargeTimeStep)`. The battery is updated immediately. Unplugging during
that interval does not prorate the already-applied energy, and energy billing
includes the full applied tick. Plug-duration charges still use the session's
actual duration.

### Charger feeding power

The optional charger attribute `feedingPlugPower_W` defines the maximum feeding
power **per plug**, in watts, as a finite nonnegative number. If absent, it defaults
to the charging plug power; `0` disables feeding. For example, inside a charger's
`<attributes>` element:

```xml
<attribute name="feedingPlugPower_W" class="java.lang.Double">7400.0</attribute>
```

`DefaultChargerPower` applies this limit to received energy each charging tick.
`V2GOperator` also respects it when planning and dispatching, together with the
vehicle power limit and the operator's aggregate feeding limit.

### Vehicle feeding power

The optional **vehicle** attribute `maximumFeedingPower_W` defines a finite,
nonnegative maximum export power in watts; `0` disables feeding without affecting
charging or traction consumption. Inside the vehicle's `<attributes>` element:

```xml
<attribute name="maximumFeedingPower_W" class="java.lang.Double">7400.0</attribute>
```

Use `ElectricFleetUtils.setMaximumFeedingPower(vehicle, power_W)` to set it in code.
If absent, feeding retains the legacy approximation based on the vehicle's
`calcChargingPower(charger)`, including any charging-curve and charging-plug limits.
An explicit attribute replaces that approximation and can exceed charging power.
The effective export power is the minimum of the vehicle capability and the
charger's `feedingPlugPower_W`, with any additional infrastructure/operator limits
still applying. Min/max dispatch, V2G planning/recovery/dispatch and the common
charging execution logic enforce these limits, including for custom/replay strategies.

### WEVC: Within-day electric vehicle charging

The core of WEVC is the `WithinDayEvEngine` which manages the charging behavior of agents. The system is based on the concept of *charging slots*. There are *activity-based* charging slots and *leg-based* charging slots. An *activity-based* charging slot is defined by a sequence of (main) activities during which the agent intends to charge. The engine will make sure that the agent drives to the selected charger before starting the first main activity in the sequence, then walks to the main activity, performs the sequence of (or only one) main activities, walks back to the charger, and picks up the vehicle again. The *leg-based* charging slots divert the initially planned leg such that a period of charging is inserted during a specified period.

Internally, *WEVC* works by rewriting the within-day agent plan at specific moments during the simulation. At start-up, all planned charging activities are inserted by the means of *plug* activities to which the engine responds later on. During such an activity, the engine makes the agent try plug his vehicle. If this succeeds, the plan is further rewritten to represent the logic above. For an activity-based charging slot, the return journey to the charger is inserted after the last main activity of the sequence, including an *unplug* activity. During that activity, the agent unplugs the vehicle from the charger and then continues the journey. For leg-based charging slots, the agent enters a *wait* activity after the *plug* activity for a predefined duration and then performs the *unplug*, followed by another diversion to the next main activity.

On top of the planned charging activities, *WEVC* allows to define online behaviors. They define what happens in several cases:

- If a certain queue time is passed at a charger without success, the agent will attempt to charge elsewhere. The engine then makes sure that the *plug* activity is ended, and a new one at dynamically chosen charger is inserted.
- If an agent goes on a leg that leads to / contains a charging slot, an online decision can be made. This is useful, for instance, for simulation behaviors in which the agent checks charger availability on a map and updates his initial choice of charger.
- Optionally (since more time consuming), *spontaneous charging* can be enabled which will allow an agent to dynamically decide when starting any *vehicle leg* whether the agent wants to charge along that leg or not.

Code-wise *WEVC* is based on two main interfaces that need to be implemented:

- The `ChargingSlotProvider` is used to obtain a list of planned charging slots at the beginning of a simulated day. A `ChargingSlot` consists of a *start activity*, an *end activity*, and a *charger* for activity-based charging, and a *leg*, a *charger*, and a *duration* for leg-based charging. 

- The `ChargingAlternativeProvider` is used for any dynamic decision. In the default case, it provides a new *charger* given a `ChargingSlot`. When updating a leg-based charging slot, also a new duration can be given. For every decision, the trace of all previously visited alternatives in the current search process is given to avoid visiting two chargers twice. For activity-based charging slots *enroute* decisions can be made when approaching the first main activity. In that case, providing a *duration* can also transform an initially activity-based slot into a leg-based charging activity.

#### Power control and extension APIs

`WithinDayChargingStrategyProvider` creates the `ChargingStrategy` and optional
`ChargingListener` for each attempt. The default provider charges up to the
vehicle's `wevc:maximumSoc` (default `1.0`); SEVC installs a provider that uses
the selected charging plan's power strategy and the slot's tariff.

Providers receive a `ChargingAgentContext`, not a simulation-agent interface.
It exposes the runtime `Plan` and `estimateDepartureTime(now)`, reevaluated when
queried without imposing a customer planning horizon. `forAgent(...)` supports
live activity-based and enroute sessions. `forPlan(...)` supports already-connected
activity-based sessions and rejects leg-based slots. A plan-backed context is
planning information, not automatic synchronization with a remote driver's live
state. Enroute estimates follow the plug/wait/unplug lifecycle: `now + duration`
while plugging, the scheduled deadline while waiting, and `now` when unplugging.

Use the injected `ChargingSlotFactory` when constructing/replacing executable
slots, passing the originating slot and alternative where available. In SEVC,
`StrategicChargingSlotFactory` preserves the charging-opportunity reference and
tariff metadata, including tariff updates from online alternatives. Directly
constructing a default slot bypasses this metadata handling.

Both `WithinDayEvEngine` and `DistributedWithinDayEvEngine` use the configured
strategy provider. Smart charging, managed V2G, tariff recovery, overnight and
whole-day sessions have integration coverage under QSim and single-node,
two-partition DSim. Multi-node/MPI parity remains unverified.

#### Events

When following the life cycle of the charging agents, they generate `StartChargingProcessEvent`s when they start a search process. Inside each charging process, multiple `StartChargingAttemptEvent`s can be observed with each *attempt* representing one try to make use of a charger. An *attempt* can either fail which is indicated by a `AbortChargingAttemptEvent`. At that point, either a new decision is made using the `ChargingAlternativeProvider` and a new *attempt* will start, or a `AbortChargingProcessEvent` is raised. In that case, *WEVC* can be configured to let the agent get *stuck* or simply follow the daily plan. In case an online decision is made when approaching a charging slot before the first *attempt*, an `UpdateChargingAttemptEvent` is generate to document the change. A standard event sequence (including the standard `ev` events) is, hence:

```
StartChargingProcessEvent 
> StartChargingAttemptEvent 
> ChargingStartEvent 
> ChargingEndEvent 
> EndChargingAttemptEvent
> EndChargingProcessEvent
```

#### Analysis

*WEVC* provides standard *CSV* analysis output that tracks charging processes and attempts in detail (start time, queue time, plug time, charged energy, ...). Unit and integration tests cover scheduling, power control, and distributed execution scenarios.

#### Usage

To use *WEVC*, add `WithinDayEvModule` to the controller and configure `WithinDayEvConfigGroup`, including the mode covered by charging. Activate each participating person by setting `wevc:active` to `true`, preferably through `WithinDayEvUtils.activate(Person)`.

When implementing `ChargingSlotProvider` and `ChargingAlternativeProvider`, use `ChargingSlotFinder` to identify viable activity-based and leg-based slots along an agent's plan. A viable activity-based slot is a sequence of main activities with a leading and following vehicular leg (or start/end of day) and no intermediate vehicular leg. A viable leg-based slot is any vehicular leg. Both types may conflict, so the finder can remove candidates that conflict with already selected slots of the other type. Examples are available in the within-day tests.

### SEVC: Strategic electric vehicle charging

The purpose of *SEVC* is to provide an easy-to-use and feature-rich package for simulating the charging behavior of the population. The focus lies on different charger types and on exploring how and when persons would use those chargers.

*SEVC* is based on the concept of *charging plans*. Each regular MATSim plan of a *WEVC*-enabled agent contains a memory of such *charging plans*. As in regular MATSim replanning, charging plans can be selected from memory and innovated. For instance, the standard innovation approach in *SEVC* is to randomly select charging slots along the plan of an agent using the `ChargingSlotFinder` and then finding viable chargers (see below). The selection part is handled, as in regular MATSim, on the basis of a *charging score* that is applied to each *charging plan*. The standard selection strategy for the charging plans is a logit-style approach like it is mostly common in regular MATSim. Technically, the selection and innovation of charging plans is triggered by executing the `StrategicChargingReplanningStrategy` that is implemented as a standard replanning strategy of MATSim. 

A charging plan describes the slots that, at some point in time, were used by the agent. For instance, activity-based charging slots are described by indices over the main activities. The `ChargingSlotProvider` of *SEVC* then examines the saved charging slots of the selected charging plan and compares them to the viable slots of the current main plan (in which modes may have changed due to mode choice and other strategies meanwhile). So if a recorded charging slot is still valid for the current plan configuration, it is implemented in the beginning of the day.

During the simulation, everything that has to do with charging is scored separately from regular scoring to establish a *charging score* for the selected *charging plan*. This scoring (see below for the individual components) penalizes reaching zero SoC, reaching a minimum SoC, and other events.

Furthermore, *SEVC* defines a standardized `ChargingAlternativeProvider` which provides alternative chargers if the planned one is already occupied. Configuration can make agents (1) queue naively with a maximum queue time, (2) check occupancy proactively, or (3) reserve the initial (or an alternative) charger when approaching the planned charging activity.

#### Charger selection

When constructing new *charging plan*s, the default approach randomly selects viable charging slot candidates (activity-based and leg-based). For each candidate, a charger needs to be selected. This task is handled by a list of `ChargerProvider`s in *SEVC*. All providers try to find chargers that are close enough to the planned activity/leg and fulfill certain other criteria. For performance reasons, it does not make sense to always test all chargers in the vicinity of every agent. Additionally, it may make sense to only propose specific chargers in certain situations. By default, chargers are provided simultaneously by three strategies in *SEVC*:

- *Person* chargers are assigned to a specific list of persons. They are proposed when a charger for a specific person (by ID) is searched and the charger is close enough to the search location. Set `sevc:persons` using `StrategicChargingUtils.assignChargerPersons()`.
- *Facility* chargers are assigned to a specific list of facilities. The provider examines the facility of the start activity of the slot and finds chargers assigned to it, such as workplace or supermarket chargers. Set `sevc:facilities` using `StrategicChargingUtils.assignChargerFacilities()`.
- *Public* chargers are the most general chargers that are considered by *SEVC*. They are queried using a spatial index based on the search location. They are identified by having their charger attribute `sevc:public` set to `true`.

#### Charger access

*SEVC* provides flexible interfaces to control access to chargers. The default implementation uses *subscriptions*. Chargers without required subscriptions are accessible to everyone; otherwise, the person must hold at least one of the charger's required subscriptions.

Subscriptions are managed per-person and per-charger using the `sevc:subscriptions` attributes, which can also conveniently be set using the respective helper methods in `StrategicChargingUtils`.

#### Charging costs and tariffs

Charging costs are defined through tariffs: globally through a uniform tariff,
per charger through tariff data, or through named tariffs in configuration.
Tariff availability is separate from charger access. The chosen tariff is stored
with the charging opportunity and can be updated by an online alternative.
Daily and myopic power strategies can also delegate a session to a managed
tariff's dispatch service. See the [SEVC tariff and power-strategy guide](src/main/java/org/matsim/contrib/ev/strategic/README.md).

#### Scoring

The charging score tracks various events and observations during a simulation. Via configuration, their individual contribution to the overall charging score can be configured and a detailed analysis covering all scoring components is generated in CSV format. The components are the following:

- Reaching zero SoC
- Reaching a minimum SoC defined as a per-agent attribute
- Observing a SoC at the end of the day that is below a per-person minimum end-of-day SoC
- Charging costs
- Wait/queue duration
- Detour distance and detour travel time compared to a plan without charging
- Experiencing a failed charging attempt
- Experiencing a failed charging process
- Experiencing a failed reservation
- Deviation from a per-person target end-of-day SoC

Other dimensions could be added in the future.

#### Analysis

*SEVC* provides information on the replanning process by writing out the maximum, minimum, mean and selected charging plan scores over the population as well as a detailed listing of all scoring components in each iteration. 

Furthermore, SEVC provides various high-level indicators by default. Each charger can be assigned one or more analysis types through their `sevc:analysisTypes` attribute. For each analysis type, the consumed energy, the total charging duration, the number of users, and other indicators are written out per iteration. This way, one can quickly set up and obtain relevant scenario indicators.

#### Usage

To use *SEVC*, install *WEVC* and `StrategicChargingModule`. `StrategicChargingConfigGroup` contains parameter sets for scoring, innovation, and tariffs, as well as selection and online-search options. `StrategicChargingUtils` provides helpers for preparing scenario attributes and configuration. See the [SEVC guide](src/main/java/org/matsim/contrib/ev/strategic/README.md) for details.

*SEVC* can be used in two ways. The config option `chargingScoreWeight` feeds the *charging score* into the regular MATSim plan score, weighted by the defined value. Charging penalties can then influence general replanning, including mode choice: agents may switch away from a mode because charging is inconvenient or too expensive.

Alternatively, MATSim can be configured to use only *SEVC* replanning (charging plan selection and innovation). In an already stabilized simulation, this allows exploring infrastructure deployment and pricing scenarios while observing how activated car users respond. Such *standalone SEVC* replanning can be set up using `StrategicChargingUtils.configureStandaloneReplanning`.

#### Example

The following results are taken from a standalone SEVC simulation. The first plot shows the progression of charging scores over 100 iterations. One can see how the selected score increases step by step, meaning that agents find more beneficial charging plan configurations for their daily plans:

![Scores over iterations](docs/sevc/scores.png "Scores over iterations")

Based on the SEVC output, we can plot the individual components that constitute the charging score in each iteration. We can see how zero-SoC and minimum-SoC situations are reduced and how agents select chargers that minimize their charging costs:

![Distribution of scores](docs/sevc/score_distribution.png "Distribution of scores")

Individual high-level indicators can be obtained, such as the charging duration and revenues by the four different charger types that have been set up in the simulation:

![Charging duration](docs/sevc/durations.png "Charging duration")

![Revenues](docs/sevc/revenues.png "Revenues")
