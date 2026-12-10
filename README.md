# MetroFlow 0.6

**Windows:** extract the GitHub ZIP and double-click `start-gui.bat` (JDK 21+).
See [RUN_LOCALLY.md](RUN_LOCALLY.md). For a read-only sample without installing
tools, open `demo.html` in Edge or Chrome.

MetroFlow is a language for describing transit networks and experimenting with
operating policies in an offline simulation. Version 0.6 adds **explainable decision
support**: demand forecasts, bounded spare dispatch and connection/door holds,
plus measured baseline comparisons in Studio and the CLI. Studio includes an
editable GUI with seeded random demand alongside the standalone replay viewer.
Object-oriented `.metro` programs and ordinary transit declarations continue to use
the same engine.

## Decision support for busy stations

Launch Studio, choose **Decision support · busy station**, switch **Random passengers**
off, select **Compare with baseline**, and click **Run simulation**. Inspect the
measured results and expand **Decision explanations**. You can save decisions as
JSON or use the recommended configuration as editable code.

In the bundled scenario, completed journeys increase from **80 to 120**, while
total queue waiting falls from **100800 to 16800 person-seconds**. The transfer
example completes **20 instead of 0** journeys using a bounded connection hold.
These are reproducible scenario results, not universal performance guarantees.

```sh
./metroflow advise examples/adaptive.metro --json build/analysis.json \
  --output build/recommended.metro --html build/comparison.html
```

The planner is deterministic and model-based, with no trained model, external AI
service or live traffic feed. Forecasts use declared demand and approximate ETAs;
explicit policies retain ownership of their vehicles/trips. See the
[decision-support guide](docs/decision-support.md) for syntax, constraints,
comparison semantics, Windows commands and benchmark instructions.

For a read-only comparison without Java, download and open **[decision-demo.html](decision-demo.html)**
in Edge or Chrome. Switch between the labelled baseline and controller runs.

## Editable GUI (Windows friendly)

Download the repository ZIP, **Extract All**, and double-click **`start-gui.bat`**.
You need **JDK 21+**; Python is not needed to use the GUI. The launcher opens a
local browser interface with editable code beside the simulation.

On macOS/Linux, use `./metroflow gui --open` (or `make gui`). Keep the server's
terminal open while using Studio. See [the Studio guide](docs/studio.md) for setup,
ports and the equivalent Windows command.

Studio includes Run/Ctrl+Enter, inline source errors, a station-by-station random
passenger plan, reproducible seeds, arrival windows, generated editable code,
playback, station/vehicle details, draft recovery and code/replay/CSV downloads.
Random mode replaces demand for that run; switch it off to use declared groups.
The default sample has return routes so every station can generate departures.

Priorities are **optional**: FIFO is a sensible default; use passenger, bus and
policy priorities for explicit resource conflicts. Aging helps long-waiting queues
compete, and accessibility always remains a constraint. The GUI explains these
rules in **Why priority?**.

![MetroFlow Studio with editable code beside the simulation](docs/screenshots/studio.png)

## Class presentation

[Download the PowerPoint, slide PDF, speaking guide and professor Q&A](docs/presentation/README.md).

## Language lecture chapter

Download the [editable Word chapter, PDF and runnable examples](docs/lecture/README.md)
for teaching MetroFlow syntax, policies, simulation rules and OOP.

## Run

Requires Bash and a **JDK 21+** including `javac`. Python 3 runs the tests.
There are no third-party application libraries. Set `JAVA_HOME` if necessary;
the prepared cloud environment also supplies `/workspace/toolchains/jdk-21`.

```sh
./metroflow check examples/oop.metro
./metroflow run examples/oop.metro --csv /tmp/report.csv \
  --stations-csv /tmp/stations.csv --timeline-csv /tmp/timeline.csv
make test
```

The launcher compiles into ignored `build/classes` and preserves your working
directory. Errors include filename, line and column and return exit status 1.
`check` validates declarations and evaluates object setup, without simulation.

## See a working simulation

```sh
make viewer
```

Open **`build/demo.html` in your browser**. It is a self-contained file: no server,
Internet connection, Java installation, or extra libraries are needed to view an
already generated replay. Java is needed only to generate a new one.

The sample has five stations, two routes, 128 passengers, bus priorities, entrance
and berth queues, a transfer, and demand-dependent dwell. Select **With queue
relief** or **Without queue relief** to compare two actual engine runs. All 128
riders complete with the policy; 120 complete and 8 remain unserved without it.

Use Play/Pause, playback speed, the timeline slider, Next event and station focus.
Inspect the decision journal, the original `.metro` program and CSV exports.
Counts come directly from structured engine snapshots; bus movement is schematic.

Generate a replay for any valid program:

```sh
./metroflow run examples/oop.metro --html /tmp/my-network.html
./metroflow run examples/visual_demo.metro --html /tmp/comparison.html \
  --compare examples/visual_baseline.metro
```

See [the viewer guide](docs/viewer.md) for playback semantics, testing and limits.

## Object-oriented features

- Classes, instances created with `new`, and typed fields and variables.
- Constructors, inherited initialization, `this`, and `super(...)` chaining.
- Single class inheritance and multiple interface implementation/inheritance.
- Public/private fields and methods with enforced access checks.
- User-defined methods, return values, overriding and virtual dispatch through
  base-class and interface references.
- Composition, reference identity, and nullable object references.
- Arithmetic, comparisons, boolean expressions, assertions, lexical blocks,
  `if`/`else`, and bounded `while` loops.
- Reusable **vehicle types**, **station templates**, and **policy classes** that
  participate in the same simulation as handwritten declarations.

```text
interface PassengerCarrier {
  method seats(): int;
}
class CityBus extends Vehicle implements PassengerCarrier {
  constructor(line: string, count: int) {
    this.route = line;
    this.capacity = count;
    this.accessible = true;
  }
  override method seats(): int {
    return this.capacity;
  }
}
network "First object-oriented network" {
  station Central
  station University
  route Blue: Central -> University travel 5 minutes
  setup {
    object bus = new CityBus("Blue", 60);
    let carrier: PassengerCarrier = bus;
    assert carrier.seats() == 60;
  }
  trip morning on Blue using bus at 07:05
  demand commuters from Central to University group_size 45 at 07:00
}
run scenario "morning" from 07:00 to 07:30
```

Objects configure a network during `setup`; their final domain fields are frozen
into transit declarations before validation/simulation. Methods are **not** custom
callbacks invoked on each simulated bus event. Type declarations and contracts
are checked before setup; executable bodies are checked as they run. This is not
a whole-program static type checker.

See the [OOP reference](docs/oop.md) for syntax, execution rules and all built-in
fields. [examples/oop.metro](examples/oop.metro) demonstrates inheritance,
encapsulation, interfaces, virtual calls and reusable station/vehicle/policy classes.

## Transit simulation

The simulator includes stations, directed routes, depots, vehicles, trips,
passenger capacities, accessibility, split groups and one explicit transfer.
It tracks waiting, transferring, boarding, exiting and outside-station queues.
Limited berths, passenger/bus priorities, optional priority aging, admission
capacity, demand windows and passenger abandonment model busy stations.

Boarding/alighting rates and dwell limits determine how long buses stay. New
riders can join while doors remain open without exceeding the original boarding
deadline. Delays, closures, breakdowns, holds, spare dispatch and stop bypasses
interact with those rules. Policies have priority, conflict logging and optional
cooldowns. An event calendar handles simultaneous services deterministically.

Reports include completed/unserved riders, boarding attempts, queue wait, missed
transfers, fleet use, planned dwell, berth wait and station counts. CSV timelines
show station state changes. Resource/accounting assertions are enabled by the CLI.

Existing examples remain available:

- [Normal service](examples/normal.metro)
- [Delayed feeder and transfer protection](examples/delay.metro)
- [Closure and extra service](examples/closure.metro)
- [Vehicle breakdown](examples/breakdown.metro)
- [Busy interchange](examples/busy_station.metro)

[Transit language reference](docs/language.md) · [Station model](docs/stations.md)
· [Deployment limitations](docs/deployment.md)

## Implementation

The local GUI server is `StudioServer.java`; seeded demand is `RandomDemand.java`
and exact generated `.metro` export is `ProgramText.java`. The GUI is
`web/studio.html` and needs no frontend dependencies.

Java implements the lexer/parser and AST (`Language.java`), the object evaluator
(`Oop.java`), transit validation (`Validator.java`), discrete-event simulation
(`Simulation.java`), reports (`Result.java`) and CLI (`Main.java`). Tests exercise
the real Java CLI; GitHub Actions runs `make test` with JDK 21 and Python 3.

This is a planning prototype, not a validated live-dispatch system. Real-city
imports, multi-day calendars, arbitrary journey routing and operational deployment
remain separate work. No claims about European mode share are built into it.
