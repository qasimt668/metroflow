package metroflow;

import java.util.*;

record StationResult(
    String name,
    long waiting,
    long transferring,
    long boarding,
    long exiting,
    long occupancy,
    long outside,
    long peakOccupancy,
    long peakOutside,
    long alighted,
    long boarded,
    long abandoned) {
  String csv() {
    return Result.quote(name)
        + ","
        + waiting
        + ","
        + transferring
        + ","
        + boarding
        + ","
        + exiting
        + ","
        + occupancy
        + ","
        + outside
        + ","
        + peakOccupancy
        + ","
        + peakOutside
        + ","
        + alighted
        + ","
        + boarded
        + ","
        + abandoned;
  }
}

record Result(
    List<String> log,
    String scenario,
    long passengers,
    long completed,
    long unserved,
    long boardings,
    long waitSeconds,
    long denied,
    long missed,
    int peakLoad,
    double peakRatio,
    int used,
    int fleet,
    long abandoned,
    long unfinishedWait,
    long dwellSeconds,
    long berthWaitSeconds,
    List<StationResult> stations,
    List<String> timeline,
    List<Replay.Frame> frames,
    List<Replay.Event> events,
    List<Map<String, Object>> decisions,
    long processedEvents,
    int controllerDispatches,
    long controllerHoldSeconds) {
  static String quote(String v) {
    return "\"" + v.replace("\"", "\"\"") + "\"";
  }

  String csv() {
    return "scenario,passengers,completed,unserved,boardings,average_wait_minutes,denied_boardings,missed_transfers,peak_load,peak_load_ratio,vehicles_used,fleet_size,abandoned,unfinished_wait_person_seconds,planned_dwell_seconds,berth_wait_seconds,controller_dispatches,controller_hold_seconds,event_timestamps\n"
        + quote(scenario)
        + ","
        + passengers
        + ","
        + completed
        + ","
        + unserved
        + ","
        + boardings
        + ","
        + String.format(
            Locale.ROOT, "%.2f", boardings == 0 ? 0 : (double) waitSeconds / boardings / 60)
        + ","
        + denied
        + ","
        + missed
        + ","
        + peakLoad
        + ","
        + String.format(Locale.ROOT, "%.2f", peakRatio)
        + ","
        + used
        + ","
        + fleet
        + ","
        + abandoned
        + ","
        + unfinishedWait
        + ","
        + dwellSeconds
        + ","
        + berthWaitSeconds
        + "," + controllerDispatches + "," + controllerHoldSeconds + "," + processedEvents
        + "\n";
  }

  String stationsCsv() {
    return "station,waiting,transferring,boarding,exiting,occupancy,outside,peak_occupancy,peak_outside,alighted,boarded,abandoned\n"
        + String.join("\n", stations.stream().map(StationResult::csv).toList())
        + "\n";
  }

  String timelineCsv() {
    return String.join("\n", timeline) + "\n";
  }

  String summary() {
    var out =
        new StringBuilder(
            String.format(
                Locale.ROOT,
                "\n"
                    + "REPORT %s\n"
                    + "Passengers: %d | Completed: %d | Unserved: %d\n"
                    + "Boardings: %d | Average wait per boarding: %.2f minutes\n"
                    + "Denied boardings: %d | Missed transfers: %d\n"
                    + "Peak load: %d | Peak load ratio: %.2f | Vehicles used: %d/%d\n"
                    + "Abandoned: %d | Unfinished wait: %d person-seconds\n"
                    + "Planned dwell: %d seconds | Berth wait: %d seconds\n"
                    + "Controller dispatches: %d | Hold: %d seconds | Event timestamps: %d\n",
                scenario,
                passengers,
                completed,
                unserved,
                boardings,
                boardings == 0 ? 0 : (double) waitSeconds / boardings / 60,
                denied,
                missed,
                peakLoad,
                peakRatio,
                used,
                fleet,
                abandoned,
                unfinishedWait,
                dwellSeconds,
                berthWaitSeconds, controllerDispatches, controllerHoldSeconds, processedEvents));
    for (var s : stations)
      out.append("STATION ")
          .append(s.name())
          .append(" waiting=")
          .append(s.waiting())
          .append(" transferring=")
          .append(s.transferring())
          .append(" boarding=")
          .append(s.boarding())
          .append(" exiting=")
          .append(s.exiting())
          .append(" occupancy=")
          .append(s.occupancy())
          .append(" outside=")
          .append(s.outside())
          .append(" peak_occupancy=")
          .append(s.peakOccupancy())
          .append(" peak_outside=")
          .append(s.peakOutside())
          .append(" alighted=")
          .append(s.alighted())
          .append(" boarded=")
          .append(s.boarded())
          .append(" abandoned=")
          .append(s.abandoned())
          .append('\n');
    return out.toString();
  }
}
