package metroflow;

import java.util.*;

/**
 * Reproducible synthetic demand; every station is reported, but impossible journeys are never
 * invented.
 */
final class RandomDemand {
  record Draw(Program program, List<Map<String, Object>> plan) {}

  static Draw generate(Program p, long seed, int minimum, int maximum, int spread) {
    if (minimum < 0 || maximum < minimum || maximum > 5000)
      throw new IllegalArgumentException(
          "Passenger range must satisfy 0 <= minimum <= maximum <= 5000");
    if (spread < 0 || spread > 60)
      throw new IllegalArgumentException("Arrival spread must be 0..60 minutes");
    var random = new Random(seed);
    var demands = new ArrayList<Demand>();
    var plan = new ArrayList<Map<String, Object>>();
    for (int i = 0; i < p.stations().size(); i++) {
      var station = p.stations().get(i);
      var destinations = new LinkedHashSet<String>();
      for (var route : p.routes()) {
        int from = route.stops().indexOf(station.name());
        if (from >= 0) destinations.addAll(route.stops().subList(from + 1, route.stops().size()));
      }
      if (destinations.isEmpty()) {
        plan.add(
            Replay.map(
                "station",
                station.name(),
                "destination",
                "—",
                "passengers",
                0,
                "reason",
                "No outbound route; add a return route to create departures here"));
        continue;
      }
      int count = minimum + random.nextInt(maximum - minimum + 1);
      String destination = new ArrayList<>(destinations).get(random.nextInt(destinations.size()));
      if (count > 0)
        demands.add(
            new Demand(
                station.at(),
                "generated_riders_" + (i + 1),
                station.name(),
                destination,
                null,
                count,
                p.start(),
                Math.min(p.end(), p.start() + spread * 60),
                false,
                0,
                0));
      plan.add(
          Replay.map(
              "station",
              station.name(),
              "destination",
              destination,
              "passengers",
              count,
              "reason",
              count == 0
                  ? "Zero drawn from the configured range"
                  : "Generated priority 0; FIFO ties and station aging apply"));
    }
    var changed =
        new Program(
            p.name(),
            p.stations(),
            p.depots(),
            p.routes(),
            p.vehicles(),
            p.trips(),
            List.copyOf(demands),
            p.events(),
            p.policies(),
            p.scenario(),
            p.start(),
            p.end(),
            p.objects(), p.control());
    Validator.validate(changed);
    return new Draw(changed, List.copyOf(plan));
  }

  static List<Map<String, Object>> declared(Program p) {
    var rows = new ArrayList<Map<String, Object>>();
    for (var s : p.stations()) {
      var ds = p.demands().stream().filter(d -> d.from().equals(s.name())).toList();
      rows.add(
          Replay.map(
              "station",
              s.name(),
              "destination",
              String.join(", ", ds.stream().map(Demand::to).distinct().toList()),
              "passengers",
              ds.stream().mapToLong(Demand::size).sum(),
              "reason",
              "Uses declared passenger groups, priorities and accessibility constraints"));
    }
    return List.copyOf(rows);
  }
}
