package metroflow;

import java.util.*;

/** Event-driven, single-writer simulation of concurrent services and station resources. */
final class Simulation {
  final Program p;
  final boolean recordReplay;
  final boolean recordTrace;
  final AdaptiveController controller;
  final int maxReplayFrames;
  final long maxReplayCells;
  long replayCells;
  final Map<String, Route> routes;
  final Map<String, Vehicle> vehicles;
  final Map<String, StopState> stops = new LinkedHashMap<>();
  final Map<String, Service> named = new HashMap<>();
  final List<Service> services = new ArrayList<>();
  final List<Group> groups = new ArrayList<>();
  final Set<String> closed = new HashSet<>(), broken = new HashSet<>(), used = new HashSet<>();
  final Map<String, Integer> fired = new HashMap<>();
  final Map<String, Set<String>> bypass = new HashMap<>();
  final Map<String, String> busy = new HashMap<>();
  final NavigableMap<Integer, List<Batch>> arrivals = new TreeMap<>();
  final Map<Demand, Integer> demandOrder = new HashMap<>();
  final Map<String, Map<String, Integer>> routePositions = new HashMap<>();
  final Map<Integer, List<Disruption>> events = new HashMap<>();
  final PriorityQueue<Integer> calendar = new PriorityQueue<>();
  final Set<Integer> scheduled = new HashSet<>();
  final List<String> log = new ArrayList<>(), timeline = new ArrayList<>();
  int now, peakLoad;
  long arrived;
  final List<Replay.Frame> replayFrames = new ArrayList<>();
  final List<Replay.Event> replayEvents = new ArrayList<>();
  long sequence, boarded, completed, wait, denied, missed, abandoned, dwell, berthWait;
  double peakRatio;
  long processedEvents;

  record Batch(Demand source, int count) {}

  record Exit(long time, int count) {}

  record Departure(Service service, String stop, boolean skipped) {}

  static final class Service {
    final String name, route, vehicle;
    final int priority, order;
    final Map<Long, Integer> denied = new HashMap<>();
    int next, load, queued = -1;
    long due, delay, departure, deadline, loading;
    boolean started, done, atStop, berth;
    String previousStop;
    int departedAt;
    int brokenAt = -1;

    Service(String n, String r, String v, int time, int priority, int order) {
      name = n;
      route = r;
      vehicle = v;
      due = time;
      this.priority = priority;
      this.order = order;
    }
  }

  static final class Group {
    final Demand source;
    final long sequence;
    int count, leg, ready;
    Service aboard;
    boolean admitted, abandoned;

    Group(Demand d, int count, int leg, int ready, long seq) {
      source = d;
      this.count = count;
      this.leg = leg;
      this.ready = ready;
      sequence = seq;
    }

    String origin() {
      return leg == 0 ? source.from() : source.via();
    }

    String destination() {
      return leg == 0 && source.via() != null ? source.via() : source.to();
    }
  }

  static final class StopState {
    final Station spec;
    final List<Group> queue = new ArrayList<>();
    final PriorityQueue<Exit> exits = new PriorityQueue<>(Comparator.comparingLong(Exit::time));
    int active;
    long exiting, loading, alighted, boarded, abandoned, peakOccupancy, peakOutside;

    StopState(Station s) {
      spec = s;
    }

    long waiting(int time) {
      return queue.stream()
          .filter(g -> g.admitted && g.ready <= time)
          .mapToLong(g -> g.count)
          .sum();
    }

    long walking(int time) {
      return queue.stream().filter(g -> g.admitted && g.ready > time).mapToLong(g -> g.count).sum();
    }

    long outside() {
      return queue.stream().filter(g -> !g.admitted).mapToLong(g -> g.count).sum();
    }

    long occupancy() {
      return exiting
          + loading
          + queue.stream().filter(g -> g.admitted).mapToLong(g -> g.count).sum();
    }
  }

  Simulation(Program p) {
    this(p, false);
  }

  Simulation(Program p, boolean recordReplay) {
    this(p, recordReplay, Integer.MAX_VALUE, Long.MAX_VALUE);
  }

  Simulation(Program p, boolean recordReplay, int maxReplayFrames, long maxReplayCells) {
    this(p, recordReplay, maxReplayFrames, maxReplayCells, true);
  }

  Simulation(Program p, boolean recordReplay, int maxReplayFrames, long maxReplayCells, boolean recordTrace) {
    this.maxReplayFrames = maxReplayFrames;
    this.maxReplayCells = maxReplayCells;
    this.p = p;
    this.recordReplay = recordReplay;
    this.recordTrace = recordTrace;
    routes = Validator.index(p.routes(), Route::name, Route::at);
    for (var r : p.routes()) {
      var positions = new HashMap<String, Integer>();
      for (int i = 0; i < r.stops().size(); i++) positions.put(r.stops().get(i), i);
      routePositions.put(r.name(), positions);
    }
    vehicles = Validator.index(p.vehicles(), Vehicle::name, Vehicle::at);
    for (var s : p.stations()) stops.put(s.name(), new StopState(s));
    for (var t : p.trips()) {
      var s =
          new Service(
              t.name(), t.route(), t.vehicle(), t.departure(), t.priority(), services.size());
      services.add(s);
      named.put(t.name(), s);
      schedule(t.departure());
    }
    for (var e : p.events()) {
      events.computeIfAbsent(e.time(), k -> new ArrayList<>()).add(e);
      schedule(e.time());
    }
    for (var d : p.demands()) {
      demandOrder.put(d, demandOrder.size());
      int n = (d.until() - d.time()) / 60 + 1;
      for (int i = 0; i < n; i++) {
        int count = (int) ((long) (i + 1) * d.size() / n - (long) i * d.size() / n);
        if (count > 0) {
          int time = d.time() + i * 60;
          arrivals.computeIfAbsent(time, k -> new ArrayList<>()).add(new Batch(d, count));
          schedule(time);
        }
      }
    }
    schedule(p.start());
    schedule(p.end());
    timeline.add(
        "time,phase,station,waiting,transferring,boarding,exiting,occupancy,outside,active_berths");
    controller = p.control() == null ? null : new AdaptiveController(this, p.control());
  }

  void schedule(long time) {
    if (time >= now && time >= p.start() && time <= p.end() && scheduled.add((int) time))
      calendar.add((int) time);
  }

  static String clock(long second) {
    return second % 60 == 0
        ? "%02d:%02d".formatted(second / 3600, second / 60 % 60)
        : "%02d:%02d:%02d".formatted(second / 3600, second / 60 % 60, second % 60);
  }

  void say(String text) {
    if (recordTrace) log.add(clock(now) + " " + text);
    if (recordReplay) replayEvents.add(new Replay.Event(now, text));
  }

  String stop(Service s) {
    return routes.get(s.route).stops().get(s.next);
  }

  boolean skipped(Service s, String stop) {
    return bypass.getOrDefault(s.route, Set.of()).contains(stop);
  }

  boolean canServe(Service s, Group g) {
    return serves(s.route, g.origin(), g.destination())
        && !closed.contains(g.origin())
        && !closed.contains(g.destination())
        && !skipped(s, g.origin())
        && !skipped(s, g.destination())
        && (!g.source.accessible() || vehicles.get(s.vehicle).accessible());
  }

  boolean serves(String route, String from, String to) {
    var positions = routePositions.get(route);
    return positions.getOrDefault(to, -1) > positions.getOrDefault(from, Integer.MAX_VALUE);
  }

  long priority(Group g, Station s) {
    return (long) g.source.priority()
        + (s.aging() == 0 ? 0 : Math.max(0, now - g.ready) / (s.aging() * 60L));
  }

  PriorityQueue<Group> passengers(StopState s, boolean admitted) {
    var q =
        new PriorityQueue<Group>(
            Comparator.<Group>comparingLong(g -> priority(g, s.spec))
                .reversed()
                .thenComparingInt(g -> g.ready)
                .thenComparingInt(g -> demandOrder.get(g.source))
                .thenComparingLong(g -> g.sequence));
    for (var g : s.queue) if (g.admitted == admitted && g.ready <= now) q.add(g);
    return q;
  }

  void patience(Group g) {
    if (g.source.maxWait() > 0) schedule(g.ready + g.source.maxWait() * 60L);
  }

  Group split(Group g, int n) {
    g.count -= n;
    var part = new Group(g.source, n, g.leg, g.ready, sequence++);
    part.admitted = g.admitted;
    groups.add(part);
    return part;
  }

  void admit() {
    for (var s : stops.values()) {
      long room = Math.max(0, (long) s.spec.capacity() - s.occupancy());
      var q = passengers(s, false);
      while (room > 0 && !q.isEmpty()) {
        var g = q.remove();
        int n = (int) Math.min(room, g.count);
        if (n < g.count) {
          var part = split(g, n);
          part.admitted = true;
          s.queue.add(part);
        } else g.admitted = true;
        room -= n;
        say("ADMIT " + g.source.name() + " riders=" + n + " at=" + s.spec.name());
      }
    }
  }

  long routeQueue(String route) {
    return stops.values().stream()
        .flatMap(s -> s.queue.stream())
        .filter(
            g -> g.ready <= now && Validator.serves(routes.get(route), g.origin(), g.destination()))
        .mapToLong(g -> g.count)
        .sum();
  }

  long longest(StopState s) {
    return s.queue.stream()
        .filter(g -> g.ready <= now)
        .mapToLong(g -> now - g.ready)
        .max()
        .orElse(0);
  }

  boolean matches(Trigger t) {
    return switch (t.kind()) {
      case "queue" -> routeQueue(t.target()) > t.threshold();
      case "delayed" -> named.get(t.target()).delay > t.threshold() * 60L;
      case "waiting" -> stops.get(t.target()).waiting(now) > t.threshold();
      case "occupancy" -> stops.get(t.target()).occupancy() > t.threshold();
      case "outside" -> stops.get(t.target()).outside() > t.threshold();
      case "longest_wait" -> longest(stops.get(t.target())) > t.threshold() * 60L;
      default -> closed.contains(t.target());
    };
  }

  boolean eligible(Policy policy) {
    Integer last = fired.get(policy.name());
    return last == null || (policy.cooldown() > 0 && now - last >= policy.cooldown() * 60L);
  }

  void arm(List<Policy> policies) {
    for (var policy : policies)
      if (eligible(policy)) {
        var t = policy.trigger();
        if (matches(t)) schedule(now + 1L);
        if (t.kind().equals("longest_wait"))
          for (var g : stops.get(t.target()).queue) schedule(g.ready + t.threshold() * 60L + 1);
      }
  }

  void policies(List<Policy> policies, List<String> notes) {
    var claims = new HashSet<String>();
    for (var policy : policies) {
      if (!eligible(policy) || !matches(policy.trigger())) continue;
      fired.put(policy.name(), now);
      if (policy.cooldown() > 0) schedule(now + policy.cooldown() * 60L);
      say(
          "POLICY "
              + policy.name()
              + " priority="
              + policy.priority()
              + " reason="
              + policy.trigger().kind()
              + " "
              + policy.trigger().target());
      for (var a : policy.actions()) {
        String key =
            switch (a.kind()) {
              case "dispatch" -> "vehicle:" + a.target();
              case "hold" -> "trip:" + a.target();
              case "reroute" -> "route:" + a.target();
              default -> null;
            };
        if (key != null && !claims.add(key)) {
          say(
              "CONFLICT "
                  + policy.name()
                  + " resource="
                  + key
                  + " reason=higher ranked action already claimed resource");
          continue;
        }
        switch (a.kind()) {
          case "dispatch" -> {
            if (broken.contains(a.target())
                || used.contains(a.target())
                || busy.containsKey(a.target())) {
              say("REJECT dispatch " + a.target() + " reason=spare unavailable");
              break;
            }
            services.add(
                new Service(
                    "dispatch_" + policy.name() + "_" + services.size(),
                    a.route(),
                    a.target(),
                    now,
                    policy.priority(),
                    services.size()));
            used.add(a.target());
            say("DISPATCH " + a.target() + " to=" + a.route() + " reason=" + policy.name());
          }
          case "hold" -> {
            var s = named.get(a.target());
            if (s.started || s.done || s.due < now)
              say("REJECT hold " + s.name + " reason=trip already departed or unavailable");
            else {
              s.due += a.duration() * 60L;
              schedule(s.due);
              say("HOLD " + s.name + " +" + a.duration() + "m reason=" + policy.name());
            }
          }
          case "reroute" -> {
            bypass.computeIfAbsent(a.target(), k -> new HashSet<>()).add(a.route());
            say("REROUTE " + a.target() + " around=" + a.route() + " reason=" + policy.name());
          }
          case "notify" -> notes.add("NOTIFY " + a.target() + " reason=" + policy.name());
        }
      }
    }
  }

  void disruptions() {
    var list = events.getOrDefault(now, List.of());
    for (var e : list)
      if (e.kind().equals("close")) {
        closed.add(e.target());
        say("CLOSE " + e.target() + " reason=scheduled disruption");
      }
    for (var e : list)
      if (!e.kind().equals("close")) {
        if (e.kind().equals("delay")) {
          var s = named.get(e.target());
          if (!s.done) {
            s.delay += e.duration() * 60L;
            if (s.atStop) {
              s.departure += e.duration() * 60L;
              schedule(s.departure);
            } else {
              s.due += e.duration() * 60L;
              schedule(s.due);
            }
            say("DELAY " + s.name + " +" + e.duration() + "m reason=scheduled disruption");
          }
        } else {
          broken.add(e.target());
          say("BREAKDOWN " + e.target() + " reason=scheduled disruption");
          for (var s : services)
            if (s.vehicle.equals(e.target()) && !s.done) {
              if (s.atStop) {
                var st = stops.get(stop(s));
                if (s.berth) st.active--;
                st.loading -= s.loading;
                s.loading = 0;
                s.atStop = false;
                s.berth = false;
              }
              s.done = true;
              s.brokenAt = now;
              busy.remove(s.vehicle);
              for (var g : groups)
                if (g.aboard == s)
                  say("STRANDED " + g.source.name() + " riders=" + g.count + " trip=" + s.name);
            }
        }
      }
  }

  void release(Service s, List<Departure> departures) {
    String name = stop(s);
    var st = stops.get(name);
    departures.add(new Departure(s, name, skipped(s, name)));
    if (s.berth) st.active--;
    st.loading -= s.loading;
    s.loading = 0;
    s.berth = false;
    s.atStop = false;
    say("DEPART " + s.name + " from=" + name + " load=" + s.load);
    s.previousStop = name;
    s.departedAt = now;
    s.next++;
    if (s.next == routes.get(s.route).stops().size()) {
      s.done = true;
      busy.remove(s.vehicle);
      say("FINISH " + s.name);
    } else {
      s.due = now + routes.get(s.route).travel() * 60L;
      schedule(s.due);
    }
  }

  static long seconds(long n, int rate) {
    return rate == 0 ? 0 : (n * 60 + rate - 1) / rate;
  }

  List<Service> enterStops() {
    var q =
        new PriorityQueue<Service>(
            Comparator.<Service>comparingLong(
                    s -> {
                      var st = stops.get(stop(s)).spec;
                      return (long) s.priority
                          + (st.aging() == 0 ? 0 : Math.max(0, now - s.due) / (st.aging() * 60L));
                    })
                .reversed()
                .thenComparingLong(s -> s.due)
                .thenComparingInt(s -> s.order));
    for (var s : services) if (!s.done && !s.atStop && s.due <= now) q.add(s);
    var visits = new ArrayList<Service>();
    while (!q.isEmpty()) {
      var s = q.remove();
      String name = stop(s);
      var st = stops.get(name);
      if (!s.started) {
        if (busy.containsKey(s.vehicle)) {
          s.done = true;
          say("CANCEL " + s.name + " reason=vehicle still assigned to " + busy.get(s.vehicle));
          continue;
        }
        s.started = true;
        busy.put(s.vehicle, s.name);
        used.add(s.vehicle);
      }
      if (closed.contains(name) && !skipped(s, name)) {
        say("BLOCKED " + s.name + " at=" + name + " reason=closed stop; reroute required");
        continue;
      }
      if (skipped(s, name)) {
        s.atStop = true;
        s.departure = now;
        s.deadline = now;
        visits.add(s);
        continue;
      }
      if (st.active >= st.spec.berths()) {
        if (s.queued < 0) s.queued = now;
        say("BERTH_QUEUE " + s.name + " at=" + name + " priority=" + s.priority);
        continue;
      }
      st.active++;
      s.atStop = true;
      s.berth = true;
      visits.add(s);
      if (s.queued >= 0) {
        berthWait += now - s.queued;
        s.queued = -1;
      }
      s.denied.clear();
      s.deadline = now + st.spec.maxDwell();
      var alighters =
          groups.stream().filter(g -> g.aboard == s && g.destination().equals(name)).toList();
      long count = alighters.stream().mapToLong(g -> g.count).sum(),
          processing = seconds(count, st.spec.alightingRate());
      for (var g : alighters) {
        st.alighted += g.count;
        s.load -= g.count;
        g.aboard = null;
        if (g.source.via() != null && g.leg == 0) {
          g.leg = 1;
          g.admitted = true;
          g.ready = (int) Math.min(Integer.MAX_VALUE, now + processing + st.spec.transferTime());
          st.queue.add(g);
          schedule(g.ready);
          patience(g);
          say(
              "TRANSFER "
                  + g.source.name()
                  + " riders="
                  + g.count
                  + " at="
                  + name
                  + " ready="
                  + clock(g.ready));
        } else {
          completed += g.count;
          st.exiting += g.count;
          long exit = now + processing + st.spec.exitTime();
          st.exits.add(new Exit(exit, g.count));
          schedule(exit);
          say("ALIGHT " + g.source.name() + " riders=" + g.count + " at=" + name);
          g.count = 0;
        }
      }
      s.departure = now + st.spec.minDwell() + processing;
      if (s.departure > s.deadline)
        say("DWELL_OVERRIDE " + s.name + " reason=mandatory alighting exceeds max_dwell");
    }
    return visits;
  }

  void board(List<Service> visits) {
    admit();
    var buses = new ArrayList<Service>();
    for (var s : services) if (s.atStop && !s.done && !visits.contains(s)) buses.add(s);
    buses.addAll(visits);
    for (var s : buses) {
      var st = stops.get(stop(s));
      boolean entering = visits.contains(s);
      long previous = s.departure, count = 0, budget = Math.max(0, s.deadline - s.departure);
      long limit =
          s.departure > s.deadline
              ? 0
              : st.spec.boardingRate() == 0 ? Long.MAX_VALUE : budget * st.spec.boardingRate() / 60;
      var q = passengers(st, true);
      var selected = new ArrayList<Group>();
      if (!skipped(s, stop(s)))
        while (!q.isEmpty()) {
          var g = q.remove();
          if (!canServe(s, g)) continue;
          int room = vehicles.get(s.vehicle).capacity() - s.load,
              n = (int) Math.min(g.count, Math.min(room, Math.max(0, limit - count)));
          if (n < g.count) {
            int rejected = g.count - n, old = s.denied.getOrDefault(g.sequence, 0);
            if (rejected > old) {
              denied += rejected - old;
              say(
                  "DENIED "
                      + g.source.name()
                      + " riders="
                      + (rejected - old)
                      + " trip="
                      + s.name
                      + " reason="
                      + (room < g.count ? "capacity" : "dwell_limit"));
            }
            s.denied.put(g.sequence, Math.max(old, rejected));
          }
          if (n == 0) continue;
          Group part;
          if (n < g.count) part = split(g, n);
          else {
            part = g;
            st.queue.remove(g);
          }
          part.aboard = s;
          s.load += n;
          selected.add(part);
          count += n;
        }
      s.departure += seconds(count, st.spec.boardingRate());
      s.loading += count;
      st.loading += count;
      st.boarded += count;
      boarded += count;
      for (var g : selected) {
        wait += (long) g.count * (now - g.ready);
        say(
            "BOARD "
                + g.source.name()
                + " riders="
                + g.count
                + " trip="
                + s.name
                + " at="
                + stop(s)
                + " doors_close="
                + clock(s.departure));
      }
      peakLoad = Math.max(peakLoad, s.load);
      peakRatio = Math.max(peakRatio, (double) s.load / vehicles.get(s.vehicle).capacity());
      dwell += entering ? s.departure - now : s.departure - previous;
      if (entering && s.departure > now)
        say(
            "DWELL "
                + s.name
                + " at="
                + stop(s)
                + " seconds="
                + (s.departure - now)
                + " boarding="
                + count);
      else if (!entering && s.departure > previous)
        say(
            "DOORS_EXTENDED "
                + s.name
                + " until="
                + clock(s.departure)
                + " additional_boarding="
                + count);
      schedule(s.departure);
    }
  }

  void missed(List<Departure> departures) {
    for (var d : departures) {
      var s = d.service();
      if (d.skipped()
          || routes.get(s.route).stops().indexOf(d.stop())
              == routes.get(s.route).stops().size() - 1) continue;
      var upstream = new LinkedHashMap<String, Long>();
      for (var g : groups)
        if (g.count > 0
            && !g.abandoned
            && g.leg == 0
            && g.source.via() != null
            && g.source.via().equals(d.stop())
            && g.aboard != s
            && Validator.serves(routes.get(s.route), d.stop(), g.source.to())
            && !closed.contains(g.source.to())
            && !skipped(s, g.source.to())
            && (!g.source.accessible() || vehicles.get(s.vehicle).accessible()))
          upstream.merge(g.source.name(), (long) g.count, Long::sum);
      for (var e : upstream.entrySet()) {
        missed += e.getValue();
        say("MISSED_TRANSFER " + e.getKey() + " riders=" + e.getValue() + " connection=" + s.name);
      }
    }
  }

  void expire() {
    for (var st : stops.values()) {
      var it = st.queue.iterator();
      while (it.hasNext()) {
        var g = it.next();
        if (g.source.maxWait() > 0 && now >= g.ready + g.source.maxWait() * 60L) {
          g.abandoned = true;
          abandoned += g.count;
          st.abandoned += g.count;
          it.remove();
          say(
              "ABANDON "
                  + g.source.name()
                  + " riders="
                  + g.count
                  + " at="
                  + st.spec.name()
                  + " reason=max_wait");
        }
      }
    }
  }

  void exits() {
    for (var st : stops.values())
      while (!st.exits.isEmpty() && st.exits.peek().time() <= now) {
        var e = st.exits.remove();
        st.exiting -= e.count();
        say("EXIT " + st.spec.name() + " riders=" + e.count());
      }
  }

  void snapshot(String phase) {
    for (var st : stops.values()) {
      st.peakOccupancy = Math.max(st.peakOccupancy, st.occupancy());
      st.peakOutside = Math.max(st.peakOutside, st.outside());
      if (recordTrace) timeline.add(
          clock(now)
              + ","
              + phase
              + ","
              + Result.quote(st.spec.name())
              + ","
              + st.waiting(now)
              + ","
              + st.walking(now)
              + ","
              + st.loading
              + ","
              + st.exiting
              + ","
              + st.occupancy()
              + ","
              + st.outside()
              + ","
              + st.active);
    }
  }

  boolean invariants() {
    var loads = new IdentityHashMap<Service, Long>();
    long remaining = 0;
    for (var group : groups) {
      remaining += group.count;
      if (group.aboard != null) loads.merge(group.aboard, (long) group.count, Long::sum);
    }
    for (var st : stops.values()) {
      if (st.active < 0 || st.active > st.spec.berths() || st.loading < 0 || st.exiting < 0)
        return false;
      for (var g : st.queue)
        if (g.count <= 0 || g.aboard != null || g.abandoned || !g.origin().equals(st.spec.name()))
          return false;
    }
    for (var s : services)
      if (s.load < 0
          || s.load > vehicles.get(s.vehicle).capacity()
          || s.load != loads.getOrDefault(s, 0L))
        return false;
    return completed + remaining == arrived;
  }

  Result run() {
    var policies =
        p.policies().stream()
            .sorted(
                Comparator.comparingInt(Policy::priority)
                    .reversed()
                    .thenComparingInt(Policy::order))
            .toList();
    while (!calendar.isEmpty()) {
      now = calendar.remove();
      processedEvents++;
      var departures = new ArrayList<Departure>();
      var notes = new ArrayList<String>();
      disruptions();
      exits();
      if (controller != null) controller.protectDepartures();
      for (var s : services) if (s.atStop && !s.done && s.departure <= now) release(s, departures);
      for (var batch : arrivals.getOrDefault(now, List.of())) {
        var g = new Group(batch.source(), batch.count(), 0, now, sequence++);
        groups.add(g);
        arrived += batch.count();
        stops.get(g.origin()).queue.add(g);
        patience(g);
        say("ARRIVE " + g.source.name() + " riders=" + g.count);
      }
      admit();
      snapshot("before_service");
      policies(policies, notes);
      if (controller != null) controller.evaluate();
      boolean released;
      do {
        var visits = enterStops();
        exits();
        snapshot("after_alighting");
        board(visits);
        released = false;
        for (var s : visits)
          if (s.departure <= now) {
            release(s, departures);
            released = true;
          }
      } while (released);
      missed(departures);
      expire();
      exits();
      admit();
      snapshot("after_service");
      notes.forEach(this::say);
      arm(policies);
      assert invariants() : "simulation accounting/resource invariant failed";
      if (recordReplay) {
        replayCells += stops.size() + services.size();
        if (replayFrames.size() >= maxReplayFrames || replayCells > maxReplayCells)
          throw new IllegalArgumentException(
              "GUI replay is too large. Shorten the scenario or reduce demand/trips; use the CLI"
                  + " for larger experiments.");
        replayFrames.add(Replay.capture(this));
      }
    }
    long total = p.demands().stream().mapToLong(Demand::size).sum(), unfinished = 0;
    var rows = new ArrayList<StationResult>();
    for (var st : stops.values()) {
      for (var g : st.queue) unfinished += (long) g.count * Math.max(0, p.end() - g.ready);
      rows.add(
          new StationResult(
              st.spec.name(),
              st.waiting(now),
              st.walking(now),
              st.loading,
              st.exiting,
              st.occupancy(),
              st.outside(),
              st.peakOccupancy,
              st.peakOutside,
              st.alighted,
              st.boarded,
              st.abandoned));
    }
    return new Result(
        List.copyOf(log),
        p.scenario(),
        total,
        completed,
        total - completed,
        boarded,
        wait,
        denied,
        missed,
        peakLoad,
        peakRatio,
        used.size(),
        vehicles.size(),
        abandoned,
        unfinished,
        dwell,
        berthWait,
        List.copyOf(rows),
        List.copyOf(timeline),
        List.copyOf(replayFrames),
        List.copyOf(replayEvents),
        controller == null ? List.of() : List.copyOf(controller.decisions),
        processedEvents,
        controller == null ? 0 : controller.dispatches,
        controller == null ? 0 : controller.holdSeconds);
  }
}
