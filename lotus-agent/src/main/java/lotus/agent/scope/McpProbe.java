package lotus.agent.scope;

import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lotus.agent.McpServers;

/**
 * Connects to an MCP server once, with the client the agent uses (the MCP SDK's, as {@link
 * Agents#connect} builds it), lists its tools and closes: what the add dialog does before it saves
 * a server. Blocks for at most the time given; call it off the UI thread. A failure never throws:
 * it comes back as {@link Outcome.Failed} with the last lines the server wrote to its error stream,
 * as the SDK hands them over: it stops reading that stream once standard output closes, so a server
 * that exits at once may lose its last lines.
 */
public final class McpProbe {

  private McpProbe() {}

  /** How long a probe waits, all told, by default. */
  public static final Duration TIMEOUT = Duration.ofSeconds(20);

  /** How many of the server's last error lines a failure keeps. */
  public static final int TAIL = 12;

  /** What a probe found. */
  public sealed interface Outcome {
    /** It answered: its tools' names, in its order. */
    record Connected(List<String> tools) implements Outcome {
      public Connected {
        tools = List.copyOf(tools);
      }
    }

    /**
     * It did not: why, and the last lines it wrote to its error stream (a command's only).
     *
     * @param error what went wrong, in a line
     * @param stderr the last {@link #TAIL} lines of its error stream, oldest first
     */
    record Failed(String error, List<String> stderr) implements Outcome {
      public Failed {
        Objects.requireNonNull(error, "error");
        stderr = List.copyOf(stderr);
      }
    }
  }

  /**
   * Connects to {@code server}, its references already resolved, a command getting {@code env}
   * under its own variables, for at most {@code timeout}.
   */
  public static Outcome probe(McpServers.Server server, Map<String, String> env, Duration timeout) {
    var tail = new Tail(TAIL);
    String why;
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var holder =
          new Object() {
            volatile AutoCloseable open;
          };
      var task =
          pool.submit(() ->
              switch (server.kind()) {
                case STDIO -> stdio(server, env, timeout, tail, c -> holder.open = c);
                case HTTP, SSE -> remote(server, timeout, c -> holder.open = c);
              });
      try {
        return new Outcome.Connected(task.get(timeout.toMillis(), TimeUnit.MILLISECONDS));
      } catch (TimeoutException e) {
        task.cancel(true);
        close(holder.open);
        why = "It did not answer in " + timeout.toSeconds() + " s";
      } catch (ExecutionException e) {
        close(holder.open);
        why = message(e.getCause());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        close(holder.open);
        why = "Stopped";
      }
    }
    return new Outcome.Failed(why, tail.lines());
  }

  private interface Opened {
    void accept(AutoCloseable c);
  }

  private static List<String> stdio(
      McpServers.Server s, Map<String, String> env, Duration timeout, Tail tail, Opened opened) {
    var all = new HashMap<>(env);
    all.putAll(s.env());
    var params = ServerParameters.builder(s.command()).args(s.args()).env(all).build();
    var transport = new StdioClientTransport(params, McpJsonMapper.getDefault());
    transport.setStdErrorHandler(tail::add);
    McpSyncClient client =
        McpClient.sync(transport)
            .requestTimeout(timeout)
            .initializationTimeout(timeout)
            .clientInfo(new McpSchema.Implementation("lotuspad", "Lotuspad", "1"))
            .build();
    opened.accept(client::closeGracefully);
    try {
      client.initialize();
      var names = new ArrayList<String>();
      String cursor = null;
      do {
        var page = cursor == null ? client.listTools() : client.listTools(cursor);
        page.tools().forEach(t -> names.add(t.name()));
        cursor = page.nextCursor();
      } while (cursor != null && !cursor.isEmpty() && names.size() < 1000);
      return names;
    } finally {
      client.closeGracefully();
    }
  }

  private static List<String> remote(McpServers.Server s, Duration timeout, Opened opened) {
    var b = McpClientBuilder.create(s.name()).timeout(timeout).initializationTimeout(timeout);
    if (s.kind() == McpServers.Kind.SSE) {
      b.sseTransport(s.url()).headers(s.headers());
    } else {
      b.streamableHttpTransport(s.url()).headers(s.headers());
    }
    var client = b.buildSync();
    opened.accept(client::close);
    try {
      client.initialize().block(timeout);
      var tools = client.listTools().block(timeout);
      return tools == null ? List.of() : tools.stream().map(McpSchema.Tool::name).toList();
    } finally {
      client.close();
    }
  }

  private static void close(AutoCloseable c) {
    if (c == null) {
      return;
    }
    try {
      c.close();
    } catch (Exception e) {
      System.err.println("lotuspad: could not close an MCP probe: " + e);
    }
  }

  /** {@code t} as a line: its own message, or its cause's, else its kind. */
  static String message(Throwable t) {
    var seen = t;
    for (int i = 0; seen != null && i < 6; i++, seen = seen.getCause()) {
      var m = seen.getMessage();
      if (m != null && !m.isBlank()) {
        return m.strip().lines().findFirst().orElse(m.strip());
      }
    }
    return t.getClass().getSimpleName();
  }

  /**
   * The last {@code size} lines written to it, from any thread. Law ({@code McpProbeLawsTest}): it
   * holds the last {@code size} lines added, in order.
   */
  static final class Tail {
    private final int size;
    private final Deque<String> lines = new ArrayDeque<>();

    Tail(int size) {
      this.size = size;
    }

    synchronized void add(String line) {
      for (var l : line.split("\\R", -1)) {
        if (l.isBlank()) {
          continue;
        }
        lines.addLast(l.length() > 400 ? l.substring(0, 400) + "…" : l);
        while (lines.size() > size) {
          lines.removeFirst();
        }
      }
    }

    synchronized List<String> lines() {
      return List.copyOf(lines);
    }
  }
}
