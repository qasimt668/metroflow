# Watching a MetroFlow simulation

For editable code beside the simulation and random station demand, use
[MetroFlow Studio](studio.md). This guide covers standalone recorded replays.

## Included demonstration

Run `make viewer`, then open `build/demo.html` in a modern browser. The generated
file contains the viewer, both programs, structured engine frames and event logs.
It needs no network, web server, account, font CDN or Java runtime to replay.
Java/JDK 21 is needed to generate the file, not to watch it.

The sample represents a synthetic morning peak:

- Blue connects Central, Museum, Riverside and University.
- Green connects Riverside to Hospital; patients transfer between routes.
- Central has space to admit 50 people and one bus berth.
- A 100-person initial surge creates an outside queue; another 28 riders arrive
  at Central/Museum later, for 128 total.
- Buses contend for berths by priority. Processing rates determine dwell.
- The queue-relief policy dispatches one spare when Central's outside queue
  exceeds 20 people. The comparison program has identical demand and scheduled
  service but omits that policy.

Actual final engine results:

| Scenario | Completed | Unserved | Average queue wait per boarding |
| --- | --- | --- | --- |
| With queue relief | 128 | 0 | 1.73 minutes |
| Without queue relief | 120 | 8 | 3.64 minutes |

These are synthetic planning results, not measurements from an actual city.

## Playback controls

- **Play / Pause:** animate recorded simulated time; the initial state is paused.
- **Speed:** simulated seconds per real second, from 10× to 120×.
- **Timeline:** seek forwards or backwards. States and journal entries rewind too.
- **Next event:** jump to the next timestamp recorded by the engine.
- **Restart:** return to the first recorded state, after the initial event batch.
- **Scenario selector:** choose either independent run; switching resets playback.
- **Station selection:** click a station, or focus it and press Enter/Space, to see
  waiting, outside, transferring, boarding, exiting, admission and berth counts.
  Pan the map sideways on narrow screens.
- **Decision journal:** actual engine messages up to the current timestamp; switch
  to All events for boarding, alighting, departures and exits. Up to the latest
  120 matching messages are shown at once.
- **View program:** inspect the source used for the selected engine run.
- **Export metrics:** download the selected run's final network metrics as CSV.

Top counters show the state at the playback time. End-of-run cards and the
recorded queue profile intentionally summarize the complete recording, so they
can include outcomes not reached by the playback cursor yet. Queue wait includes
only successful boarding commitments; unserved and unfinished waits remain separate
metrics. See [station semantics](stations.md) for aggregate processing details.

## Engine observations and visual positions

The Java engine records one structured frame after all phases at each event time.
Counts remain constant until the next event; interpolation changes only vehicle
positions. The viewer does not reconstruct passenger counts from text logs or
simulate its own boarding decisions. Ordinary CLI/CSV runs do not collect replay
frames unless `--html` is requested.

Routes are an automatically arranged schematic, not geographical coordinates.
Moving buses interpolate between stations using recorded departure and final
scheduled arrival times for that leg. This avoids backwards jumps when a delay
changes the arrival estimate. A breakdown freezes a bus at its recorded breakdown
time. These are illustrations of service timing, not GPS or traffic trajectories.
Stops, road distances, streets and pedestrian movement are not drawn to scale.

Passengers committed to a boarding batch count toward both onboard assignments
and the station's boarding occupancy until doors close. Completed passengers may
remain in exiting occupancy. Those categories overlap by design; summing all
visible counters is not a count of distinct people.

## Generate another replay

```sh
./metroflow run examples/oop.metro --html /tmp/network.html
./metroflow run examples/visual_demo.metro --html /tmp/comparison.html \
  --compare examples/visual_baseline.metro --csv /tmp/primary.csv
```

Both inputs are parsed and validated before outputs are written. `--compare`
requires `--html`; the normal text and CSV outputs describe the primary run.
Comparison inputs can be arbitrary valid programs: the viewer does not assert
that they differ only in one policy. Keep demand, resources and time horizons
comparable when using results to judge a policy.

Embedded source names and strings are escaped for HTML script contexts; the UI
uses text nodes for user content. Programs are not executed in the browser. An
HTML export contains its source and all replay data, so share it only with people
who should see that program. Recording keeps frames in memory and increases file
size; streaming/large-network playback is not yet implemented.

## Verification

`make test` runs the Python/Java integration suite, including export consistency,
passenger conservation, sample comparison results, deterministic serialization
and script-context escaping.

Optional browser tests require Node, Playwright and Chromium. Serve **only the
build directory** for local validation, then run:

```sh
python3 -m http.server 3000 --bind 127.0.0.1 --directory build
# In another terminal:
node tests/viewer.browser.cjs
```

Set `CHROMIUM_PATH` for a nondefault Chromium executable and
`METROFLOW_VIEWER_URL` for a different validation URL. The browser tests check
play/pause, seeking/rewinding, moving vehicles, keyboard station selection, source
inspection, CSV downloads, both scenario outcomes, mobile width and absence of
external asset requests or browser errors. They save desktop/mobile screenshots
under `build/`. Playwright is only a test tool; it is not a viewer dependency.
