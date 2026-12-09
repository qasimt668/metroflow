package metroflow;

import java.util.*;

/** Structured observations of engine state, independent of human-readable log parsing. */
final class Replay {
  record Event(int time, String message) {
    Map<String, Object> json() {
      return map("time", time, "type", message.split(" ", 2)[0], "message", message);
    }
  }

  record Frame(
      int time,
      Map<String, Object> metrics,
      List<Map<String, Object>> stations,
      List<Map<String, Object>> services) {
    Map<String, Object> json() {
      return map("time", time, "metrics", metrics, "stations", stations, "services", services);
    }
  }

  static Map<String, Object> map(Object... items) {
    var map = new LinkedHashMap<String, Object>();
    for (int i = 0; i < items.length; i += 2) map.put((String) items[i], items[i + 1]);
    return Collections.unmodifiableMap(map);
  }

  static Frame capture(Simulation sim) {
    var stations = new ArrayList<Map<String, Object>>();
    for (var st : sim.stops.values())
      stations.add(
          map(
              "name",
              st.spec.name(),
              "waiting",
              st.waiting(sim.now),
              "transferring",
              st.walking(sim.now),
              "boarding",
              st.loading,
              "exiting",
              st.exiting,
              "occupancy",
              st.occupancy(),
              "outside",
              st.outside(),
              "berths",
              st.active,
              "closed",
              sim.closed.contains(st.spec.name()),
              "boarded",
              st.boarded,
              "alighted",
              st.alighted));
    var services = new ArrayList<Map<String, Object>>();
    for (var s : sim.services) {
      var route = sim.routes.get(s.route);
      String target = route.stops().get(Math.min(s.next, route.stops().size() - 1));
      String status;
      if (s.brokenAt >= 0) status = "broken";
      else if (s.done) status = s.next >= route.stops().size() ? "complete" : "cancelled";
      else if (s.atStop) status = "dwelling";
      else if (!s.started) status = "scheduled";
      else if (s.due <= sim.now)
        status = sim.closed.contains(target) && !sim.skipped(s, target) ? "blocked" : "queued";
      else status = s.previousStop == null ? "scheduled" : "moving";
      services.add(
          map(
              "id",
              s.name,
              "vehicle",
              s.vehicle,
              "route",
              s.route,
              "status",
              status,
              "load",
              s.load,
              "capacity",
              sim.vehicles.get(s.vehicle).capacity(),
              "target",
              target,
              "from",
              s.previousStop == null ? target : s.previousStop,
              "departedAt",
              s.departedAt,
              "arrivalAt",
              s.due,
              "frozenAt",
              s.brokenAt,
              "started",
              s.started,
              "doorsClose",
              s.departure,
              "priority",
              s.priority));
    }
    long onVehicles =
        sim.groups.stream().filter(g -> g.aboard != null).mapToLong(g -> g.count).sum();
    return new Frame(
        sim.now,
        map(
            "arrived",
            sim.arrived,
            "completed",
            sim.completed,
            "abandoned",
            sim.abandoned,
            "onVehicles",
            onVehicles,
            "boardings",
            sim.boarded,
            "denied",
            sim.denied,
            "missed",
            sim.missed,
            "averageWait",
            sim.boarded == 0 ? 0 : (double) sim.wait / sim.boarded / 60),
        List.copyOf(stations),
        List.copyOf(services));
  }
}
