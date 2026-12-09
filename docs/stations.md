# Stations and deterministic concurrency

`station` and `stop` are aliases. Configure processing with ordinary options or
with a subclass of the built-in Station template:

```text
station Hub capacity 200 berths 2
  boarding_rate 30 per_minute alighting_rate 60 per_minute
  min_dwell 10 seconds max_dwell 130 seconds
  exit_time 30 seconds transfer_time 90 seconds aging 2 minutes
```

Capacity and berths default to 2147483647; processing rates are instantaneous when
omitted; min dwell, exit/transfer time and aging default to zero; max dwell defaults
to 300 seconds. Explicit rates/aging must be positive. Dwell/exit/transfer times
are at most 86400 seconds and aging at most 1440 minutes. Max dwell cannot be less
than min dwell. Station options and demand options cannot be repeated.

Counts separate boarding-ready people **waiting** inside, people **transferring**
until ready, people committed to **boarding** until doors close, final-destination
alighters **exiting** until processing/exit clearance, and those queued **outside**.
Occupancy is waiting + transferring + boarding + exiting. Cumulative boardings,
alighters (including transfers), abandonment and peak occupancy/outside counts
also appear in reports. Moving/stranded bus riders are not station occupants.

Entrance capacity gates new external demand without discarding people. Existing
bus alighters/transfers are admitted even when they cause overflow; reports expose
that overflow. Capacity is an admission threshold, not a physical safety guarantee.
Boarding/alighting are aggregate commitments, not pedestrian movement: final
journeys complete logically at alighting commitment, while station exit occupancy
persists through processing/clearance time.

Passenger queues order by effective priority descending, ready time, original
demand declaration order and batch sequence. Effective priority is declared
priority plus `floor(wait_seconds / (aging_minutes*60))` if aging is enabled.
The priority queue is rebuilt at decisions so aging does not corrupt its heap.
Accessibility remains a constraint, regardless of priority. Admission uses the
same queue rule without displacing people already inside.

Bus berth requests order by trip priority plus optional station aging, due time,
and creation order. Vehicles, berths and seats have single owners; independent
services overlap in simulated time. No real thread is created for each passenger
or bus. A single-writer event calendar makes shared-resource changes deterministic.

Dwell at a visit is fixed overhead plus serial alighting and boarding processing:
`min_dwell + ceil(alighters*60/alighting_rate) + ceil(boarders*60/boarding_rate)`.
Omitted rates contribute zero time. Available vehicle seats and the time remaining
before the original max-dwell deadline bound boarding. For example, 20 boarders
at 30/minute plus 10 seconds overhead takes 50 seconds.

New riders can join while doors remain open; additional batches extend doors-close
within the original deadline. Arrivals exactly at doors-close occur after departure.
Logs record projected doors-close times and extensions; DEPART is authoritative.
Mandatory alighting may exceed max dwell, logging DWELL_OVERRIDE and refusing
additional boarding rather than truncating alighters. Delays do not reset the
boarding deadline. Breakdowns release berths and strand committed riders.

`max_wait` measures each leg's queue wait, including outside but excluding walking
and committed boarding. At the exact deadline boarding selection precedes
abandonment. Transfers become ready after alighting processing plus transfer walk.
Aging helps waiting groups compete, but cannot guarantee service under insufficient
capacity or extreme configured priority differences.

Event order at each timestamp is closures, other disruptions, due exits/departures,
new demand/admission, policies, berth allocation, alighting, boarding, zero-dwell
release waves, missed connections, abandonment, final admission/snapshots and
notifications. Existing open-door buses board before newly admitted buses.
Policies observe later service-induced changes at the next second at the earliest.
The calendar schedules arrivals, departures, readiness, exits, patience, cooldown
and strict wait thresholds rather than polling each second.

Timeline CSV contains before_service, after_alighting and after_service snapshots.
Multiple same-time phase rows are possible for zero-dwell berth waves. Values are
piecewise constant between event timestamps. This model omits independent door
flows, ramp deployment, platform geometry and calibrated crowd movement.
