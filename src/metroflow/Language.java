package metroflow;

import java.util.*;

class LanguageError extends RuntimeException {
  LanguageError(Token t, String message) {
    super(t.line() + ":" + t.column() + ": " + message);
  }
}

record Token(String text, int line, int column, boolean quoted) {}

final class Syntax {
  final List<Token> tokens = new ArrayList<>();
  int pos;

  Syntax(String source) {
    int i = 0, line = 1, col = 1;
    while (i < source.length()) {
      char c = source.charAt(i);
      if (Character.isWhitespace(c)) {
        i++;
        if (c == '\n') {
          line++;
          col = 1;
        } else col++;
        continue;
      }
      if (c == '#' || (c == '/' && i + 1 < source.length() && source.charAt(i + 1) == '/')) {
        while (i < source.length() && source.charAt(i) != '\n') {
          i++;
          col++;
        }
        continue;
      }
      int l = line, k = col;
      var text = new StringBuilder();
      boolean quoted = c == '"';
      if (quoted) {
        i++;
        col++;
        while (i < source.length() && source.charAt(i) != '"') {
          char v = source.charAt(i++);
          col++;
          if (v == '\n') throw new LanguageError(new Token("", l, k, true), "unterminated string");
          if (v == '\\') {
            if (i >= source.length()) break;
            v = source.charAt(i++);
            col++;
            if (v != '"' && v != '\\')
              throw new LanguageError(new Token("", l, k, true), "invalid string escape");
          }
          text.append(v);
        }
        if (i >= source.length())
          throw new LanguageError(new Token("", l, k, true), "unterminated string");
        i++;
        col++;
      } else if (Character.isLetterOrDigit(c) || c == '_') {
        while (i < source.length()
            && (Character.isLetterOrDigit(source.charAt(i)) || source.charAt(i) == '_')) {
          text.append(source.charAt(i++));
          col++;
        }
      } else {
        String pair = i + 1 < source.length() ? source.substring(i, i + 2) : "";
        if (Set.of("->", "==", "!=", "<=", ">=", "&&", "||").contains(pair)) {
          text.append(pair);
          i += 2;
          col += 2;
        } else if ("{}:>,;().=+-*/%!<".indexOf(c) >= 0) {
          text.append(c);
          i++;
          col++;
        } else
          throw new LanguageError(new Token("", l, k, false), "unexpected character '" + c + "'");
      }
      tokens.add(new Token(text.toString(), l, k, quoted));
    }
    tokens.add(new Token("<eof>", line, col, false));
  }

  Token peek() {
    return tokens.get(pos);
  }

  boolean at(String s) {
    return !peek().quoted() && peek().text().equals(s);
  }

  boolean take(String s) {
    if (at(s)) {
      pos++;
      return true;
    }
    return false;
  }

  Token need(String s) {
    if (!at(s))
      throw new LanguageError(peek(), "expected '" + s + "', found '" + peek().text() + "'");
    return tokens.get(pos++);
  }

  String name() {
    Token t = peek();
    if (!t.quoted() && !t.text().matches("[A-Za-z_][A-Za-z_0-9]*"))
      throw new LanguageError(t, "expected name");
    pos++;
    return t.text();
  }

  int integer() {
    Token t = peek();
    if (t.quoted() || !t.text().matches("[0-9]+"))
      throw new LanguageError(t, "expected nonnegative integer");
    pos++;
    try {
      return Integer.parseInt(t.text());
    } catch (NumberFormatException e) {
      throw new LanguageError(t, "integer too large");
    }
  }

  int time() {
    Token t = peek();
    int h = integer();
    need(":");
    int m = integer();
    if (h > 23 || m > 59) throw new LanguageError(t, "time must be 00:00 through 23:59");
    return (h * 60 + m) * 60;
  }
}

record Station(
    Token at,
    String name,
    int capacity,
    int berths,
    int boardingRate,
    int alightingRate,
    int minDwell,
    int maxDwell,
    int exitTime,
    int transferTime,
    int aging) {}

record Route(Token at, String name, List<String> stops, int travel) {}

record Vehicle(
    Token at, String name, String home, boolean spare, int capacity, boolean accessible) {}

record Trip(Token at, String name, String route, String vehicle, int departure, int priority) {}

record Demand(
    Token at,
    String name,
    String from,
    String to,
    String via,
    int size,
    int time,
    int until,
    boolean accessible,
    int priority,
    int maxWait) {}

record Disruption(Token at, String kind, String target, int time, int duration) {}

record Trigger(String kind, String target, int threshold) {}

record Action(String kind, String target, String route, int duration) {}

record Policy(
    Token at,
    String name,
    int priority,
    Trigger trigger,
    List<Action> actions,
    int order,
    int cooldown) {}

record Control(Token at, String name, int horizon, int maxWait, int maxHold,
    int cooldown, int reserve, String objective) {
  static Control defaults() {
    return new Control(new Token("controller", 1, 1, false), "assistant", 10, 5, 60, 2, 0, "balanced");
  }
}

record Program(
    String name,
    List<Station> stations,
    Set<String> depots,
    List<Route> routes,
    List<Vehicle> vehicles,
    List<Trip> trips,
    List<Demand> demands,
    List<Disruption> events,
    List<Policy> policies,
    String scenario,
    int start,
    int end,
    Oop.Module objects,
    Control control) {
  Program withControl(Control value) {
    return new Program(name, stations, depots, routes, vehicles, trips, demands, events,
        policies, scenario, start, end, objects, value);
  }
}

final class Parser {
  final Syntax x;
  final Oop.Reader oop;

  Parser(String text) {
    x = new Syntax(text);
    oop = new Oop.Reader(x);
  }

  Program parse() {
    var definitions = new ArrayList<Oop.Def>();
    while (x.at("class") || x.at("interface")) definitions.add(oop.definition());
    x.need("network");
    String title = x.name();
    x.need("{");
    var stations = new ArrayList<Station>();
    var depots = new LinkedHashSet<String>();
    var routes = new ArrayList<Route>();
    var vehicles = new ArrayList<Vehicle>();
    var trips = new ArrayList<Trip>();
    var demands = new ArrayList<Demand>();
    var setup = new ArrayList<Oop.Stmt>();
    while (!x.take("}")) {
      Token t = x.peek();
      if (x.take("setup")) setup.add(oop.block());
      else if (x.take("stop") || x.take("station")) {
        String n = x.name();
        int cap = Integer.MAX_VALUE,
            berths = Integer.MAX_VALUE,
            board = 0,
            alight = 0,
            min = 0,
            max = 300,
            exit = 0,
            transfer = 0,
            aging = 0;
        var seen = new HashSet<String>();
        while (!x.peek().quoted()
            && Set.of(
                    "capacity",
                    "berths",
                    "boarding_rate",
                    "alighting_rate",
                    "min_dwell",
                    "max_dwell",
                    "exit_time",
                    "transfer_time",
                    "aging")
                .contains(x.peek().text())) {
          Token a = x.peek();
          String key = x.name();
          if (!seen.add(key)) throw new LanguageError(a, "duplicate station option");
          int v = x.integer();
          switch (key) {
            case "capacity" -> cap = v;
            case "berths" -> berths = v;
            case "boarding_rate" -> {
              board = v;
              x.need("per_minute");
            }
            case "alighting_rate" -> {
              alight = v;
              x.need("per_minute");
            }
            case "min_dwell" -> {
              min = v;
              x.need("seconds");
            }
            case "max_dwell" -> {
              max = v;
              x.need("seconds");
            }
            case "exit_time" -> {
              exit = v;
              x.need("seconds");
            }
            case "transfer_time" -> {
              transfer = v;
              x.need("seconds");
            }
            case "aging" -> {
              aging = v;
              x.need("minutes");
            }
          }
          if (v == 0 && Set.of("boarding_rate", "alighting_rate", "aging").contains(key))
            throw new LanguageError(a, key + " must be positive when specified");
        }
        stations.add(
            new Station(t, n, cap, berths, board, alight, min, max, exit, transfer, aging));
      } else if (x.take("depot")) {
        if (!depots.add(x.name())) throw new LanguageError(t, "duplicate depot");
      } else if (x.take("route")) {
        String n = x.name();
        x.need(":");
        var path = new ArrayList<String>();
        path.add(x.name());
        while (x.take("->")) path.add(x.name());
        x.need("travel");
        int travel = x.integer();
        x.need("minutes");
        routes.add(new Route(t, n, List.copyOf(path), travel));
      } else if (x.at("vehicle") || x.at("spare")) {
        boolean spare = x.take("spare");
        if (!spare) x.need("vehicle");
        String n = x.name();
        x.need(spare ? "at" : "on");
        String home = x.name();
        x.need("capacity");
        int cap = x.integer();
        vehicles.add(new Vehicle(t, n, home, spare, cap, x.take("accessible")));
      } else if (x.take("trip")) {
        String n = x.name();
        x.need("on");
        String r = x.name();
        x.need("using");
        String v = x.name();
        x.need("at");
        int time = x.time();
        trips.add(new Trip(t, n, r, v, time, x.take("priority") ? x.integer() : 0));
      } else if (x.take("demand")) {
        String n = x.name();
        x.need("from");
        String from = x.name();
        x.need("to");
        String to = x.name();
        String via = x.take("via") ? x.name() : null;
        x.need("group_size");
        int size = x.integer(), time, until;
        if (x.take("between")) {
          time = x.time();
          x.need("and");
          until = x.time();
        } else {
          x.need("at");
          time = x.time();
          until = time;
        }
        boolean accessible = false;
        int priority = 0, wait = 0;
        var seen = new HashSet<String>();
        while (x.at("accessible") || x.at("priority") || x.at("max_wait")) {
          Token a = x.peek();
          String key = x.name();
          if (!seen.add(key)) throw new LanguageError(a, "duplicate demand option");
          if (key.equals("accessible")) accessible = true;
          else if (key.equals("priority")) priority = x.integer();
          else {
            wait = x.integer();
            x.need("minutes");
            if (wait == 0) throw new LanguageError(a, "max_wait must be positive");
          }
        }
        demands.add(new Demand(t, n, from, to, via, size, time, until, accessible, priority, wait));
      } else
        throw new LanguageError(
            t, "expected station, route, vehicle, spare, trip, demand, depot or setup");
      x.take(";");
    }
    var events = new ArrayList<Disruption>();
    var policies = new ArrayList<Policy>();
    while (x.at("event") || x.at("policy")) {
      Token t = x.peek();
      if (x.take("event")) {
        x.need("at");
        int time = x.time();
        String kind = x.name();
        if (!Set.of("delay", "close", "breakdown").contains(kind))
          throw new LanguageError(t, "unknown event");
        String target = x.name();
        int duration = 0;
        if (kind.equals("delay")) {
          x.need("for");
          duration = x.integer();
          x.need("minutes");
        }
        events.add(new Disruption(t, kind, target, time, duration));
        x.take(";");
      } else {
        x.need("policy");
        String n = x.name();
        x.need("priority");
        int priority = x.integer(), cooldown = 0;
        if (x.take("cooldown")) {
          cooldown = x.integer();
          x.need("minutes");
          if (cooldown == 0) throw new LanguageError(t, "cooldown must be positive");
        }
        x.need("{");
        x.need("when");
        Trigger trigger = trigger(x);
        x.need("then");
        var actions = new ArrayList<Action>();
        do {
          actions.add(action(x));
        } while (x.take("and"));
        x.need("}");
        policies.add(
            new Policy(t, n, priority, trigger, List.copyOf(actions), policies.size(), cooldown));
      }
    }
    Control control = null;
    if (x.take("controller")) {
      Token at = x.tokens.get(x.pos - 1);
      String name = x.name();
      x.need("{");
      int horizon = 10, maxWait = 5, maxHold = 60, cooldown = 2, reserve = 0;
      String objective = "balanced";
      var seen = new HashSet<String>();
      while (!x.take("}")) {
        Token key = x.peek();
        String option = x.name();
        if (!seen.add(option)) throw new LanguageError(key, "duplicate controller option");
        switch (option) {
          case "horizon" -> { horizon = x.integer(); x.need("minutes"); }
          case "max_wait" -> { maxWait = x.integer(); x.need("minutes"); }
          case "max_hold" -> { maxHold = x.integer(); x.need("seconds"); }
          case "cooldown" -> { cooldown = x.integer(); x.need("minutes"); }
          case "reserve" -> reserve = x.integer();
          case "objective" -> objective = x.name();
          default -> throw new LanguageError(key, "unknown controller option '" + option + "'");
        }
        x.take(";");
      }
      control = new Control(at, name, horizon, maxWait, maxHold, cooldown, reserve, objective);
    }
    x.need("run");
    x.need("scenario");
    String scenario = x.name();
    x.need("from");
    int start = x.time();
    x.need("to");
    int end = x.time();
    x.take(";");
    if (x.take("report")) {
      do {
        Token t = x.peek();
        if (!Set.of(
                "wait_time",
                "crowding",
                "missed_transfers",
                "vehicle_use",
                "unserved",
                "stations",
                "dwell",
                "abandoned")
            .contains(x.name())) throw new LanguageError(t, "unknown report metric");
      } while (x.take(","));
      x.take(";");
    }
    x.need("<eof>");
    return new Program(
        title,
        stations,
        depots,
        routes,
        vehicles,
        trips,
        demands,
        events,
        policies,
        scenario,
        start,
        end,
        new Oop.Module(definitions, setup), control);
  }

  static Trigger trigger(Syntax x) {
    Token t = x.peek();
    String kind = x.name(), target = x.name();
    int threshold = 0;
    if (!kind.equals("closed")) {
      if (!Set.of("queue", "delayed", "waiting", "occupancy", "outside", "longest_wait")
          .contains(kind)) throw new LanguageError(t, "unknown trigger");
      x.need(">");
      threshold = x.integer();
      if (kind.equals("delayed") || kind.equals("longest_wait")) x.need("minutes");
    }
    return new Trigger(kind, target, threshold);
  }

  static Action action(Syntax x) {
    Token t = x.peek();
    String kind = x.name(), target = x.name(), route = null;
    int duration = 0;
    switch (kind) {
      case "dispatch" -> {
        x.need("to");
        route = x.name();
      }
      case "hold" -> {
        x.need("for");
        duration = x.integer();
        x.need("minutes");
      }
      case "reroute" -> {
        x.need("around");
        route = x.name();
      }
      case "notify" -> {}
      default -> throw new LanguageError(t, "unknown action");
    }
    return new Action(kind, target, route, duration);
  }
}
