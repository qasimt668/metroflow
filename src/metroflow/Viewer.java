package metroflow;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Generates a portable viewer with engine data embedded; never executes source in the browser. */
final class Viewer {
  static Map<String, Object> run(Program p, Result result, String source) {
    return Replay.map(
        "name",
        p.name(),
        "scenario",
        p.scenario(),
        "start",
        p.start(),
        "end",
        p.end(),
        "source",
        source,
        "stations",
        p.stations().stream()
            .map(
                s ->
                    Replay.map(
                        "name",
                        s.name(),
                        "capacity",
                        s.capacity(),
                        "berths",
                        s.berths(),
                        "boardingRate",
                        s.boardingRate(),
                        "minDwell",
                        s.minDwell(),
                        "maxDwell",
                        s.maxDwell()))
            .toList(),
        "routes",
        p.routes().stream()
            .map(r -> Replay.map("name", r.name(), "stops", r.stops(), "travel", r.travel()))
            .toList(),
        "frames",
        frames(result),
        "events",
        result.events().stream().map(Replay.Event::json).toList(),
        "decisions",
        result.decisions(),
        "summary",
        Replay.map(
            "passengers",
            result.passengers(),
            "completed",
            result.completed(),
            "unserved",
            result.unserved(),
            "averageWait",
            result.boardings() == 0 ? 0 : (double) result.waitSeconds() / result.boardings() / 60,
            "denied",
            result.denied(),
            "missed",
            result.missed(),
            "vehicles",
            result.used(),
            "berthWait",
            result.berthWaitSeconds()),
        "csv",
        result.csv(),
        "stationsCsv",
        result.stationsCsv());
  }

  record Leg(Object id, Object from, Object target, Object departedAt) {}

  static List<Map<String, Object>> frames(Result result) {
    // Offline replay knows the last scheduled arrival for each leg. Use it throughout
    // that leg so a later delay cannot make the schematic bus jump backwards.
    var arrivals = new HashMap<Leg, Long>();
    for (var frame : result.frames())
      for (var service : frame.services()) {
        var leg =
            new Leg(
                service.get("id"),
                service.get("from"),
                service.get("target"),
                service.get("departedAt"));
        arrivals.merge(leg, ((Number) service.get("arrivalAt")).longValue(), Math::max);
      }
    var frames = new ArrayList<Map<String, Object>>();
    for (var frame : result.frames()) {
      var services = new ArrayList<Map<String, Object>>();
      for (var service : frame.services()) {
        var copy = new LinkedHashMap<>(service);
        copy.put(
            "arrivalAt",
            arrivals.get(
                new Leg(
                    service.get("id"),
                    service.get("from"),
                    service.get("target"),
                    service.get("departedAt"))));
        services.add(Collections.unmodifiableMap(copy));
      }
      frames.add(
          Replay.map(
              "time",
              frame.time(),
              "metrics",
              frame.metrics(),
              "stations",
              frame.stations(),
              "services",
              services));
    }
    return List.copyOf(frames);
  }

  static String render(List<Map<String, Object>> runs) throws IOException {
    try (var resource = Viewer.class.getResourceAsStream("viewer.html")) {
      if (resource == null)
        throw new IOException("Viewer resource missing; run the metroflow launcher to rebuild");
      String template = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
      return template.replace("__METROFLOW_DATA__", json(Replay.map("version", 1, "runs", runs)));
    }
  }

  static String json(Object value) {
    if (value == null) return "null";
    if (value instanceof String s) {
      var out = new StringBuilder("\"");
      for (int i = 0; i < s.length(); i++) {
        char c = s.charAt(i);
        switch (c) {
          case '"' -> out.append("\\\"");
          case '\\' -> out.append("\\\\");
          case '\n' -> out.append("\\n");
          case '\r' -> out.append("\\r");
          case '\t' -> out.append("\\t");
          default -> {
            if (c < 32 || c == '<' || c == '>' || c == '&' || c == '\u2028' || c == '\u2029')
              out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            else out.append(c);
          }
        }
      }
      return out.append('"').toString();
    }
    if (value instanceof Number || value instanceof Boolean) return value.toString();
    if (value instanceof Map<?, ?> map) {
      var parts = new ArrayList<String>();
      for (var e : map.entrySet())
        parts.add(json(e.getKey().toString()) + ":" + json(e.getValue()));
      return "{" + String.join(",", parts) + "}";
    }
    if (value instanceof Iterable<?> items) {
      var parts = new ArrayList<String>();
      for (var item : items) parts.add(json(item));
      return "[" + String.join(",", parts) + "]";
    }
    throw new IllegalArgumentException("Unsupported viewer data");
  }
}
