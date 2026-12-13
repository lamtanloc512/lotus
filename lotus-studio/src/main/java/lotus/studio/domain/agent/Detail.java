package lotus.studio.domain.agent;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.Todo;

/**
 * What the Trajectory tab's detail pane shows of the row picked (ADR 0133): the item a row's key
 * names, found through the sub-agents it lies in, and four readings of it: its facts (Summary), its
 * text as Markdown (Preview), its text as it is (Raw) and its fields (Source). Pure.
 *
 * <p>Laws ({@code DetailLawsTest}): {@link #find} of a row's key gives the item the row was derived
 * from, at any depth of sub-agents, and nothing for a key no row has; {@link #raw} holds the whole
 * text a row cuts to a line; {@link #source} names every field of the item.
 */
public final class Detail {

  private Detail() {}

  /** The longest a string field reads in {@link #source}; the Raw pane holds the whole. */
  public static final int FIELD = 4_000;

  private static final DateTimeFormatter WHEN =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT);

  /** A reading of the item picked: a tab of the pane. */
  public enum Pane {
    /** Its facts: what it is, when, how long, its tokens. */
    SUMMARY("Summary"),
    /** Its text read as Markdown. */
    PREVIEW("Preview"),
    /** Its text as it is, in the code font. */
    RAW("Raw"),
    /** Its fields as the session keeps them. */
    SOURCE("Source");

    private final String title;

    Pane(String title) {
      this.title = title;
    }

    /** The tab's name. */
    public String title() {
      return title;
    }
  }

  /**
   * The row picked in the Trajectory tab and the pane it shows.
   *
   * @param session the session's id
   * @param key the row's key ({@link Trajectory.Row#key})
   * @param pane the tab shown
   */
  public record Picked(String session, String key, Pane pane) {
    public Picked {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(pane, "pane");
    }
  }

  /** One line of the Summary: a label and its value. */
  public record Fact(String label, String value) {
    public Fact {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(value, "value");
    }
  }

  /**
   * The item a key names, and when it ran.
   *
   * @param item the item
   * @param stamp when it began and ended, {@link Session.Stamp#NONE} if not recorded
   */
  public record Found(Session.Item item, Session.Stamp stamp) {
    public Found {
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(stamp, "stamp");
    }
  }

  /**
   * The item {@code key} names in {@code s}: {@code i} the session's item {@code i}, {@code i/j}
   * item {@code j} of the sub-agent at {@code i}, and so on down.
   */
  public static Optional<Found> find(Session s, String key) {
    var parts = key.split("/");
    var at = s;
    Found found = null;
    for (int n = 0; n < parts.length; n++) {
      int i;
      try {
        i = Integer.parseInt(parts[n]);
      } catch (NumberFormatException e) {
        return Optional.empty();
      }
      if (at == null || i < 0 || i >= at.items().size()) {
        return Optional.empty();
      }
      var item = at.items().get(i);
      found = new Found(item, Trajectory.stamp(at.times(), i));
      at = item instanceof Session.SubAgent a ? a.session() : null;
    }
    return Optional.ofNullable(found);
  }

  /** The Summary of {@code f}, its times read in {@code zone}. */
  public static List<Fact> facts(Found f, ZoneId zone) {
    var out = new ArrayList<Fact>();
    switch (f.item()) {
      case Session.User u -> out.add(new Fact("Length", length(u.text())));
      case Session.Steer st -> {
        out.add(new Fact("Status", st.delivered() ? "Delivered" : "Waiting"));
        out.add(new Fact("Length", length(st.text())));
      }
      case Session.Reply r -> out.add(new Fact("Length", length(r.text())));
      case Session.Thought t -> out.add(new Fact("Length", length(t.text())));
      case Session.Notice n -> out.add(new Fact("Status", n.error() ? "Error" : "Notice"));
      case Session.Summary sm -> out.add(new Fact("Length", length(sm.text())));
      case Session.Plan p -> {
        long done = p.todos().stream().filter(t -> t.state() == Todo.State.DONE).count();
        out.add(new Fact("Steps", done + " of " + p.todos().size() + " done"));
      }
      case Session.Checkpoint c -> out.add(new Fact("File", c.path()));
      case Session.Tool t -> {
        out.add(new Fact("Tool", t.name()));
        out.add(new Fact("Status", title(t.state().name())));
        if (!t.path().isBlank()) {
          out.add(new Fact("File", t.path()));
        }
        out.add(new Fact("Input", length(t.input())));
        out.add(new Fact("Output", length(t.output())));
      }
      case Session.SubAgent a -> {
        out.add(new Fact("Agent", a.label()));
        if (!a.model().isBlank()) {
          out.add(new Fact("Model", a.model()));
        }
        out.add(new Fact("Status", title(a.state().name())));
        out.add(new Fact("Worked", a.seconds() + " s"));
        out.add(new Fact("Items", String.valueOf(a.session().items().size())));
      }
      case Session.Call(var call) -> calls(call, out);
    }
    f.stamp()
        .start()
        .ifPresent(
            at -> out.add(new Fact("Started", WHEN.format(Instant.ofEpochMilli(at).atZone(zone)))));
    if (f.stamp().start().isPresent() && f.stamp().end().isPresent()) {
      long ms = f.stamp().ended() - f.stamp().began();
      if (ms >= 0) {
        out.add(new Fact("Total duration", millis(ms)));
      }
    }
    return List.copyOf(out);
  }

  private static void calls(AgentEvent.Call call, List<Fact> out) {
    out.add(new Fact("Request", call.id()));
    if (call.context() >= 0) {
      out.add(new Fact("Context", ContextUse.tokens(call.context()) + " tok"));
    }
    if (call.cached() >= 0 && call.context() > 0) {
      out.add(
          new Fact(
              "Cache hit",
              String.format(
                  Locale.ROOT,
                  "%.0f%%",
                  100 * Math.clamp((double) call.cached() / call.context(), 0, 1))));
    }
    if (call.output() >= 0) {
      out.add(new Fact("Tokens", ContextUse.tokens(call.output()) + " tok"));
    }
    if (call.began() > 0 && call.first() >= call.began()) {
      out.add(new Fact("TTFT", millis(call.first() - call.began())));
    }
    if (call.first() > 0 && call.last() >= call.first()) {
      long gen = call.last() - call.first();
      out.add(new Fact("Generation", millis(gen)));
      if (gen > 0 && call.output() > 0) {
        out.add(
            new Fact(
                "Throughput",
                String.format(Locale.ROOT, "%.1f tok/s", call.output() * 1000.0 / gen)));
      }
    }
  }

  /** The text of {@code item} as Markdown: prose as written, a tool's input and output fenced. */
  public static String preview(Session.Item item) {
    return switch (item) {
      case Session.Tool t ->
          "**" + t.name() + "**\n\n" + fenced("Input", t.input()) + fenced("Output", t.output());
      case Session.Plan p -> {
        var out = new StringBuilder();
        for (var todo : p.todos()) {
          out.append(todo.state() == Todo.State.DONE ? "- [x] " : "- [ ] ")
              .append(todo.text())
              .append('\n');
        }
        yield out.toString();
      }
      case Session.SubAgent a ->
          "**" + a.label() + "**" + (a.task().isBlank() ? "" : "\n\n" + a.task());
      case Session.Call(var call) -> "Model call `" + call.id() + "`: " + Trajectory.figures(call);
      default -> raw(item);
    };
  }

  /** The whole text of {@code item}, as it is: a tool's input, then its output. */
  public static String raw(Session.Item item) {
    return switch (item) {
      case Session.User u -> u.text();
      case Session.Steer st -> st.text();
      case Session.Reply r -> r.text();
      case Session.Thought t -> t.text();
      case Session.Notice n -> n.text();
      case Session.Summary sm -> sm.text();
      case Session.Plan p -> {
        var out = new StringBuilder();
        for (var todo : p.todos()) {
          out.append('[').append(todo.state().name().toLowerCase(Locale.ROOT)).append("] ");
          out.append(todo.text()).append('\n');
        }
        yield out.toString();
      }
      case Session.Checkpoint c -> c.path() + "\n\n" + c.before();
      case Session.Tool t -> t.input() + (t.output().isEmpty() ? "" : "\n\n" + t.output());
      case Session.SubAgent a -> a.task();
      case Session.Call(var call) -> Trajectory.figures(call);
    };
  }

  /** The fields of {@code item} as the session keeps them, one per line, strings quoted. */
  public static String source(Session.Item item) {
    var fields = new ArrayList<String[]>();
    String kind;
    switch (item) {
      case Session.User u -> {
        kind = "user";
        fields.add(text("text", u.text()));
      }
      case Session.Steer st -> {
        kind = "steer";
        fields.add(text("id", st.id()));
        fields.add(text("text", st.text()));
        fields.add(plain("delivered", st.delivered()));
      }
      case Session.Reply r -> {
        kind = "reply";
        fields.add(text("block", r.block()));
        fields.add(text("text", r.text()));
      }
      case Session.Thought t -> {
        kind = "thought";
        fields.add(text("block", t.block()));
        fields.add(text("text", t.text()));
      }
      case Session.Notice n -> {
        kind = "notice";
        fields.add(text("text", n.text()));
        fields.add(plain("error", n.error()));
      }
      case Session.Summary sm -> {
        kind = "summary";
        fields.add(text("text", sm.text()));
      }
      case Session.Plan p -> {
        kind = "plan";
        var todos = new ArrayList<String>();
        for (var t : p.todos()) {
          todos.add(
              "{text: "
                  + quote(t.text())
                  + ", state: "
                  + quote(t.state().name().toLowerCase(Locale.ROOT))
                  + "}");
        }
        fields.add(new String[] {"todos", "[" + String.join(", ", todos) + "]"});
      }
      case Session.Checkpoint c -> {
        kind = "checkpoint";
        fields.add(text("path", c.path()));
        fields.add(text("before", c.before()));
      }
      case Session.Tool t -> {
        kind = "tool";
        fields.add(text("call", t.call()));
        fields.add(text("name", t.name()));
        fields.add(text("input", t.input()));
        fields.add(text("path", t.path()));
        fields.add(text("state", t.state().name().toLowerCase(Locale.ROOT)));
        fields.add(text("output", t.output()));
      }
      case Session.SubAgent a -> {
        kind = "subagent";
        fields.add(text("id", a.id()));
        fields.add(text("name", a.name()));
        fields.add(text("role", a.role()));
        fields.add(text("task", a.task()));
        fields.add(text("model", a.model()));
        fields.add(text("state", a.state().name().toLowerCase(Locale.ROOT)));
        fields.add(plain("seconds", a.seconds()));
        fields.add(plain("items", a.session().items().size()));
      }
      case Session.Call(var call) -> {
        kind = "call";
        fields.add(text("id", call.id()));
        fields.add(plain("context", call.context()));
        fields.add(plain("cached", call.cached()));
        fields.add(plain("output", call.output()));
        fields.add(plain("began", call.began()));
        fields.add(plain("first", call.first()));
        fields.add(plain("last", call.last()));
      }
    }
    var out = new StringBuilder("{\n  kind: ").append(quote(kind));
    for (var f : fields) {
      out.append(",\n  ").append(f[0]).append(": ").append(f[1]);
    }
    return out.append("\n}").toString();
  }

  private static String[] text(String name, String value) {
    var cut =
        value.length() > FIELD
            ? value.substring(0, FIELD) + "… (" + value.length() + " characters)"
            : value;
    return new String[] {name, quote(cut)};
  }

  private static String[] plain(String name, Object value) {
    return new String[] {name, String.valueOf(value)};
  }

  /** {@code s} as a JSON string. */
  static String quote(String s) {
    var out = new StringBuilder(s.length() + 2).append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20) {
            out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    return out.append('"').toString();
  }

  private static String fenced(String title, String text) {
    if (text.isEmpty()) {
      return "";
    }
    var fence = text.contains("```") ? "~~~~" : "```";
    return title
        + "\n\n"
        + fence
        + "\n"
        + text
        + (text.endsWith("\n") ? "" : "\n")
        + fence
        + "\n\n";
  }

  private static String length(String text) {
    int lines = text.isEmpty() ? 0 : (int) text.lines().count();
    return text.length() + " characters · " + lines + (lines == 1 ? " line" : " lines");
  }

  private static String title(String name) {
    var lower = name.toLowerCase(Locale.ROOT).replace('_', ' ');
    return lower.isEmpty() ? lower : Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
  }

  private static String millis(long ms) {
    return ms < 1000 ? ms + " ms" : String.format(Locale.ROOT, "%.2f s", ms / 1000.0);
  }
}
