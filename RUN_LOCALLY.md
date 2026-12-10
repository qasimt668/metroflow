# Run MetroFlow on your computer

## What you need

- A **JDK 21 or newer**, including both `java` and `javac`.
- **Python 3.10 or newer** for the integration tests.
- A modern browser for the visual replay.
- On macOS/Linux, Bash; `make` is optional.

Check your installation:

```sh
java -version
javac -version
python3 --version
```

If necessary, set `JAVA_HOME` to your JDK installation and add its `bin` directory
to PATH. You do not need Maven, Gradle, a database, API keys, or runtime package
downloads. Node/Playwright are only needed for optional browser automation.

## Windows GUI: easiest way to edit and simulate

After extracting the ZIP, double-click **`start-gui.bat`**. It compiles the project
and opens MetroFlow Studio in your default browser. Keep its terminal window open.
Only **JDK 21+** is required for the GUI; Python is needed only for tests.

Studio puts editable code next to the simulation, with random passenger controls,
repeatable seeds, station details and exports. Press **Run simulation** after edits.
See [docs/studio.md](docs/studio.md) for the full guide and priority explanation.
The included `demo.html` remains a read-only, already generated replay.

## macOS / Linux

Unzip `metroflow-source.zip`, open a terminal, and enter the extracted `metroflow`
folder. Run:

```sh
chmod +x metroflow
./metroflow check examples/oop.metro
./metroflow run examples/oop.metro
./metroflow run examples/visual_demo.metro --html build/demo.html \
  --compare examples/visual_baseline.metro
```

Open `build/demo.html` in your browser and click **Play simulation**. Alternatively,
open the included `demo.html` directly to watch the already generated sample.

Run all Java/Python integration tests:

```sh
./metroflow --help
python3 -m unittest discover -s tests -v
```

If `make` is installed, `make test` and `make viewer` are shortcuts.

## Windows (PowerShell)

Unzip the source package and open PowerShell in its `metroflow` folder. The Bash
launcher and Makefile are optional; compile and run Java directly:

```powershell
New-Item -ItemType Directory -Force build/classes/metroflow/examples | Out-Null
$metroSources = (Get-ChildItem src/metroflow/*.java).FullName
javac --release 21 -encoding UTF-8 -d build/classes $metroSources
Copy-Item web/*.html build/classes/metroflow/
Copy-Item examples/*.metro build/classes/metroflow/examples/
java -ea -cp build/classes metroflow.Main check examples/oop.metro
java -ea -cp build/classes metroflow.Main run examples/oop.metro
java -ea -cp build/classes metroflow.Main run examples/visual_demo.metro --html build/demo.html --compare examples/visual_baseline.metro
Start-Process build/demo.html
```

Run tests after compilation (UTF-8 mode preserves Unicode station names):

```powershell
$env:PYTHONUTF8 = "1"
py -3 -m unittest discover -s tests -v
```

If your Python command is `python` rather than `py -3`, substitute it. These
PowerShell instructions are provided for portability; validation in this package
was performed on Linux, not on a Windows machine.

## Expected sample results

| Run | Completed | Unserved |
| --- | --- | --- |
| visual_demo.metro (with extra-bus policy) | 128 | 0 |
| visual_baseline.metro (without policy) | 120 | 8 |

The suite includes language/simulation/export tests and local GUI HTTP tests. The browser test is separate; see `docs/viewer.md`
if you want to install Playwright/Chromium and run it.

## Write and run your own program

Copy any file under `examples/` to a new `.metro` file and edit it. Then use the
same check/run commands with that path. Example on macOS/Linux:

```sh
cp examples/normal.metro my-network.metro
./metroflow check my-network.metro
./metroflow run my-network.metro --html build/my-network.html --csv build/my-results.csv
```

On Windows, use `Copy-Item` and the `java -ea -cp build/classes metroflow.Main`
command above. The HTML file is a replay of that run. To see code edits take
effect, run MetroFlow again to generate a new HTML file, then reload it.

## Files in this package

- `src/metroflow/`: all Java source: CLI, parser/AST, OOP evaluator, validator,
  simulation engine, reports and HTML export.
- `web/viewer.html`: standalone viewer source, with embedded CSS and JavaScript.
- `web/studio.html`: editable GUI, backed by the local Java server.
- `start-gui.bat`: Windows double-click GUI launcher.
- `examples/`: sample `.metro` programs, including OOP and comparison scenarios.
- `tests/`: integration tests and optional Playwright browser checks.
- `docs/`: language, OOP, station, viewer and deployment references.
- `demo.html`: a pre-generated standalone sample viewer.
- `metroflow`, `Makefile`: optional Bash/make build and run shortcuts.
- `.github/workflows/test.yml`: CI test workflow.

Compiled classes, JDK binaries, Python, Playwright and Git metadata are not
included. Nothing requires the cloud workspace to run locally.

## Try the decision-support examples

In Studio choose **Decision support · busy station** or **Decision support · protect
a connection**. Switch Random passengers off, select **Compare with baseline**,
and run. Expand Decision explanations to inspect each action. Choose Use
recommended code to edit the measured recommendation; run again to apply it.

For a command-line comparison in PowerShell, after the launcher has built the project:

```powershell
java -ea -cp build/classes metroflow.Main advise examples/adaptive.metro --json build/analysis.json --output build/recommended.metro --html build/comparison.html
```

Open `build/comparison.html` in your browser. See
[the decision-support guide](docs/decision-support.md) for all settings and limits.
