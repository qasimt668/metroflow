package metroflow;

import java.lang.management.ManagementFactory;
import java.util.*;

/** Synthetic aggregate-demand benchmark, with JVM warmup and no replay/log/timeline retention. */
public final class Benchmark {
  static String network(int routes) {
    var source = new StringBuilder("network \"Synthetic busy network\" {\n depot Yard\n");
    for (int i = 0; i < routes; i++) source.append("""
        station A%d capacity 200 berths 2 boarding_rate 120 per_minute min_dwell 5 seconds
        station B%d capacity 200 berths 2 alighting_rate 120 per_minute
        station C%d
        route R%d: A%d -> B%d -> C%d travel 2 minutes
        vehicle first%d on R%d capacity 80 accessible
        vehicle second%d on R%d capacity 80 accessible
        spare extra%d at Yard capacity 80 accessible
        trip early%d on R%d using first%d at 07:05
        trip late%d on R%d using second%d at 07:12
        demand riders%d from A%d to C%d group_size 1500 between 07:00 and 07:10
        """.formatted(i,i,i,i,i,i,i,i,i,i,i,i,i,i,i,i,i,i,i,i,i));
    return source.append("}\nrun scenario \"benchmark\" from 07:00 to 07:40\n").toString();
  }

  public static void main(String[] args) {
    int routes = args.length == 0 ? 50 : Integer.parseInt(args[0]);
    if (routes < 1 || routes > 500) throw new IllegalArgumentException("routes must be 1..500");
    var original = Main.parse(network(routes));
    var bean = ManagementFactory.getThreadMXBean();
    var memory = bean instanceof com.sun.management.ThreadMXBean b && b.isThreadAllocatedMemorySupported() ? b : null;
    if (memory != null) memory.setThreadAllocatedMemoryEnabled(true);
    var rows = new ArrayList<Map<String, Object>>();
    for (boolean adaptive : new boolean[] {false, true}) {
      var program = original.withControl(adaptive ? Control.defaults() : null);
      var times = new ArrayList<Double>();
      var allocations = new ArrayList<Long>();
      Result result = null;
      for (int iteration = 0; iteration < 6; iteration++) {
        long bytes = memory == null ? 0 : memory.getThreadAllocatedBytes(Thread.currentThread().threadId());
        long start = System.nanoTime();
        result = new Simulation(program, false, Integer.MAX_VALUE, Long.MAX_VALUE, false).run();
        double elapsed = (System.nanoTime() - start) / 1_000_000.0;
        if (iteration > 0) {
          times.add(elapsed);
          if (memory != null) allocations.add(memory.getThreadAllocatedBytes(Thread.currentThread().threadId()) - bytes);
        }
      }
      Collections.sort(times); Collections.sort(allocations);
      rows.add(Replay.map("controller", adaptive, "stations", program.stations().size(),
          "routes", routes, "scheduledTrips", program.trips().size(), "spares", routes,
          "passengers", result.passengers(), "arrivalBatches", routes * 11,
          "medianMilliseconds", times.get(2), "measuredIterations", 5,
          "medianThreadAllocatedBytes", allocations.isEmpty() ? null : allocations.get(2),
          "metrics", DecisionSupport.metrics(result)));
    }
    System.out.println(Viewer.json(Replay.map("java", System.getProperty("java.version"),
        "mode", "one warmup + five measured runs per mode; assertions enabled; no replay/log/timeline retention; parsing excluded",
        "results", rows)));
  }
}
