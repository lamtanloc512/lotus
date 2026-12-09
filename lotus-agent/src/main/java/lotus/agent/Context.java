package lotus.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What one request to the model carries (value): each part with where it comes from, how big it is
 * and when it is sent, so the user sees what a message of theirs takes with it. The backend lists
 * what it puts in front of every request (its system prompt, instruction files, the names of skills
 * and subagents, the tools and MCP servers); {@link #conversation} adds what the session itself
 * adds. A part's size is the tokens the backend counted for it when it says, else an estimate from
 * its characters; {@link #settled} sets the whole to the model's own count.
 *
 * <p>Laws (in {@code ContextLawsTest}): the groups hold every part exactly once, in the order of
 * {@link Kind} and in their own order within it; a group's size and the whole's are the sums of
 * their known parts sent with the request, so a part of unknown size or not sent never counts; the
 * estimate of tokens grows with the characters and is zero for none; a context settled to a count
 * carries at least that many tokens, exactly that many when its parts carry no more, and settling
 * twice to the same count is settling once.
 *
 * @param parts the parts, in the order the backend gave them
 * @param caching how the requests are cached, in a sentence; empty when the backend does not say
 * @param counted the tokens of the whole as the model counted them, {@code 0} when not counted
 */
public record Context(List<Part> parts, String caching, long counted) {

  /** A context that says nothing. */
  public static final Context EMPTY = new Context(List.of(), "");

  /** A size that is not known: a backend that runs its own prompt does not show it. */
  public static final int UNMEASURED = -1;

  public Context {
    parts = List.copyOf(parts);
    Objects.requireNonNull(caching, "caching");
    counted = Math.max(0, counted);
  }

  /** A context whose whole the model has not counted. */
  public Context(List<Part> parts, String caching) {
    this(parts, caching, 0);
  }

  /** What kind of thing a part is; the table's groups, in this order. */
  public enum Kind {
    SYSTEM("System prompt"),
    INSTRUCTIONS("Instructions"),
    MEMORY("Memory"),
    SKILL("Skills"),
    AGENT("Subagents"),
    COMMAND("Slash commands"),
    TOOL("Tools"),
    MCP("MCP servers"),
    PLUGIN("Plugins and hooks"),
    CONVERSATION("Conversation"),
    /** What the model counted that no part above names ({@link #settled}). */
    REST("Not itemized");

    /** The group's heading. */
    public final String title;

    Kind(String title) {
      this.title = title;
    }
  }

  /** When a part goes to the model. */
  public enum Sent {
    /** With every request, in front of it. */
    EVERY("Every request"),
    /** With the next request only (a summary's place, steers, attached pictures). */
    NEXT("Next request"),
    /** Only when the agent asks for it with a tool (a skill's body, a subfolder's rules). */
    ON_USE("When read"),
    /** Never: it acts beside the model (a hook) or holds nothing. */
    NEVER("Not sent");

    /** The table's words for it. */
    public final String label;

    Sent(String label) {
      this.label = label;
    }

    /** Whether it is in the next request whatever the agent does. */
    public boolean counts() {
      return this == EVERY || this == NEXT;
    }
  }

  /**
   * One part of a request.
   *
   * @param chars its length in characters, or {@link #UNMEASURED}
   * @param note a line more about it (how it was cut, how many tools a server gives), empty for
   *     none
   * @param tokens its tokens as the backend counted them, or {@link #UNMEASURED} when it did not
   */
  public record Part(
      Kind kind, String name, String source, int chars, Sent sent, String note, int tokens) {
    public Part {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(source, "source");
      Objects.requireNonNull(sent, "sent");
      Objects.requireNonNull(note, "note");
      chars = Math.max(chars, UNMEASURED);
      tokens = Math.max(tokens, UNMEASURED);
    }

    /** A part measured in characters only. */
    public Part(Kind kind, String name, String source, int chars, Sent sent, String note) {
      this(kind, name, source, chars, sent, note, UNMEASURED);
    }

    /** A part the backend counted in tokens. */
    public static Part counted(
        Kind kind, String name, String source, long tokens, Sent sent, String note) {
      return new Part(
          kind, name, source, UNMEASURED, sent, note, Math.clamp(tokens, 0, Integer.MAX_VALUE));
    }

    /** Whether its size is known, counted or estimated. */
    public boolean measured() {
      return chars != UNMEASURED || tokens != UNMEASURED;
    }

    /** Whether the backend counted its tokens, so {@link #size} is no estimate. */
    public boolean exact() {
      return tokens != UNMEASURED;
    }

    /** Its tokens: counted when the backend counted them, else estimated, else {@code -1}. */
    public long size() {
      return exact() ? tokens : chars == UNMEASURED ? UNMEASURED : Context.tokens(chars);
    }

    /** The tokens it adds to the next request: none when its size is unknown or it is not sent. */
    public long counts() {
      return measured() && sent.counts() ? size() : 0;
    }
  }

  /** The parts of one kind, and the tokens they add to the next request. */
  public record Group(Kind kind, List<Part> parts, long size) {
    public Group {
      Objects.requireNonNull(kind, "kind");
      parts = List.copyOf(parts);
    }
  }

  /** About how many tokens {@code chars} characters are: one for every four, rounded up. */
  public static long tokens(long chars) {
    return chars <= 0 ? 0 : (chars + 3) / 4;
  }

  /** The parts by kind, in the order of {@link Kind}; a kind with no part has no group. */
  public List<Group> groups() {
    var out = new ArrayList<Group>();
    for (var kind : Kind.values()) {
      var of = parts.stream().filter(p -> p.kind() == kind).toList();
      if (!of.isEmpty()) {
        out.add(new Group(kind, of, of.stream().mapToLong(Part::counts).sum()));
      }
    }
    return out;
  }

  /** The tokens the next request carries, as far as its parts' sizes are known. */
  public long size() {
    return parts.stream().mapToLong(Part::counts).sum();
  }

  /**
   * Whether some part that goes with the request has no known size, so {@link #size} says too
   * little.
   */
  public boolean partial() {
    return parts.stream().anyMatch(p -> !p.measured() && p.sent().counts());
  }

  /** Whether every part sent with the request was counted by the backend: no estimate in it. */
  public boolean exact() {
    return parts.stream().filter(p -> p.sent().counts()).allMatch(Part::exact);
  }

  /** This context with {@code more} after its parts. */
  public Context with(List<Part> more) {
    var all = new ArrayList<>(parts);
    all.addAll(more);
    return new Context(all, caching, counted);
  }

  /**
   * This context as the model counted it: {@code count} tokens in all, the part its parts do not
   * name added as one {@link Kind#REST} row from {@code source} (what the backend writes itself and
   * what the estimates miss). A count of {@code 0} or less says nothing and changes nothing.
   */
  public Context settled(long count, String source) {
    if (count <= 0) {
      return this;
    }
    var kept = parts.stream().filter(p -> p.kind() != Kind.REST).toList();
    long known = kept.stream().mapToLong(Part::counts).sum();
    var all = new ArrayList<>(kept);
    if (count > known) {
      all.add(
          Part.counted(
              Kind.REST,
              "The rest of the model's count",
              source,
              count - known,
              Sent.EVERY,
              "What the backend writes itself (its prompt, tool definitions, what it keeps of"
                  + " the conversation) and what the estimates above miss"));
    }
    return new Context(all, caching, count);
  }

  /**
   * What {@code session} adds to its next request: the last summary and the conversation since it
   * (all of it the first time a model that forgot the session is asked, {@link Replay}; the model
   * holds it otherwise), the steers not read yet, and the pictures the newest request mentions.
   *
   * @param replayed whether the next request goes out with the conversation in front ({@link
   *     Replay})
   */
  public static List<Part> conversation(Session session, boolean replayed) {
    var items = session.items();
    int from = 0;
    String summary = "";
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof Session.Summary s) {
        from = i + 1;
        summary = s.text();
        break;
      }
    }
    var out = new ArrayList<Part>();
    if (!summary.isEmpty()) {
      out.add(
          new Part(
              Kind.CONVERSATION,
              "Summary",
              "Compaction",
              summary.length(),
              Sent.EVERY,
              "Stands for the conversation before it"));
    }
    int requests = 0;
    long chars = 0;
    var waiting = session.waiting();
    for (var item : items.subList(from, items.size() - waiting.size())) {
      switch (item) {
        case Session.User u -> {
          requests++;
          chars += u.text().length();
        }
        case Session.Reply r -> chars += r.text().length();
        case Session.Steer st -> chars += st.text().length();
        case Session.Tool t -> chars += CellEdit.sent(t.name(), t.input()) + t.output().length();
        default -> {}
      }
    }
    if (requests > 0) {
      out.add(
          new Part(
              Kind.CONVERSATION,
              "Messages",
              "This session",
              (int) Math.min(chars, Integer.MAX_VALUE),
              Sent.EVERY,
              requests
                  + (requests == 1 ? " request" : " requests")
                  + " and what the agent"
                  + " did"
                  + (replayed
                      ? "; sent again in front of the next request, since the model forgot it"
                      : "; the model keeps it between steps")));
    }
    for (var st : waiting) {
      out.add(
          new Part(
              Kind.CONVERSATION,
              "Steer",
              "Sent while the agent works",
              st.text().length(),
              Sent.NEXT,
              "Read at the agent's next step"));
    }
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof Session.User u) {
        for (var picture : Attachments.images(u.text())) {
          out.add(
              new Part(
                  Kind.CONVERSATION,
                  picture,
                  "Mentioned in the newest request",
                  UNMEASURED,
                  Sent.NEXT,
                  "Sent as a picture"));
        }
        break;
      }
    }
    return out;
  }
}
