package metroflow;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class Main {
  static final String USAGE =
      "Usage: metroflow <check|run> FILE [--csv FILE] [--stations-csv FILE] [--timeline-csv FILE]"
          + " [--decisions-json FILE] [--html FILE [--compare FILE]];"
          + " or: metroflow advise FILE [--json FILE] [--output FILE] [--html FILE];"
          + " or: metroflow gui [--port NUMBER] [--open]";

  static Program parse(String source) {
    var p = Oop.expand(new Parser(source).parse());
    Validator.validate(p);
    return p;
  }

  public static void main(String[] args) {
    try {
      if (args.length == 0 || (args.length == 1 && args[0].equals("--help"))) {
        System.out.println("MetroFlow 0.6\n" + USAGE);
        return;
      }
      if (args[0].equals("gui")) {
        int port = 3000;
        boolean open = false;
        var seen = new HashSet<String>();
        for (int i = 1; i < args.length; i++) {
          if (!seen.add(args[i])) throw new IllegalArgumentException("Duplicate GUI option");
          if (args[i].equals("--open")) open = true;
          else if (args[i].equals("--port") && i + 1 < args.length)
            port = Integer.parseInt(args[++i]);
          else throw new IllegalArgumentException(USAGE);
        }
        if (port < 0 || port > 65535) throw new IllegalArgumentException("Port must be 0..65535");
        StudioServer.launch(port, open);
        return;
      }
      if (args.length < 2
          || !Set.of("check", "run", "advise").contains(args[0])
          || args.length % 2 != 0
          || (args[0].equals("check") && args.length != 2))
        throw new IllegalArgumentException(USAGE);
      var options = new LinkedHashMap<String, Path>();
      for (int i = 2; i < args.length; i += 2) {
        if (!(args[0].equals("advise") ? Set.of("--json", "--output", "--html")
                : Set.of("--csv", "--stations-csv", "--timeline-csv", "--html", "--compare", "--decisions-json"))
                .contains(args[i])
            || options.containsKey(args[i])) throw new IllegalArgumentException(USAGE);
        options.put(args[i], Path.of(args[i + 1]));
      }
      if (options.containsKey("--compare") && !options.containsKey("--html"))
        throw new IllegalArgumentException("--compare requires --html");
      var paths = new HashSet<Path>();
      paths.add(Path.of(args[1]).toAbsolutePath().normalize());
      if (options.containsKey("--compare"))
        paths.add(options.get("--compare").toAbsolutePath().normalize());
      for (var e : options.entrySet())
        if (!e.getKey().equals("--compare")
            && !paths.add(e.getValue().toAbsolutePath().normalize()))
          throw new IllegalArgumentException("input and output paths must be distinct");
      String source = Files.readString(Path.of(args[1]));
      var program = parse(source);
      if (args[0].equals("check")) {
        System.out.println("OK: " + program.name());
        return;
      }
      if (args[0].equals("advise")) {
        if (program.control() == null) program = program.withControl(Control.defaults());
        Validator.validate(program);
        var controlled = new Simulation(program, options.containsKey("--html")).run();
        var evaluation = DecisionSupport.compare(program, controlled);
        System.out.print(evaluation.summary());
        controlled.log().stream().filter(line -> line.contains("CONTROLLER ")).forEach(System.out::println);
        for (var output : options.entrySet()) Files.writeString(output.getValue(), switch (output.getKey()) {
          case "--json" -> Viewer.json(evaluation.json()) + "\n";
          case "--output" -> ProgramText.write(evaluation.recommendedProgram());
          case "--html" -> {
            var baseReplay = new LinkedHashMap<>(Viewer.run(evaluation.baselineProgram(),
                new Simulation(evaluation.baselineProgram(), true).run(), ProgramText.write(evaluation.baselineProgram())));
            var controlReplay = new LinkedHashMap<>(Viewer.run(program, controlled, ProgramText.write(program)));
            baseReplay.put("scenario", program.scenario() + " / baseline");
            controlReplay.put("scenario", program.scenario() + " / controller");
            yield Viewer.render(List.of(baseReplay, controlReplay));
          }
          default -> throw new IllegalArgumentException(USAGE);
        });
        return;
      }
      // Validate all requested programs before any output is written.
      String compareSource =
          options.containsKey("--compare") ? Files.readString(options.get("--compare")) : null;
      Program comparison = compareSource == null ? null : parse(compareSource);
      var result = new Simulation(program, options.containsKey("--html")).run();
      var runs = new ArrayList<Map<String, Object>>();
      if (options.containsKey("--html")) runs.add(Viewer.run(program, result, source));
      if (comparison != null)
        runs.add(Viewer.run(comparison, new Simulation(comparison, true).run(), compareSource));
      result.log().forEach(System.out::println);
      System.out.print(result.summary());
      for (var output : options.entrySet()) {
        if (output.getKey().equals("--compare")) continue;
        Files.writeString(
            output.getValue(),
            switch (output.getKey()) {
              case "--stations-csv" -> result.stationsCsv();
              case "--timeline-csv" -> result.timelineCsv();
              case "--html" -> Viewer.render(runs);
              case "--decisions-json" -> Viewer.json(Replay.map("metrics", DecisionSupport.metrics(result),
                  "decisions", result.decisions())) + "\n";
              default -> result.csv();
            });
      }
    } catch (LanguageError | IllegalArgumentException | IOException e) {
      System.err.println((args.length > 1 ? args[1] + ":" : "") + e.getMessage());
      System.exit(1);
    }
  }
}
