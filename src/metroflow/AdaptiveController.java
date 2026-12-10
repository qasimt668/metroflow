package metroflow;

import java.util.*;

/** Deterministic, bounded look-ahead planner. Forecasts use declared demand, not future disruptions. */
final class AdaptiveController {
  final Simulation sim;
  final Control spec;
  final List<Map<String, Object>> decisions = new ArrayList<>();
  final Set<String> policyVehicles = new HashSet<>(), policyTrips = new HashSet<>();
  final Map<String, Integer> lastDispatch = new HashMap<>();
  final Map<Simulation.Service, Long> held = new IdentityHashMap<>();
  final Map<String, String> lastRisk = new HashMap<>();
  int nextReview, dispatches;
  long holdSeconds;

  static final class Need {
    final String origin, destination;
    final boolean accessible, transfer;
    final long ready, priority;
    long remaining;

    Need(String origin, String destination, boolean accessible, long ready, long priority, long count, boolean transfer) {
      this.origin = origin; this.destination = destination; this.accessible = accessible;
      this.ready = ready; this.priority = priority; remaining = count;
      this.transfer = transfer;
    }
  }

  record Choice(Vehicle vehicle, Route route, int start, long riders, long score) {}

  AdaptiveController(Simulation sim, Control spec) {
    this.sim = sim;
    this.spec = spec;
    nextReview = sim.p.start();
    for (var p : sim.p.policies()) for (var action : p.actions()) {
      if (action.kind().equals("dispatch")) policyVehicles.add(action.target());
      if (action.kind().equals("hold")) policyTrips.add(action.target());
    }
  }

  void decision(String action, String status, String target, String route, long passengers,
      long seconds, String reason) {
    decisions.add(Replay.map("time", sim.now, "action", action, "status", status,
        "target", target, "route", route, "passengers", passengers, "seconds", seconds,
        "reason", reason, "objective", spec.objective()));
    sim.say("CONTROLLER " + action.toUpperCase(Locale.ROOT) + " " + target + " status=" + status
        + " route=" + route + " passengers=" + passengers + " seconds=" + seconds + " reason=" + reason);
  }

  // An ETA from the current state; ignores future disruptions, berth queues and future boarding.
  long eta(Simulation.Service service, String stop) {
    var route = sim.routes.get(service.route);
    int index = sim.routePositions.get(service.route).getOrDefault(stop, -1);
    if (service.done || sim.broken.contains(service.vehicle) || index < service.next
        || !service.started && sim.busy.containsKey(service.vehicle)) return Long.MAX_VALUE;
    for (int i = service.next; i <= index; i++)
      if (sim.closed.contains(route.stops().get(i)) && !sim.skipped(service, route.stops().get(i)))
        return Long.MAX_VALUE;
    long time = service.atStop ? sim.now : Math.max(sim.now, service.due);
    if (index == service.next) return time;
    if (service.atStop) time = Math.max(sim.now, service.departure);
    else time += sim.stops.get(route.stops().get(service.next)).spec.minDwell();
    for (int i = service.next + 1; i <= index; i++) {
      time += route.travel() * 60L;
      if (i < index) time += sim.stops.get(route.stops().get(i)).spec.minDwell();
    }
    return time;
  }

  long transferReady(Simulation.Group group) {
    var feeder = group.aboard;
    String via = group.source.via();
    if (feeder == null || group.leg != 0 || via == null || sim.closed.contains(via)
        || sim.skipped(feeder, via)) return Long.MAX_VALUE;
    long arrival = eta(feeder, via);
    if (arrival == Long.MAX_VALUE) return arrival;
    long alighters = sim.groups.stream().filter(g -> g.aboard == feeder && g.destination().equals(via))
        .mapToLong(g -> g.count).sum();
    var station = sim.stops.get(via).spec;
    return arrival + Simulation.seconds(alighters, station.alightingRate()) + station.transferTime();
  }

  List<Need> forecast(long until) {
    var needs = new ArrayList<Need>();
    for (var station : sim.stops.values()) for (var g : station.queue)
      if (!g.abandoned && g.count > 0 && g.ready <= until
          && (g.source.maxWait() == 0 || sim.now <= g.ready + g.source.maxWait() * 60L))
        needs.add(new Need(g.origin(), g.destination(), g.source.accessible(), g.ready,
            sim.priority(g, station.spec), g.count, g.leg == 1));
    for (var entry : sim.arrivals.subMap(sim.now, false, (int) until, true).entrySet())
      for (var batch : entry.getValue()) {
        var d = batch.source();
        needs.add(new Need(d.from(), d.via() == null ? d.to() : d.via(), d.accessible(),
            entry.getKey(), d.priority(), batch.count(), false));
      }
    for (var g : sim.groups) {
      long ready = transferReady(g);
      if (g.count > 0 && ready <= until)
        needs.add(new Need(g.source.via(), g.source.to(), g.source.accessible(), ready,
            g.source.priority(), g.count, true));
    }
    needs.sort(Comparator.<Need>comparingLong(n -> n.priority).reversed()
        .thenComparingLong(n -> n.ready));
    return needs;
  }

  boolean compatible(String route, Vehicle vehicle, Need need) {
    if (!sim.serves(route, need.origin, need.destination)
        || need.accessible && !vehicle.accessible()) return false;
    var path = sim.routes.get(route).stops();
    int destination = sim.routePositions.get(route).get(need.destination);
    for (int i = 0; i <= destination; i++)
      if (sim.closed.contains(path.get(i))
          && !sim.bypass.getOrDefault(route, Set.of()).contains(path.get(i))) return false;
    return !sim.bypass.getOrDefault(route, Set.of()).contains(need.origin)
        && !sim.bypass.getOrDefault(route, Set.of()).contains(need.destination);
  }

  // Allocate a shared seat ledger across routes so overlapping routes do not duplicate demand.
  long allocate(Simulation.Service service, List<Need> needs, boolean commit, boolean targetWait) {
    var vehicle = sim.vehicles.get(service.vehicle);
    long room = vehicle.capacity() - service.load, served = 0;
    var boardedAt = new HashMap<String, Long>();
    for (var need : needs) {
      if (room <= 0) break;
      if (need.remaining == 0 || !compatible(service.route, vehicle, need)) continue;
      long arrival = eta(service, need.origin);
      if (arrival == Long.MAX_VALUE || arrival > sim.p.end()) continue;
      long close = service.atStop && sim.stop(service).equals(need.origin)
          ? service.departure : arrival + sim.stops.get(need.origin).spec.minDwell();
      if (close < need.ready || close > sim.now + spec.horizon() * 60L
          || targetWait && arrival > need.ready + spec.maxWait() * 60L
          || eta(service, need.destination) > sim.p.end()) continue;
      var station = sim.stops.get(need.origin).spec;
      long budget = service.atStop && sim.stop(service).equals(need.origin)
          ? Math.max(0, service.deadline - service.departure)
          : station.maxDwell() - station.minDwell();
      long limit = station.boardingRate() == 0 ? Long.MAX_VALUE : budget * station.boardingRate() / 60;
      long count = Math.min(need.remaining, Math.min(room,
          Math.max(0, limit - boardedAt.getOrDefault(need.origin, 0L))));
      room -= count; served += count;
      boardedAt.merge(need.origin, count, Long::sum);
      if (commit) need.remaining -= count;
    }
    return served;
  }

  Simulation.Service proposed(Vehicle vehicle, Route route, int start) {
    return new Simulation.Service("forecast", route.name(), vehicle.name(), start, 0, 0);
  }

  int startFor(Route route, Need need) {
    long travel = 0;
    for (String stop : route.stops()) {
      if (stop.equals(need.origin)) break;
      travel += sim.stops.get(stop).spec.minDwell() + route.travel() * 60L;
    }
    return (int) Math.max(sim.now, need.ready - travel);
  }

  void evaluate() {
    if (sim.now < nextReview) return;
    nextReview = sim.now + 60;
    sim.schedule(nextReview);
    long until = Math.min(sim.p.end(), sim.now + spec.horizon() * 60L);
    var needs = forecast(until);
    var existing = new ArrayList<>(sim.services);
    existing.sort(Comparator.comparingLong(s -> s.atStop ? sim.now : s.due));
    for (var service : existing) if (!service.done && !sim.broken.contains(service.vehicle))
      allocate(service, needs, true, true);
    var spares = sim.p.vehicles().stream().filter(v -> v.spare() && !sim.used.contains(v.name())
        && !sim.broken.contains(v.name()) && !sim.busy.containsKey(v.name())
        && !policyVehicles.contains(v.name())).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    while (spares.size() > spec.reserve()) {
      Choice best = null;
      for (var route : sim.p.routes()) {
        if (sim.now - lastDispatch.getOrDefault(route.name(), -86400) < spec.cooldown() * 60L) continue;
        var routeNeeds = needs.stream().filter(n -> n.remaining > 0
            && sim.serves(route.name(), n.origin, n.destination)).toList();
        if (routeNeeds.isEmpty()) continue;
        var kinds = new HashSet<String>();
        for (var vehicle : spares) {
          if (!kinds.add(vehicle.capacity() + ":" + vehicle.accessible())) continue;
          // Candidate launch times come from demand readiness, not a per-second search.
          var starts = new TreeSet<Integer>();
          for (var need : routeNeeds) if (compatible(route.name(), vehicle, need))
            starts.add(startFor(route, need));
          for (int start : starts) {
            var service = proposed(vehicle, route, start);
            long count = allocate(service, routeNeeds, false, true);
            if (count == 0) continue;
            long urgency = 0;
            for (var need : routeNeeds) if (compatible(route.name(), vehicle, need))
              urgency = Math.max(urgency, Math.max(0, sim.now - need.ready)
                  + Math.min(1000, need.priority) * 60L);
            long score = count * (spec.maxWait() * 60L + urgency)
                - (long) (start - sim.now) * (spec.objective().equals("waiting") ? 2 : 1);
            if (best == null || score > best.score()
                || score == best.score() && !vehicle.accessible() && best.vehicle().accessible())
              best = new Choice(vehicle, route, start, count, score);
          }
        }
      }
      if (best == null) break;
      var service = new Simulation.Service("control_" + spec.name() + "_" + dispatches,
          best.route().name(), best.vehicle().name(), best.start(), 0, sim.services.size());
      sim.services.add(service);
      sim.used.add(best.vehicle().name());
      sim.schedule(best.start());
      allocate(service, needs, true, true);
      spares.remove(best.vehicle());
      lastDispatch.put(best.route().name(), sim.now);
      dispatches++;
      decision("dispatch", "applied", best.vehicle().name(), best.route().name(), best.riders(),
          best.start() - sim.now, "Forecast demand exceeds compatible service within the waiting target;"
              + " spare scheduled at " + Simulation.clock(best.start()) + ". ETA excludes future berth/boarding delays.");
    }
    var risks = new LinkedHashMap<String, Long>();
    for (var need : needs) if (need.remaining > 0) risks.merge(need.origin, need.remaining, Long::sum);
    lastRisk.keySet().removeIf(k -> !risks.containsKey(k));
    for (var entry : risks.entrySet()) {
      String signature = entry.getValue() + ":" + spares.size();
      if (!signature.equals(lastRisk.put(entry.getKey(), signature)))
        decision("forecast", "blocked", entry.getKey(), "", entry.getValue(), 0,
            "Forecast passengers lack timely compatible seats. Check reserve, accessibility, closures,"
                + " route cooldown, trip timing and available spares. Waiting target is an objective, not a guarantee.");
    }
  }

  void protectDepartures() {
    if (spec.maxHold() == 0) return;
    for (var service : sim.services) {
      if (service.done || sim.broken.contains(service.vehicle) || policyTrips.contains(service.name)) continue;
      // Only a due first departure or an open-door bus can be held.
      if (service.atStop ? service.departure > sim.now : service.started || service.due > sim.now) continue;
      long allowance = spec.maxHold() - held.getOrDefault(service, 0L);
      if (allowance <= 0) continue;
      String stop = sim.stop(service);
      var station = sim.stops.get(stop);
      if (sim.closed.contains(stop) || sim.skipped(service, stop)
          || service.load >= sim.vehicles.get(service.vehicle).capacity()) continue;
      long deadline = service.atStop ? service.deadline : sim.now + spec.maxHold();
      long latest = Math.min(Math.min(sim.now + allowance, deadline),
          Math.min(sim.p.end(), sim.now + spec.horizon() * 60L));
      if (latest <= sim.now) continue;
      var needs = forecast(latest);
      for (var batch : sim.arrivals.getOrDefault(sim.now, List.of())) {
        var d = batch.source();
        needs.add(new Need(d.from(), d.via() == null ? d.to() : d.via(), d.accessible(),
            sim.now, d.priority(), batch.count(), false));
      }
      long bestExtension = 0, bestRiders = 0, bestBenefit = 0;
      long currentDemand = service.atStop ? 0 : needs.stream().filter(n -> n.origin.equals(stop) && n.ready <= sim.now
          && compatible(service.route, sim.vehicles.get(service.vehicle), n)).mapToLong(n -> n.remaining).sum();
      for (var need : needs) {
        if (!need.origin.equals(stop) || need.ready < sim.now || !service.atStop && need.ready == sim.now
            || !service.atStop && !need.transfer
            || !compatible(service.route, sim.vehicles.get(service.vehicle), need)) continue;
        // Do not occupy the last berth while waiting for a feeder that needs that berth to alight.
        if (service.atStop && station.active >= station.spec.berths()
            && sim.groups.stream().anyMatch(g -> g.aboard != null && g.aboard != service
                && g.leg == 0 && stop.equals(g.source.via()) && need.destination.equals(g.source.to()))) continue;
        long extension = Math.max(1, need.ready - sim.now + (service.atStop ? 1 : 0));
        if (extension > allowance || sim.now + extension > latest) continue;
        var path = sim.routes.get(service.route).stops();
        long finish = eta(service, path.getLast());
        if (finish == Long.MAX_VALUE || finish + extension > sim.p.end()) continue;
        long riders = Math.min(need.remaining, Math.max(0,
            sim.vehicles.get(service.vehicle).capacity() - service.load - currentDemand));
        if (riders == 0) continue;
        long processing = Simulation.seconds(riders, station.spec.boardingRate());
        if (service.atStop && sim.now + extension + processing > service.deadline) continue;
        long affected = service.load + station.waiting(sim.now);
        if (!service.atStop) for (var batch : sim.arrivals.getOrDefault(sim.now, List.of()))
          if (batch.source().from().equals(stop)) affected += batch.count();
        for (var downstream : needs) if (!downstream.origin.equals(stop)
            && sim.serves(service.route, downstream.origin, downstream.destination)
            && downstream.ready <= eta(service, downstream.origin)) affected += downstream.remaining;
        long saving = spec.maxWait() * 60L;
        for (var other : sim.services) if (other != service && !other.done
            && compatible(other.route, sim.vehicles.get(other.vehicle), need)) {
          long pickup = eta(other, stop);
          if (pickup >= need.ready) saving = Math.min(saving, pickup - need.ready);
        }
        long weight = spec.objective().equals("connections") && need.transfer ? 2 : 1;
        long benefit = riders * saving * weight - Math.max(1, affected) * extension;
        if (benefit > bestBenefit) {
          bestBenefit = benefit; bestExtension = extension; bestRiders = riders;
        }
      }
      if (bestExtension == 0) continue;
      held.merge(service, bestExtension, Long::sum);
      holdSeconds += bestExtension;
      if (service.atStop) {
        service.departure = sim.now + bestExtension;
        sim.dwell += bestExtension;
        sim.schedule(service.departure);
      } else {
        service.due = sim.now + bestExtension;
        sim.schedule(service.due);
      }
      decision("hold", "applied", service.name, service.route, bestRiders, bestExtension,
          "Expected passenger waiting benefit exceeds estimated delay to onboard/waiting passengers;"
              + " cumulative trip hold and station dwell bounds respected. Benefit estimate=" + bestBenefit + " weighted person-seconds.");
    }
  }

}
