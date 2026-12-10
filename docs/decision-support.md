# Decision support for busy stations — MetroFlow 0.6

MetroFlow now includes an optional, explainable, model-based planner. It forecasts
declared demand and proposes bounded operational changes inside the simulation.
It works offline in Java 21+, without API keys, a subscription, a trained neural
model, or external requests. It is decision support for experiments, not a live
traffic control system or a guarantee of delay-free operation.

## Try it on Windows

1. Download and extract the updated repository. Double-click `start-gui.bat`.
2. Choose **Decision support · busy station** from the example menu.
3. Switch **Random passengers** off to use the documented demand.
4. Select **Compare with baseline** in the Decision support card and click Run.
5. Compare completed journeys, unserved passengers, total queue wait, missed
   transfers and vehicles used. Expand **Decision explanations** for the reasons.
6. Save the decision JSON, or choose **Use recommended code** to put the measured
   recommendation in the editor. Edit it and run again.

The transfer example demonstrates a hold that includes feeder delay, alighting
processing and the transfer walk. For random experiments, keep a fixed seed so
both alternatives use the same passengers. Compare several seeds before adopting
a configuration.

![Decision support with editable code, measured comparison and simulation](screenshots/decision-support.png)

## Language syntax

An optional controller goes after events/policies and before `run`:

```metroflow
controller operations {
  horizon 10 minutes
  max_wait 5 minutes
  max_hold 60 seconds
  cooldown 2 minutes
  reserve 0
  objective balanced
}
```

| Option | Meaning | Default / bounds |
|---|---|---|
| `horizon` | Look ahead through declared arrivals and estimated transfers. | 10; 1–60 minutes |
| `max_wait` | Target for timely service and a proxy for the cost of missing service. Does not change passenger abandonment settings. | 5; 1–60 minutes |
| `max_hold` | Maximum cumulative controller hold per trip, across all its stops. Zero disables holds. | 60; 0–300 seconds |
| `cooldown` | Minimum interval between automatic dispatches to the same route. | 2; 1–60 minutes |
| `reserve` | Number of eligible, unused spares kept out of automatic dispatch. | 0; nonnegative integer |
| `objective` | `balanced`, `waiting`, or `connections`. | `balanced` |

Options can be written in any order, once each, with optional semicolons. Existing
programs have no controller unless explicitly enabled in the source or tooling.
OOP expansion and random-demand generation preserve the controller configuration.

## How decisions work

### Forecasting and spare dispatch

Once per simulated minute, the controller builds a demand ledger containing
current queues (including outside and transferring passengers), declared future
arrival batches within the horizon, and estimated second-leg demand from passengers
already on a feeder. It does not predict second legs for people who have not yet
boarded a feeder, or inspect future disruptions to make decisions early.

Existing usable services claim compatible demand first. Seats are allocated from
a shared ledger, so two overlapping routes do not independently count the same
passengers as unmet. Allocation respects route direction, accessibility, known
closures/bypasses, available seats and estimated station boarding budgets. Existing
onboard loads are deducted conservatively: forecast capacity does not reclaim seats
from anticipated alighters. Some genuinely usable capacity can therefore be missed.

For remaining demand, the planner evaluates available spare/route combinations
and launch times derived from passenger readiness. This allows a spare to be
scheduled to reach an intermediate station near its forecast arrival time, rather
than passing it too early. It greedily chooses the highest estimated waiting
benefit, reserves the vehicle, updates the ledger, and repeats while reserves
and cooldowns allow. Equal scores prefer a non-accessible spare, preserving
accessible vehicles for passengers who require them; other ties are stable.

`balanced` scores estimated riders helped against launch delay, with age and
declared priority influencing urgency. `waiting` doubles the launch-delay penalty.
`connections` uses the balanced dispatch score and doubles transfer benefits in
hold decisions. These are transparent heuristics, not a global optimum search.

Every vehicle mentioned in an explicit policy's dispatch action is excluded from
automatic allocation for the entire scenario. This preserves programmer ownership,
even if that policy never fires. Broken, used and busy spares are unavailable.
Controller-created trips have priority zero; existing berth scheduling, passenger
priorities, accessibility and station processing still govern actual operation.

### Connection and open-door holds

Before due departures, the controller considers:

- Deferring an unstarted first departure for a forecast transfer.
- Keeping an already-open bus at its current station briefly for forecast arrivals
  or transfer readiness.

It compares estimated waiting saved with delay to onboard, currently waiting and
forecast downstream passengers. Known alternative services can reduce the
estimated waiting saved. The hold must have positive estimated benefit, spare
seats and sufficient configured allowance. A first departure reserves capacity
for demand already ready; an active bus must retain enough of its original dwell
budget for the proposed boarding. The controller never extends that deadline.

Holds cannot exceed the forecast horizon, cumulative trip cap or scenario end,
and cannot push estimated final arrival beyond the scenario end. A bus occupying the
last berth is not held for an incoming feeder that needs the berth to alight.
Trips referenced by explicit hold policies are left to those policies. A full
vehicle is not held. Explicit policies can still impose their own delays.

An active bus held for readiness exactly at departure needs one extra second:
ordinary departure processing precedes same-time arrivals/readiness boarding.
That second appears in the explanation and counts against the hold cap.
Unstarted trips can begin service at the readiness time itself.

Passenger-dependent processing already determines ordinary dwell time. The
controller adds anticipation; it does not replace boarding/alighting rates or
mandatory alighting rules.

### Explanations and unresolved demand

Each applied dispatch or hold records simulated time, action, target, route,
passengers expected to benefit, delay/hold seconds, objective and reason. Dispatch
passenger counts are forecast marginal benefits; actual boardings may differ.
Forecast rows flag passengers without compatible timely seats and identify
constraints worth checking. Repeated identical risk states are suppressed until
their count/resource signature changes. These rows are forecasts, not rejected
physical boarding events.

The full decision list is available in JSON and exported replay data. Studio
displays the last 100 rows to keep the interface manageable. Logs also contain
`CONTROLLER` entries; existing policy and transport events remain available.

## Measured comparisons

`advise` or Studio's Compare mode runs the proposed controller and a baseline
with the controller removed. Both retain the same declared/generated demand,
explicit policies, disruptions, stations, vehicles and trips. If no controller
was supplied, advice uses the documented defaults.

Recommendation is a lexicographic comparison:

1. Fewer unserved passengers at scenario end.
2. Fewer abandoned passengers.
3. Fewer missed transfers, then less total queue waiting (`balanced`/`connections`).
   For `waiting`, queue waiting precedes missed transfers.
4. Fewer vehicles used.

The baseline wins a tie. A recommendation can therefore reject a controller that
looks useful locally but worsens the measured final outcome. This compares one
configuration with its baseline; it does not tune every possible configuration.

Total queue waiting is accumulated boarding wait plus unfinished queue wait at
scenario end, in **person-seconds**. It includes outside wait, excludes transfer
walking and onboard travel, and does not include completed waiting intervals for
abandoned passengers. Abandonment is ranked separately. Average boarding wait
alone can hide passengers who never boarded, which is why the comparison includes
unserved counts and unfinished wait.

| Bundled scenario | Baseline completed | Controller completed | Baseline queue wait | Controller queue wait |
|---|---:|---:|---:|---:|
| `adaptive.metro` | 80 / 120 | 120 / 120 | 100800 person-s | 16800 person-s |
| `adaptive_transfer.metro` | 0 / 20 | 20 / 20 | 17400 person-s | 0 person-s |

[Download the recorded busy-station comparison](decision-support-results.json).

The first example uses two additional spare buses. The second delays the
connection by 270 seconds. Zero queue wait there excludes the connection's
departure hold and transfer walk; it does not mean zero journey time or delay.

## CLI and exports

```sh
./metroflow check examples/adaptive.metro
./metroflow run examples/adaptive.metro --decisions-json build/decisions.json
./metroflow advise examples/adaptive.metro --json build/analysis.json \
  --output build/recommended.metro --html build/comparison.html
```

After building with `start-gui.bat`, PowerShell can use:

```powershell
java -ea -cp build/classes metroflow.Main advise examples/adaptive.metro --json build/analysis.json --output build/recommended.metro --html build/comparison.html
```

The HTML contains separately labelled baseline/controller replays. The output
`.metro` file is the measured recommendation, including actual controller settings
when selected. Studio does not silently replace the displayed controlled run when
the baseline wins; the comparison states the recommendation explicitly.

CSV reports add `controller_dispatches`, `controller_hold_seconds` and
`event_timestamps`. The `/api/run` form accepts `control=source|on|off|compare`
and returns decisions, controller metrics, enablement and optional comparison.
All Studio limits and local-origin restrictions still apply.

## Performance and reproducible benchmark

The engine continues to use aggregate passenger groups and an event calendar,
with one writer for shared resources. Route positions and demand-order ranks are
cached; invariant accounting is linear in groups/services rather than repeatedly
scanning all groups for every vehicle. Forecast arrivals use a time-range index.
Equivalent spare configurations are evaluated once per route/search iteration.
Metrics-only comparison runs omit log/timeline/replay retention.

Run `make benchmark`, or after a regular build:

```sh
javac --release 21 -cp build/classes -d build/classes benchmarks/Benchmark.java
java -ea -Xmx512m -cp build/classes metroflow.Benchmark
```

PowerShell can use the same two commands. The optional argument is a route count
from 1 to 500. The default creates 150 stations, 50 routes, 100 scheduled trips,
50 spares, 75000 passengers in 550 arrival batches and a 40-minute scenario.
There is one warmup and five measured runs per mode, with assertions enabled.
Timing excludes compilation/parsing, HTTP, replay construction and rendering.
Memory is thread-allocated bytes per run, not peak heap or resident memory.

[Recorded benchmark JSON](benchmark-results.json) accompanies these measurements.

One cloud run with Java 21.0.13 and `-Xmx512m` measured approximately **16 ms**
baseline and **231 ms** with the controller; median thread allocation was about
12 MB and 65 MB respectively. Results depend on hardware/JVM and workload. This
synthetic network is deliberately under-supplied: the controller completed 12000
of 75000 journeys versus 8000 baseline. Speed does not compensate for insufficient
vehicles. These figures are not evidence of national-network production capacity.

## Limits and next integrations

ETAs use current known delays, segment travel and minimum dwell; they omit future
boarding, future berth contention, future disruptions and many traffic effects.
Depot repositioning and turnback travel are not modelled. Trip overlap can still
cause the engine's existing cancellation behavior. Forecasts assume declared
demand is known, without statistical uncertainty or a calibrated learning model.
Greedy capacity allocation is conservative and can over-dispatch or miss an
improvement. Changing demand, priorities, accessibility or holding settings can
reverse a recommendation; use the comparison and multiple scenarios.

There are no live fleet feeds, physical traffic-signal control, learned demand
forecasting, automatic journey planning or external AI-generated source changes.
The `AdaptiveController`, structured decision records and counterfactual evaluator
provide concrete extension points for those future capabilities.

Regression tests cover dispatch benefit, overlapping routes, accessibility,
reserves, policy ownership, closures/breakdowns, downstream launch timing, hold
costs/caps/dwell/berths, same-time arrivals, deterministic comparisons, source
round trips and HTTP behavior. Browser checks cover comparison, editable
recommendations, downloads and desktop/mobile layouts.
