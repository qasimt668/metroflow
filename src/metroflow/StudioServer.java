package metroflow;

import com.sun.net.httpserver.*;
import java.awt.Desktop;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** Loopback-only development GUI. Source is MetroFlow data, never a shell command. */
final class StudioServer {
  static final int MAX_BODY = 300_000;
  static final Map<String, String> EXAMPLES;

  static {
    var examples = new LinkedHashMap<String, String>();
    examples.put("studio_example", "City interchange · all stations");
    examples.put("visual_demo", "Morning peak · one-way routes");
    examples.put("oop", "Object-oriented templates");
    examples.put("delay", "Delayed feeder and transfer");
    examples.put("adaptive", "Decision support · busy station");
    examples.put("adaptive_transfer", "Decision support · protect a connection");
    EXAMPLES = Collections.unmodifiableMap(examples);
  }

  private final Semaphore running = new Semaphore(1);
  private final HttpServer server;
  private final ExecutorService executor = Executors.newFixedThreadPool(4);

  StudioServer(int port) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
    server.setExecutor(executor);
    server.createContext("/", this::handle);
  }

  int port() {
    return server.getAddress().getPort();
  }

  void start() {
    server.start();
  }

  void stop() {
    server.stop(0);
    executor.shutdownNow();
  }

  static byte[] resource(String name) throws IOException {
    try (var in = StudioServer.class.getResourceAsStream(name)) {
      if (in == null)
        throw new IOException("Missing GUI resource " + name + "; rebuild with the launcher");
      return in.readAllBytes();
    }
  }

  static String text(String name) throws IOException {
    return new String(resource(name), StandardCharsets.UTF_8);
  }

  boolean sameOrigin(HttpExchange exchange) {
    String host = exchange.getRequestHeaders().getFirst("Host"),
        origin = exchange.getRequestHeaders().getFirst("Origin");
    var hosts = Set.of("127.0.0.1:" + port(), "localhost:" + port(), "[::1]:" + port());
    return host != null
        && hosts.contains(host.toLowerCase(Locale.ROOT))
        && (origin == null || hosts.stream().anyMatch(h -> origin.equals("http://" + h)))
        && !"cross-site".equals(exchange.getRequestHeaders().getFirst("Sec-Fetch-Site"));
  }

  void reply(HttpExchange x, int status, String type, String text) throws IOException {
    var h = x.getResponseHeaders();
    h.set("Content-Type", type + "; charset=utf-8");
    h.set("Cache-Control", "no-store");
    h.set("X-Content-Type-Options", "nosniff");
    h.set("X-Frame-Options", "DENY");
    h.set(
        "Content-Security-Policy",
        "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline';"
            + " frame-src 'self' blob:; connect-src 'self'; img-src 'self' data:; object-src"
            + " 'none'; base-uri 'none'; frame-ancestors 'none'");
    byte[] body = text.getBytes(StandardCharsets.UTF_8);
    x.sendResponseHeaders(status, body.length);
    try (var out = x.getResponseBody()) {
      out.write(body);
    }
  }

  void json(HttpExchange x, int status, Object data) throws IOException {
    reply(x, status, "application/json", Viewer.json(data));
  }

  void error(HttpExchange x, int status, String message) throws IOException {
    var match = Pattern.compile("^(\\d+):(\\d+): (.*)$", Pattern.DOTALL).matcher(message);
    json(
        x,
        status,
        match.matches()
            ? Replay.map(
                "error",
                match.group(3),
                "line",
                Integer.parseInt(match.group(1)),
                "column",
                Integer.parseInt(match.group(2)))
            : Replay.map("error", message));
  }

  static Map<String, String> form(String text) {
    var values = new HashMap<String, String>();
    for (String pair : text.split("&")) {
      String[] bits = pair.split("=", 2);
      String k = URLDecoder.decode(bits[0], StandardCharsets.UTF_8),
          v = bits.length == 1 ? "" : URLDecoder.decode(bits[1], StandardCharsets.UTF_8);
      if (!Set.of("source", "random", "minimum", "maximum", "spread", "seed", "control").contains(k)
          || values.putIfAbsent(k, v) != null)
        throw new IllegalArgumentException("Unknown or repeated request field");
    }
    return values;
  }

  static int number(Map<String, String> form, String key, int fallback) {
    try {
      return Integer.parseInt(form.getOrDefault(key, Integer.toString(fallback)));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(key + " must be an integer");
    }
  }

  static void sizeCheck(Program p) {
    if (p.stations().size() > 30
        || p.trips().size() > 120
        || p.vehicles().size() > 120
        || p.demands().size() > 300
        || p.policies().size() > 60
        || p.events().size() > 300
        || p.routes().stream().anyMatch(r -> r.stops().size() > 30)
        || p.end() - p.start() > 21600)
      throw new IllegalArgumentException(
          "GUI limit: 30 stations, 120 trips/vehicles, 300 demand groups/events, 60 policies, 30"
              + " stops per route, and a six-hour scenario. Use the CLI for larger experiments.");
  }

  void run(HttpExchange x) throws IOException {
    String type = x.getRequestHeaders().getFirst("Content-Type");
    if (type == null
        || !type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded")) {
      error(x, 415, "Send a form-encoded MetroFlow program");
      return;
    }
    byte[] body = x.getRequestBody().readNBytes(MAX_BODY + 1);
    if (body.length > MAX_BODY) {
      error(x, 413, "Program/request is too large (300 KB maximum)");
      return;
    }
    if (!running.tryAcquire()) {
      error(x, 409, "A simulation is already running; try again shortly");
      return;
    }
    try {
      var fields = form(new String(body, StandardCharsets.UTF_8));
      String source = fields.getOrDefault("source", "");
      if (source.isBlank()) throw new IllegalArgumentException("Enter a MetroFlow program first");
      if (!Set.of("true", "false").contains(fields.getOrDefault("random", "false")))
        throw new IllegalArgumentException("random must be true or false");
      var p = Main.parse(source);
      sizeCheck(p);
      boolean randomized = Boolean.parseBoolean(fields.getOrDefault("random", "false"));
      long seed;
      try {
        seed = randomized ? Long.parseLong(fields.getOrDefault("seed", "1")) : 0;
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException("Seed must be an integer from 0 to 2147483647");
      }
      if (seed < 0 || seed > Integer.MAX_VALUE)
        throw new IllegalArgumentException("Seed must be 0..2147483647");
      List<Map<String, Object>> plan;
      if (randomized) {
        var draw =
            RandomDemand.generate(
                p,
                seed,
                number(fields, "minimum", 20),
                number(fields, "maximum", 80),
                number(fields, "spread", 0));
        p = draw.program();
        plan = draw.plan();
      } else plan = RandomDemand.declared(p);
      String mode = fields.getOrDefault("control", "source");
      if (!Set.of("source", "on", "off", "compare").contains(mode))
        throw new IllegalArgumentException("control must be source, on, off or compare");
      if (mode.equals("off")) p = p.withControl(null);
      else if ((mode.equals("on") || mode.equals("compare")) && p.control() == null)
        p = p.withControl(Control.defaults());
      Validator.validate(p);
      long batches =
          p.demands().stream()
              .mapToLong(d -> Math.min(d.size(), (d.until() - d.time()) / 60L + 1))
              .sum();
      if (batches > 6000)
        throw new IllegalArgumentException(
            "GUI demand creates too many arrival batches (6000 maximum). Reduce groups/windows or"
                + " use the CLI.");
      String expanded =
          (randomized
                  ? "# Synthetic random demand; seed "
                      + seed
                      + ". Replaced all declared passenger demand.\n"
                  : "")
              + ProgramText.write(p);
      String actualSource = randomized || !mode.equals("source") ? expanded : source;
      var result = new Simulation(p, true, 1500, 100_000).run();
      var replay = Viewer.run(p, result, actualSource);
      var comparison = mode.equals("compare") ? DecisionSupport.compare(p, result).json() : null;
      json(
          x,
          200,
          Replay.map(
              "html",
              Viewer.render(List.of(replay)),
              "summary",
              replay.get("summary"),
              "name",
              p.name(),
              "seed",
              seed,
              "randomized",
              randomized,
              "plan",
              plan,
              "generatedSource",
              expanded,
              "controllerEnabled",
              p.control() != null,
              "decisions",
              result.decisions(),
              "decisionMetrics",
              DecisionSupport.metrics(result),
              "comparison",
              comparison,
              "csv",
              result.csv(),
              "stationsCsv",
              result.stationsCsv()));
    } catch (LanguageError | IllegalArgumentException e) {
      error(x, 422, e.getMessage());
    } finally {
      running.release();
    }
  }

  void handle(HttpExchange x) throws IOException {
    try {
      if (!sameOrigin(x)) {
        error(x, 403, "Only same-origin requests to this local GUI are accepted");
        return;
      }
      String path = x.getRequestURI().getPath(), method = x.getRequestMethod();
      if (path.equals("/api/run") && method.equals("POST")) {
        run(x);
        return;
      }
      if (!method.equals("GET")) {
        error(x, 405, "Method not allowed");
        return;
      }
      if (path.equals("/") || path.equals("/index.html")) {
        reply(x, 200, "text/html", text("studio.html"));
        return;
      }
      if (path.equals("/api/examples")) {
        var examples = new ArrayList<Map<String, Object>>();
        for (var entry : EXAMPLES.entrySet())
          examples.add(
              Replay.map(
                  "id",
                  entry.getKey(),
                  "label",
                  entry.getValue(),
                  "source",
                  text("examples/" + entry.getKey() + ".metro")));
        json(x, 200, Replay.map("examples", examples));
        return;
      }
      if (path.equals("/favicon.ico")) {
        x.sendResponseHeaders(204, -1);
        return;
      }
      error(x, 404, "Not found");
    } catch (IOException e) {
      throw e;
    } catch (RuntimeException e) {
      error(x, 500, "The local engine could not complete this request; check the server terminal");
      e.printStackTrace(System.err);
    } finally {
      x.close();
    }
  }

  static void launch(int port, boolean open) throws IOException {
    var app = new StudioServer(port);
    app.start();
    Runtime.getRuntime().addShutdownHook(new Thread(app::stop));
    String url = "http://127.0.0.1:" + app.port();
    System.out.println("MetroFlow Studio: " + url);
    System.out.println("Keep this terminal open. Press Ctrl+C to stop.");
    System.out.flush();
    if (open)
      try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))
          Desktop.getDesktop().browse(URI.create(url));
        else System.out.println("Open the URL above in your browser.");
      } catch (Exception e) {
        System.out.println("Open the URL above in your browser.");
      }
  }
}
