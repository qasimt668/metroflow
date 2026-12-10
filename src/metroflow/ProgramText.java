package metroflow;

/** Canonical, editable MetroFlow for an expanded transit model, including generated demand. */
final class ProgramText {
  static String q(String value) {
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  static String time(int seconds) {
    return String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 3600, seconds / 60 % 60);
  }

  static String write(Program p) {
    var out =
        new StringBuilder(
            "# Expanded transit configuration. OOP setup has already been evaluated.\nnetwork "
                + q(p.name())
                + " {\n");
    for (var s : p.stations()) {
      out.append("  station ")
          .append(q(s.name()))
          .append(" capacity ")
          .append(s.capacity())
          .append(" berths ")
          .append(s.berths());
      if (s.boardingRate() > 0)
        out.append(" boarding_rate ").append(s.boardingRate()).append(" per_minute");
      if (s.alightingRate() > 0)
        out.append(" alighting_rate ").append(s.alightingRate()).append(" per_minute");
      out.append(" min_dwell ")
          .append(s.minDwell())
          .append(" seconds max_dwell ")
          .append(s.maxDwell())
          .append(" seconds exit_time ")
          .append(s.exitTime())
          .append(" seconds transfer_time ")
          .append(s.transferTime())
          .append(" seconds");
      if (s.aging() > 0) out.append(" aging ").append(s.aging()).append(" minutes");
      out.append('\n');
    }
    for (var depot : p.depots()) out.append("  depot ").append(q(depot)).append('\n');
    for (var r : p.routes())
      out.append("  route ")
          .append(q(r.name()))
          .append(": ")
          .append(String.join(" -> ", r.stops().stream().map(ProgramText::q).toList()))
          .append(" travel ")
          .append(r.travel())
          .append(" minutes\n");
    for (var v : p.vehicles())
      out.append("  ")
          .append(v.spare() ? "spare " : "vehicle ")
          .append(q(v.name()))
          .append(v.spare() ? " at " : " on ")
          .append(q(v.home()))
          .append(" capacity ")
          .append(v.capacity())
          .append(v.accessible() ? " accessible" : "")
          .append('\n');
    for (var t : p.trips())
      out.append("  trip ")
          .append(q(t.name()))
          .append(" on ")
          .append(q(t.route()))
          .append(" using ")
          .append(q(t.vehicle()))
          .append(" at ")
          .append(time(t.departure()))
          .append(" priority ")
          .append(t.priority())
          .append('\n');
    for (var d : p.demands()) {
      out.append("  demand ")
          .append(q(d.name()))
          .append(" from ")
          .append(q(d.from()))
          .append(" to ")
          .append(q(d.to()));
      if (d.via() != null) out.append(" via ").append(q(d.via()));
      out.append(" group_size ").append(d.size());
      if (d.time() == d.until()) out.append(" at ").append(time(d.time()));
      else out.append(" between ").append(time(d.time())).append(" and ").append(time(d.until()));
      if (d.accessible()) out.append(" accessible");
      out.append(" priority ").append(d.priority());
      if (d.maxWait() > 0) out.append(" max_wait ").append(d.maxWait()).append(" minutes");
      out.append('\n');
    }
    out.append("}\n");
    for (var e : p.events()) {
      out.append("event at ")
          .append(time(e.time()))
          .append(' ')
          .append(e.kind())
          .append(' ')
          .append(q(e.target()));
      if (e.kind().equals("delay")) out.append(" for ").append(e.duration()).append(" minutes");
      out.append('\n');
    }
    for (var policy : p.policies()) {
      out.append("policy ").append(q(policy.name())).append(" priority ").append(policy.priority());
      if (policy.cooldown() > 0)
        out.append(" cooldown ").append(policy.cooldown()).append(" minutes");
      var t = policy.trigger();
      out.append(" {\n  when ").append(t.kind()).append(' ').append(q(t.target()));
      if (!t.kind().equals("closed")) {
        out.append(" > ").append(t.threshold());
        if (t.kind().equals("delayed") || t.kind().equals("longest_wait")) out.append(" minutes");
      }
      for (int i = 0; i < policy.actions().size(); i++) {
        var a = policy.actions().get(i);
        out.append(i == 0 ? "\n  then " : "\n  and ")
            .append(a.kind())
            .append(' ')
            .append(q(a.target()));
        switch (a.kind()) {
          case "dispatch" -> out.append(" to ").append(q(a.route()));
          case "hold" -> out.append(" for ").append(a.duration()).append(" minutes");
          case "reroute" -> out.append(" around ").append(q(a.route()));
          default -> {}
        }
      }
      out.append("\n}\n");
    }
    if (p.control() != null) {
      var c = p.control();
      out.append("controller ").append(q(c.name())).append(" {\n")
          .append("  horizon ").append(c.horizon()).append(" minutes\n")
          .append("  max_wait ").append(c.maxWait()).append(" minutes\n")
          .append("  max_hold ").append(c.maxHold()).append(" seconds\n")
          .append("  cooldown ").append(c.cooldown()).append(" minutes\n")
          .append("  reserve ").append(c.reserve()).append('\n')
          .append("  objective ").append(c.objective()).append("\n}\n");
    }
    return out.append("run scenario ")
        .append(q(p.scenario()))
        .append(" from ")
        .append(time(p.start()))
        .append(" to ")
        .append(time(p.end()))
        .append('\n')
        .toString();
  }
}
