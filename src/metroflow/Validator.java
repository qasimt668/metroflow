package metroflow;

import java.util.*;
import java.util.function.Function;

final class Validator {
  static void require(boolean ok, Token at, String message) {
    if (!ok) throw new LanguageError(at, message);
  }

  static <T> Map<String, T> index(List<T> items, Function<T, String> name, Function<T, Token> at) {
    var result = new LinkedHashMap<String, T>();
    for (T item : items)
      require(
          result.putIfAbsent(name.apply(item), item) == null,
          at.apply(item),
          "duplicate name '" + name.apply(item) + "'");
    return result;
  }

  static boolean serves(Route r, String from, String to) {
    return r.stops().contains(from) && r.stops().indexOf(to) > r.stops().indexOf(from);
  }

  static void validate(Program p) {
    var stations = index(p.stations(), Station::name, Station::at);
    var routes = index(p.routes(), Route::name, Route::at);
    var vehicles = index(p.vehicles(), Vehicle::name, Vehicle::at);
    var trips = index(p.trips(), Trip::name, Trip::at);
    index(p.demands(), Demand::name, Demand::at);
    index(p.policies(), Policy::name, Policy::at);
    Token root = new Token("", 1, 1, false);
    if (p.control() != null) {
      var c = p.control();
      require(c.horizon() >= 1 && c.horizon() <= 60, c.at(), "controller horizon must be 1..60 minutes");
      require(c.maxWait() >= 1 && c.maxWait() <= 60, c.at(), "controller max_wait must be 1..60 minutes");
      require(c.maxHold() >= 0 && c.maxHold() <= 300, c.at(), "controller max_hold must be 0..300 seconds");
      require(c.cooldown() >= 1 && c.cooldown() <= 60, c.at(), "controller cooldown must be 1..60 minutes");
      require(c.reserve() >= 0, c.at(), "controller reserve must be nonnegative");
      require(Set.of("balanced", "waiting", "connections").contains(c.objective()),
          c.at(), "controller objective must be balanced, waiting or connections");
    }
    require(p.end() > p.start(), root, "scenario end must be after start (same day)");
    require(!routes.isEmpty(), root, "network needs at least one route");
    for (var s : p.stations()) {
      require(
          s.capacity() > 0 && s.berths() > 0,
          s.at(),
          "station capacity and berths must be positive");
      require(
          s.boardingRate() >= 0 && s.alightingRate() >= 0,
          s.at(),
          "station rates must be nonnegative");
      require(
          s.minDwell() >= 0 && s.maxDwell() >= s.minDwell() && s.maxDwell() <= 86400,
          s.at(),
          "max_dwell must be >= min_dwell and <= 86400 seconds");
      require(
          s.exitTime() >= 0
              && s.exitTime() <= 86400
              && s.transferTime() >= 0
              && s.transferTime() <= 86400
              && s.aging() >= 0
              && s.aging() <= 1440,
          s.at(),
          "invalid station times");
    }
    for (var r : p.routes()) {
      require(r.stops().size() >= 2, r.at(), "route needs at least two stops");
      require(
          new HashSet<>(r.stops()).size() == r.stops().size(),
          r.at(),
          "repeated stops are not supported");
      require(
          r.travel() > 0 && r.travel() <= 1440,
          r.at(),
          "travel must be 1..1440 minutes per segment");
      for (String s : r.stops())
        require(stations.containsKey(s), r.at(), "unknown stop '" + s + "'");
    }
    for (var v : p.vehicles()) {
      require(v.capacity() > 0, v.at(), "capacity must be positive");
      require(
          v.spare() ? p.depots().contains(v.home()) : routes.containsKey(v.home()),
          v.at(),
          "unknown vehicle route/depot '" + v.home() + "'");
    }
    for (var t : p.trips()) {
      require(routes.containsKey(t.route()), t.at(), "unknown route '" + t.route() + "'");
      require(vehicles.containsKey(t.vehicle()), t.at(), "unknown vehicle '" + t.vehicle() + "'");
      var v = vehicles.get(t.vehicle());
      require(
          !v.spare() && v.home().equals(t.route()),
          t.at(),
          "scheduled vehicle must belong to trip route");
      require(
          t.departure() >= p.start() && t.departure() <= p.end(),
          t.at(),
          "trip departure outside scenario");
      long finish =
          t.departure()
              + 60L * routes.get(t.route()).travel() * (routes.get(t.route()).stops().size() - 1);
      for (var other : p.trips())
        if (other != t
            && other.vehicle().equals(t.vehicle())
            && other.departure() >= t.departure()
            && other.departure() <= finish)
          require(false, other.at(), "overlapping trips for vehicle '" + t.vehicle() + "'");
    }
    for (var d : p.demands()) {
      require(d.size() > 0, d.at(), "group_size must be positive");
      require(
          d.time() >= p.start() && d.until() >= d.time() && d.until() <= p.end(),
          d.at(),
          "demand arrival outside scenario or invalid window");
      require(d.maxWait() <= 1440, d.at(), "max_wait must not exceed 1440 minutes");
      require(
          stations.containsKey(d.from()) && stations.containsKey(d.to()),
          d.at(),
          "unknown demand stop");
      var legs = d.via() == null ? List.of(d.from(), d.to()) : List.of(d.from(), d.via(), d.to());
      require(new HashSet<>(legs).size() == legs.size(), d.at(), "demand stops must differ");
      for (int i = 0; i < legs.size() - 1; i++) {
        String from = legs.get(i), to = legs.get(i + 1);
        require(
            p.routes().stream().anyMatch(r -> serves(r, from, to)),
            d.at(),
            "no directed route from '" + from + "' to '" + to + "'");
      }
    }
    for (var e : p.events()) {
      require(e.time() >= p.start() && e.time() <= p.end(), e.at(), "event outside scenario");
      require(
          switch (e.kind()) {
            case "delay" -> trips.containsKey(e.target());
            case "close" -> stations.containsKey(e.target());
            default -> vehicles.containsKey(e.target());
          },
          e.at(),
          "unknown event target '" + e.target() + "'");
      require(
          !e.kind().equals("delay") || (e.duration() > 0 && e.duration() <= 1440),
          e.at(),
          "delay must be 1..1440 minutes");
    }
    for (var policy : p.policies()) {
      var t = policy.trigger();
      require(
          policy.priority() >= 0
              && policy.cooldown() >= 0
              && policy.cooldown() <= 1440
              && t.threshold() >= 0,
          policy.at(),
          "policy priority/threshold must be nonnegative; cooldown must be 0..1440");
      require(
          Set.of("queue", "delayed", "closed", "waiting", "occupancy", "outside", "longest_wait")
              .contains(t.kind()),
          policy.at(),
          "unknown trigger '" + t.kind() + "'");
      require(
          switch (t.kind()) {
            case "queue" -> routes.containsKey(t.target());
            case "delayed" -> trips.containsKey(t.target());
            default -> stations.containsKey(t.target());
          },
          policy.at(),
          "unknown trigger target '" + t.target() + "'");
      for (var a : policy.actions())
        switch (a.kind()) {
          case "dispatch" -> {
            require(
                vehicles.containsKey(a.target()) && vehicles.get(a.target()).spare(),
                policy.at(),
                "dispatch requires a declared spare");
            require(routes.containsKey(a.route()), policy.at(), "unknown dispatch route");
          }
          case "hold" -> {
            require(trips.containsKey(a.target()), policy.at(), "unknown hold trip");
            require(
                a.duration() > 0 && a.duration() <= 1440,
                policy.at(),
                "hold must be 1..1440 minutes");
          }
          case "reroute" ->
              require(
                  routes.containsKey(a.target())
                      && routes.get(a.target()).stops().contains(a.route()),
                  policy.at(),
                  "reroute requires a route and a stop on that route");
          case "notify" -> {}
          default -> require(false, policy.at(), "unknown action '" + a.kind() + "'");
        }
    }
  }
}
