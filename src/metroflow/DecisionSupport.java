package metroflow;

import java.util.*;

/** Counterfactual evaluation against the same demand and explicit policies, with automation removed. */
final class DecisionSupport {
  record Comparison(Program baselineProgram, Result baseline, Program controlledProgram,
      Result controlled, boolean recommended) {
    Program recommendedProgram() { return recommended ? controlledProgram : baselineProgram; }

    Map<String, Object> json() {
      return Replay.map("method", "deterministic model-based look-ahead; no trained model or live data",
          "baseline", metrics(baseline), "controlled", metrics(controlled),
          "recommended", recommended ? "controller" : "baseline",
          "selectionRule", "Minimize unserved, then abandoned, then "
              + (controlledProgram.control().objective().equals("waiting")
                  ? "total queue wait, then missed transfers" : "missed transfers, then total queue wait")
              + ", then vehicles used. Keep baseline on a tie.",
          "completedGain", controlled.completed() - baseline.completed(),
          "queueWaitSavedSeconds", queueWait(baseline) - queueWait(controlled),
          "decisions", controlled.decisions(),
          "recommendedSource", ProgramText.write(recommendedProgram()));
    }

    String summary() {
      return "DECISION SUPPORT COMPARISON\n"
          + "Baseline completed=" + baseline.completed() + " unserved=" + baseline.unserved()
          + " queue_wait=" + queueWait(baseline) + " person-seconds\n"
          + "Controller completed=" + controlled.completed() + " unserved=" + controlled.unserved()
          + " queue_wait=" + queueWait(controlled) + " person-seconds\n"
          + "Recommended: " + (recommended ? "controller" : "baseline")
          + ". Measured for this scenario, not a guarantee for other demand.\n";
    }
  }

  static long queueWait(Result r) { return r.waitSeconds() + r.unfinishedWait(); }

  static Map<String, Object> metrics(Result r) {
    return Replay.map("passengers", r.passengers(), "completed", r.completed(),
        "unserved", r.unserved(), "abandoned", r.abandoned(), "missedTransfers", r.missed(),
        "queueWaitSeconds", queueWait(r), "averageWaitMinutes",
        r.boardings() == 0 ? 0 : (double) r.waitSeconds() / r.boardings() / 60,
        "vehiclesUsed", r.used(), "berthWaitSeconds", r.berthWaitSeconds(),
        "controllerDispatches", r.controllerDispatches(), "controllerHoldSeconds", r.controllerHoldSeconds(),
        "eventTimestamps", r.processedEvents());
  }

  static boolean improves(Result baseline, Result controlled, String objective) {
    long[] base = {baseline.unserved(), baseline.abandoned(),
        objective.equals("waiting") ? queueWait(baseline) : baseline.missed(),
        objective.equals("waiting") ? baseline.missed() : queueWait(baseline), baseline.used()};
    long[] test = {controlled.unserved(), controlled.abandoned(),
        objective.equals("waiting") ? queueWait(controlled) : controlled.missed(),
        objective.equals("waiting") ? controlled.missed() : queueWait(controlled), controlled.used()};
    for (int i = 0; i < base.length; i++) if (base[i] != test[i]) return test[i] < base[i];
    return false;
  }

  static Comparison compare(Program p, Result controlled) {
    var baselineProgram = p.withControl(null);
    var baseline = new Simulation(baselineProgram, false, Integer.MAX_VALUE, Long.MAX_VALUE, false).run();
    return new Comparison(baselineProgram, baseline, p, controlled,
        improves(baseline, controlled, p.control().objective()));
  }
}
