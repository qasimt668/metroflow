# Transit language reference

Class and interface declarations may precede the network; see [OOP](oop.md).
Ordinary `.metro` declarations continue to work without any classes or setup.

```text
network "City" {
  station Central capacity 200 berths 2
  stop University
  route Blue: Central -> University travel 5 minutes
  depot Yard
  vehicle bus on Blue capacity 60 accessible
  spare extra at Yard capacity 60 accessible
  trip morning on Blue using bus at 07:05 priority 10
  demand commuters from Central to University
    group_size 100 between 07:00 and 07:10 priority 1 max_wait 15 minutes
  # Optional transfer: demand students from A to C via B group_size 10 at 07:00
}
event at 07:02 delay morning for 3 minutes
policy relief priority 50 cooldown 5 minutes {
  when queue Blue > 60
  then dispatch extra to Blue
  and notify "Extra Blue service"
}
run scenario "peak" from 07:00 to 08:00
report wait_time, crowding, stations, dwell, missed_transfers, vehicle_use, unserved, abandoned
```

Names are identifiers or quoted strings (including Unicode). Strings allow escaped
quotes and backslashes. `#`/`//` begin line comments. Times use `HH:MM` within one
same-day scenario; durations are whole integers with explicit units. Optional
semicolons can follow ordinary network declarations, events, run and report.
OOP statements require semicolons. Keywords and identifiers are case-sensitive.

All references must resolve. Routes need at least two distinct declared stops and
1–1440 travel minutes per arrow. No implicit reverse direction or loops exist.
Vehicles and demand sizes must be positive. A scheduled vehicle belongs to one
route; a spare belongs to a depot. Trips sharing a vehicle cannot overlap their
nominal travel intervals, including the final arrival minute. Runtime dwell/delay
can cause additional conflicts; the later conflicting trip is canceled.

Demand uses `at HH:MM` or `between HH:MM and HH:MM`, the latter distributing the
**total size** into whole-minute batches at inclusive endpoints using cumulative
integer floors. A group can split across buses. `accessible` requires an accessible
vehicle; `priority` is independent. Optional `via STOP` specifies one transfer,
with a feasible directed route for each leg. There is no automatic journey planner.

Events are `event at TIME delay TRIP for N minutes`, `close STOP`, and
`breakdown VEHICLE`. Delays push the next visit/doors-close time; closures and
breakdowns persist for the rest of the scenario. Breakdown riders stay stranded.

Policies use `policy NAME priority N [cooldown N minutes] { when TRIGGER then
ACTION [and ACTION ...] }`. One-shot is the default; cooldown repeats a still-true
condition. Conditions use strict `>`:

- `queue ROUTE > COUNT`: boarding-ready groups, inside and outside, with a feasible
  current leg on the route.
- `waiting STATION > COUNT`, `occupancy STATION > COUNT`, `outside STATION > COUNT`.
- `longest_wait STATION > N minutes`: current queue wait including outside.
- `delayed TRIP > N minutes`: explicit delay events only, excluding holds/dwell.
- `closed STOP`.

Actions are `dispatch SPARE to ROUTE`, `hold TRIP for N minutes`, `reroute ROUTE
around STOP`, and `notify "MESSAGE"`. Dispatch creates one trip from a route's
first stop and a spare is single-use. Depot travel is abstracted. Hold changes an
unstarted trip's initial time, not the dwell of an active bus. Bypass skips an
existing stop without changing segment timing; no road routing is computed.
Notifications are log entries, not external communications.

Policies run by descending priority then source order. At each timestamp, first
claim to a spare, held trip or bypassed route wins. Rejected claims also consume
the resource claim for that timestamp. Rejections do not roll back other actions.

Report selections validate metric names; all metrics are always printed for a
stable CSV schema. See [station semantics](stations.md) for counts and dwell.
`--csv`, `--stations-csv` and `--timeline-csv` export network metrics, station totals
and event-phase snapshots. Output paths must be distinct from each other and input.

Network reports include completed/unserved riders, boardings, average pre-boarding
queue wait, denied attempts, upstream missed-connection opportunities, peak load,
fleet counts, abandonment, unfinished queue-wait person-seconds, planned dwell and
berth wait. Boardings count committed batches, including transfer legs; average
wait excludes unfinished/abandoned waits, loading and walking. Unserved includes
waiting, in-transit, abandoned and stranded riders. Planned dwell may extend beyond
the horizon; berth wait excludes buses still queued at the horizon. Fleet use is
a vehicle count, not vehicle-hours. Missed transfers count upstream opportunities;
denied riders already at the interchange appear in station/denial metrics instead.


`--html FILE` exports a standalone visual replay. Add `--compare OTHER.metro` to
include a separate engine run in its scenario selector. The HTML embeds source,
structured states, events and final outcomes. Comparisons are explicit inputs;
check that their demand and intervals match before drawing policy conclusions.
CSV outputs still describe the primary run. See [the viewer guide](viewer.md).

## Optional adaptive controller (0.6)

After events and policies, before `run`, a program may declare one controller:

```text
controller operations {
  horizon 10 minutes
  max_wait 5 minutes
  max_hold 60 seconds
  cooldown 2 minutes
  reserve 1
  objective balanced
}
```

Options may appear in any order, once each, with optional semicolons. Omitted
options use the values above except reserve defaults to **0**. Horizon, max_wait,
and cooldown must be 1..60 minutes; max_hold is 0..300 seconds; reserve is a
nonnegative count of unassigned eligible spares. Objective is `balanced`, `waiting`,
or `connections`. Names/options are contextual words, consistent with the existing
parser. The controller name is not an OOP variable or class.

The controller forecasts declared demand, schedules compatible spare service,
and considers bounded connection/open-door holds. It does not change priorities,
invent vehicles, raise capacities, or automatically reroute passengers. See
[decision support](decision-support.md) for exact scheduling and estimation rules.
