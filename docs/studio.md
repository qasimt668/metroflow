# MetroFlow Studio: edit code beside the simulation

## Windows: start the GUI

1. Install a **JDK 21 or newer**, including `java` and `javac`. For example, use
   the Windows JDK installer from [Eclipse Temurin](https://adoptium.net/temurin/releases/?version=21).
   Set `JAVA_HOME` or add the JDK's `bin` directory to PATH.
2. Download the repository ZIP from GitHub and **Extract All**.
3. In the extracted folder, double-click **`start-gui.bat`**.
4. Keep its terminal window open. It compiles MetroFlow, starts the local engine,
   and opens the GUI in your default browser. If the browser does not open,
   copy the address printed in the terminal. The Windows launcher asks the operating
   system for a free port, so an occupied port 3000 does not prevent startup.

The GUI needs **Java only**, not Python, Node, Maven, a database, or an Internet
connection. Python is used for tests. The Windows launcher is provided with
Windows commands. Local verification was performed on Linux; the GitHub Actions
Windows job is configured to build with `start-gui.bat --check` and run the suite.
This does not claim a manual test on your specific Windows computer. A JRE without `javac` is insufficient.

For macOS/Linux:

```sh
./metroflow gui --open
# Or keep browser opening manual:
./metroflow gui --port 3000
```

Use `./metroflow gui --port 0 --open` to choose a free port automatically.
For a fixed port, use `./metroflow gui --port 3010`.
On Windows, after the batch file has compiled the project, run this in PowerShell:

```powershell
java -ea -Xmx768m -cp build/classes metroflow.Main gui --port 0 --open
```

Studio binds to **127.0.0.1** on your own computer. This is a local development
application, not a public multi-user service or GitHub Pages deployment. Closing
the server terminal stops execution; saved HTML replays continue to work offline.

## Edit and run

The left pane is an editable MetroFlow program with syntax colors, line numbers,
Tab indentation and a Ctrl/Cmd+Enter run shortcut. Select an example, import a
`.metro` file, or write your own. Press **Run simulation** to apply changes.

The right pane uses the same Java parser, OOP evaluator, validator and simulator
as the CLI. It shows playback, moving buses, station counts, capacity, vehicle
activity, wait profiles and the decision journal. Select stations and use the
preview's Play, speed and time-slider controls to inspect a run.

Edits do not silently alter a running replay. A **Changes not run** badge means
the preview still shows the last successful run. Source errors show a line and
column in the editor; an invalid run keeps the previous replay available and
labels the error. You can continue editing while an earlier request runs; that
result remains labeled as earlier input until you run again.

Draft code and settings are stored in this browser's local storage. They are not
written into the repository or sent to an external service. **Save code** downloads
your editor text. Use **Save replay** to download the last successful standalone
HTML simulation, and **Export metrics** for its final CSV. Normal local-storage
availability rules apply; export important work rather than treating the browser
as the only copy. Example switching/import asks before replacing edited code.

## Random passengers at every station

Random mode is on initially. It replaces **all** declared passenger demand for
that run while keeping your editor source unchanged. It preserves the network,
resources, timetables, disruption events and operational policies.

- Each eligible origin station gets an independent, uniformly drawn integer
  count in the inclusive **Minimum / Maximum** range (0..5000).
- One destination is drawn from stops reachable downstream on a declared route.
  Generated trips are direct, not automatically planned multi-transfer journeys.
- **Arrival spread** distributes the total group into whole-minute batches from
  scenario start through the selected window (clipped to the scenario end).
  Zero minutes means all arrive at the start. The limit is 60 minutes.
- The visible **seed** controls Java's deterministic pseudo-random generator.
  Keep the seed, station/route order and topology unchanged to reproduce a draw.
- **Fresh seed on each run** draws a new seed locally before every run.
  Uncheck it for repeatable experiments; typing a seed also unchecks it.
- **Passenger plan** lists the actual origin, destination, count and any reason
  a station got zero. Counts may coincide: random does not mean unique.

An arrival-only terminal without an outbound route gets **zero generated
passengers**, even if the minimum is positive. Studio explains this rather than
inventing a reverse route. The default example explicitly has return routes, so
all five stations can originate journeys. Add return service if appropriate to
other networks.

Generated groups have priority 0 and no accessibility requirement or max-wait
rule. Existing passenger priorities, transfer itineraries and accessibility flags
are not preserved when demand is replaced. Switch random mode off to use your
original groups, or edit the generated program to add those properties.

These draws are synthetic test demand, not predictions from real station data.
Different seeds can produce unserved riders when scheduled capacity is inadequate;
that is a valid model outcome, not necessarily a program error.

## Exact generated code

The **Generated code** tab contains a fully expanded, valid MetroFlow program
with the actual demand used in that run. OOP setup has been evaluated into transit
declarations. Save that file and run it through the CLI to reproduce the same
scenario, without needing GUI random settings.

**Use as editable code** replaces the editor with that expanded program and turns
random replacement **off**, so your subsequent demand edits are respected. It
asks first if you have pending edits. This expands your templates; your original
class definitions are not retained in the generated version. Save the original
editor source separately if you want to keep working with classes.

## Is priority needed?

Priority is optional and useful specifically when resources conflict:

| Resource | What priority decides |
| --- | --- |
| Passenger seats | Which eligible group boards before another |
| Station berths | Which waiting bus gets a berth |
| Policy resources | Which competing action claims a spare, trip hold or route bypass |

Equal passenger priorities use FIFO, then stable declaration/batch ties. Equal
bus priorities use due time and creation order. Equal policy priorities use
source order. Accessibility remains a constraint, not a priority shortcut.

Station `aging N minutes` adds one effective priority point per waiting interval
for passengers and berth requests. This helps long-waiting demand compete; it
cannot guarantee service when capacity is insufficient. Generated groups start
at priority 0, while declared bus/policy priorities and station aging still apply.

Use priorities for explicit service goals, not an assumed universal ranking of
people. Compare outcomes with the **same seed** before deciding a rule helps.
Studio includes the same explanation in **Why priority?**.

## Execution and size limits

The GUI evaluates MetroFlow only. It does not execute editor text as Java, shell
commands or browser code. It accepts local, same-origin form requests and serves
only bundled resources, not arbitrary files. Programs and generated replay data
stay in the local engine/browser unless you explicitly export them.

The GUI allows up to 30 stations, 120 trips and vehicles, 300 demand groups and
events, 60 policies, 30 stops per route and a six-hour horizon. Replay capture is
bounded at 1500 frames and 100000 combined station/service state cells. Oversized
runs return an error; these GUI limits do not change the ordinary CLI's limits.
Actual demand is also limited to 6000 expanded arrival batches. Only one GUI
simulation runs at a time. This is a prototype, not a production
multi-user API or a promise of real-city performance.

## Test the GUI

`make test` includes actual local HTTP server tests, seeded-demand reproducibility,
valid routing, generated-source round trips (including OOP), parser diagnostics,
request validation and the earlier language/simulation/export tests. The tests
need permission to bind a local loopback socket.

With Playwright and Chromium available, start the GUI and run:

```sh
node tests/studio.browser.cjs
```

Set `METROFLOW_STUDIO_URL` for another local port, and `CHROMIUM_PATH` for a custom
browser executable. Browser checks cover editing/running, parser recovery,
random/repeatable demand, generated-code editing, playback, downloads, priority
help, browser-draft recovery and mobile width. Screenshots are saved under `build/`.

## Decision support (0.6)

The Decision support card offers Use program settings, Enable controller,
Compare with baseline, and Disable controller. Enable adds the default controller
only when the source does not declare one. Disable removes it for that run;
the editor remains unchanged. Compare enables it and runs the same demand and
explicit policies again with automation disabled. It reports both outcomes and
a measured recommendation; it does not silently switch the displayed simulation.

The explanations list shows the last 100 decisions; Save decisions JSON exports
all decisions, metrics and any comparison. Use recommended code copies the
recommended expanded program into the editor, disables random replacement and
returns to Use program settings. Run again to apply it. The generated program
always preserves the controller settings actually used.

The bundled adaptive examples work best with Random passengers off. For a
reproducible random comparison, keep the seed fixed. See
[decision support](decision-support.md) for assumptions and selection criteria.

Additional browser checks: `node tests/decisions.browser.cjs`.

Automatic ports can change on each launch. Use the exact URL printed by the
current server. Browser drafts belong to each URL/port; Save code exports a
portable copy that can be imported into any subsequent Studio session.
