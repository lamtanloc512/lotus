package lotus.agent.scope;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lotus.agent.CellEdit;

/**
 * A Jupyter notebook ({@code .ipynb}) as the agent reads and edits it. Pure (FP core): text in,
 * text out.
 *
 * <p>An edit works on the file's text, not on a parsed and rewritten tree: a small scanner finds
 * where each cell of the top-level {@code cells} array starts and ends, and where each key of a
 * cell does. A replace changes only the members it must ({@code source}, and for a new type {@code
 * cell_type} and the keys that type needs or forbids); every other member keeps its text, numbers
 * as written included. An insert or a delete changes one cell's span and the separator next to it.
 * What is written uses the file's indentation, its line ending and Jupyter's key order. Numbers
 * JSON has no name for ({@code NaN}, {@code Infinity}), which Python writes, are read as numbers.
 *
 * <p>Laws ({@code NotebookLawsTest}): after a replace, the cell reads back with the new source and
 * type and the text before and after its span is unchanged; a replace with what the cell holds
 * gives the text back; inserting a cell then deleting it gives back the text byte for byte; an
 * insert or a delete leaves every other cell's text as it was; an edit of a valid notebook leaves a
 * valid notebook in the file's one line ending, and an edit that would not is refused; {@link
 * #render} is never longer than the characters it is given.
 */
final class Notebook {

  private Notebook() {}

  /** The most characters of one cell's outputs that {@link #render} shows. */
  static final int MAX_OUTPUT = 2_000;

  /** The most characters of a cell's id and of the language a heading shows. */
  private static final int MAX_NAME = 64;

  /** The room {@link #render} keeps for the line that says where to read on. */
  private static final int TRAILER = 120;

  private static final ObjectMapper JSON =
      JsonMapper.builder().enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS).build();

  private static final Pattern CELL_ID = Pattern.compile("[a-zA-Z0-9_-]{1,64}");

  /** A {@code \\u} escape that is not itself escaped: Jupyter writes its hex digits small. */
  private static final Pattern LOWER_HEX =
      Pattern.compile("(?<!\\\\)((?:\\\\\\\\)*)\\\\u([0-9A-F]{4})");

  private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[A-Za-z]");

  /** What a cell holds. */
  enum Kind {
    CODE,
    MARKDOWN,
    RAW;

    /** The name {@code cell_type} gives it. */
    String json() {
      return name().toLowerCase(Locale.ROOT);
    }

    /** The kind {@code name} names, without case; empty for any other. */
    static Optional<Kind> named(String name) {
      for (var k : values()) {
        if (k.json().equalsIgnoreCase(name == null ? "" : name.strip())) {
          return Optional.of(k);
        }
      }
      return Optional.empty();
    }
  }

  /** Which cell an edit is about. */
  sealed interface Ref {
    /** The cell whose {@code id} is {@code id}. */
    record Id(String id) implements Ref {
      public Id {
        Objects.requireNonNull(id, "id");
      }
    }

    /** The cell at {@code index}, from 0. */
    record At(int index) implements Ref {}
  }

  /**
   * One cell as the agent reads it.
   *
   * @param index its place, from 0
   * @param id its {@code id}, or {@code ""} in a notebook older than format 4.5
   * @param type its {@code cell_type}
   * @param source its source as one text
   * @param executionCount a code cell's execution count, if it ran
   * @param outputs a code cell's outputs as text, one entry per output
   */
  record Cell(
      int index,
      String id,
      String type,
      String source,
      Optional<Integer> executionCount,
      List<String> outputs) {
    public Cell {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(type, "type");
      Objects.requireNonNull(source, "source");
      Objects.requireNonNull(executionCount, "executionCount");
      outputs = List.copyOf(outputs);
    }
  }

  /** The outcome of an edit: the notebook's new text, or why it could not be made. */
  sealed interface Edited {
    /**
     * The edit made.
     *
     * @param text the notebook's new text
     * @param index the touched cell's place (a deleted cell's former place)
     * @param id the touched cell's id, or {@code ""}
     */
    record Done(String text, int index, String id) implements Edited {
      public Done {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(id, "id");
      }
    }

    /** No edit: {@code reason} says why. */
    record Failed(String reason) implements Edited {
      public Failed {
        Objects.requireNonNull(reason, "reason");
      }
    }
  }

  /** Where a cell's text is in the file: {@code [start, end)}. */
  record Span(int start, int end) {}

  /**
   * Where the {@code cells} array and its cells are.
   *
   * @param open the index of its {@code [}
   * @param close the index of its {@code ]}
   * @param cells each cell's span, in order
   */
  record Layout(int open, int close, List<Span> cells) {
    Layout {
      cells = List.copyOf(cells);
    }
  }

  /** Whether {@code path} names a notebook. */
  static boolean is(String path) {
    return path != null && path.toLowerCase(Locale.ROOT).endsWith(".ipynb");
  }

  /** The cells of {@code text}; empty when it is not a notebook's JSON. */
  static Optional<List<Cell>> cells(String text) {
    var layout = layout(text);
    if (layout.isEmpty()) {
      return Optional.empty();
    }
    var out = new ArrayList<Cell>();
    var spans = layout.get().cells();
    for (int i = 0; i < spans.size(); i++) {
      var node = node(text, spans.get(i));
      if (node.isEmpty()) {
        return Optional.empty();
      }
      out.add(cell(i, node.get()));
    }
    return Optional.of(List.copyOf(out));
  }

  private static Cell cell(int index, ObjectNode n) {
    var outputs = new ArrayList<String>();
    for (var o : n.path("outputs")) {
      outputs.add(output(o));
    }
    var count = n.path("execution_count");
    return new Cell(
        index,
        n.path("id").asText(""),
        n.path("cell_type").asText(""),
        joined(n.path("source")),
        count.isInt() ? Optional.of(count.asInt()) : Optional.empty(),
        outputs);
  }

  /** One output as text: a stream's text, a result's plain text, an error and its traceback. */
  private static String output(JsonNode o) {
    var type = o.path("output_type").asText("");
    return switch (type) {
      case "stream" -> joined(o.path("text"));
      case "error" -> {
        var lines = new ArrayList<String>();
        lines.add(o.path("ename").asText("") + ": " + o.path("evalue").asText(""));
        for (var line : o.path("traceback")) {
          lines.add(line.asText(""));
        }
        yield ANSI.matcher(String.join("\n", lines)).replaceAll("");
      }
      case "execute_result", "display_data" -> {
        var data = o.path("data");
        if (data.has("text/plain")) {
          yield joined(data.get("text/plain"));
        }
        var kinds = new ArrayList<String>();
        data.fieldNames().forEachRemaining(kinds::add);
        yield "[" + String.join(", ", kinds) + " output]";
      }
      default -> "[" + type + " output]";
    };
  }

  /** A source or text field, a string or a list of lines, as one text. */
  private static String joined(JsonNode n) {
    if (n.isArray()) {
      var out = new StringBuilder();
      n.forEach(line -> out.append(line.asText("")));
      return out.toString();
    }
    return n.asText("");
  }

  /**
   * The notebook as {@code read_file} shows it: a heading, then the cells from {@code from} on
   * (from 0), at most {@code limit} of them, each with its place, id, type, source and outputs
   * (each cell's outputs cut at {@link #MAX_OUTPUT}). Never longer than {@code maxChars} when that
   * is 1,000 or more: a cell too long for the room left is the last shown, its source and outputs
   * cut and the cut named. Empty when {@code text} is not a notebook.
   */
  static Optional<String> render(String text, int from, int limit, int maxChars) {
    return cells(text)
        .map(cells -> {
          int start = Math.clamp(from, 0, cells.size());
          int end = (int) Math.min(cells.size(), (long) start + Math.max(0, limit));
          var out = new StringBuilder();
          out.append("Notebook with ")
              .append(cells.size())
              .append(cells.size() == 1 ? " cell" : " cells")
              .append(language(text).map(l -> ", language " + cut(l, MAX_NAME)).orElse(""))
              .append(". Edit cells with notebook_edit, by id or index.\n");
          int last = start - 1;
          for (int i = start; i < end; i++) {
            int room = maxChars - TRAILER - out.length();
            var block = block(cells.get(i), Integer.MAX_VALUE);
            if (block.length() <= room) {
              out.append(block);
              last = i;
              continue;
            }
            if (i == start) {
              out.append(block(cells.get(i), room));
              last = i;
            }
            break;
          }
          if (last < cells.size() - 1) {
            out.append("[Cells ")
                .append(start)
                .append('-')
                .append(last)
                .append(" of 0-")
                .append(cells.size() - 1)
                .append(" shown. Read on with offset ")
                .append(last + 1)
                .append(".]\n");
          }
          return out.toString();
        });
  }

  /** One cell as {@link #render} shows it, in about {@code room} characters at most. */
  private static String block(Cell c, int room) {
    var head = new StringBuilder("\n## Cell ").append(c.index());
    if (!c.id().isEmpty()) {
      head.append(" · id ").append(cut(c.id(), MAX_NAME));
    }
    head.append(" · ").append(cut(c.type(), MAX_NAME));
    c.executionCount().ifPresent(n -> head.append(" · [").append(n).append(']'));
    head.append('\n');
    var all = String.join("\n", c.outputs());
    int budget = room == Integer.MAX_VALUE ? room : Math.max(0, room - head.length() - 160);
    int outputs = Math.min(all.length(), MAX_OUTPUT);
    if ((long) c.source().length() + outputs > budget) {
      outputs = Math.min(outputs, budget / 4);
    }
    int source = (int) Math.min(c.source().length(), (long) budget - outputs);
    var out = head.append(cut(c.source(), source));
    if (out.charAt(out.length() - 1) != '\n') {
      out.append('\n');
    }
    if (source < c.source().length()) {
      out.append("[Source cut at ")
          .append(source)
          .append(" of ")
          .append(c.source().length())
          .append(" characters.]\n");
    }
    if (!c.outputs().isEmpty()) {
      out.append("### Outputs\n").append(cut(all, outputs));
      if (outputs == 0 || all.charAt(outputs - 1) != '\n') {
        out.append('\n');
      }
      if (outputs < all.length()) {
        out.append("[Outputs cut at ")
            .append(outputs)
            .append(" of ")
            .append(all.length())
            .append(" characters.]\n");
      }
    }
    return out.toString();
  }

  /** The first {@code max} characters of {@code s}, never half a surrogate pair. */
  private static String cut(String s, int max) {
    if (s.length() <= max) {
      return s;
    }
    int end = Math.max(0, max);
    if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) {
      end--;
    }
    return s.substring(0, end);
  }

  private static Optional<String> language(String text) {
    return root(text)
        .flatMap(root -> {
          var name = root.path("metadata").path("language_info").path("name").asText("");
          if (name.isEmpty()) {
            name = root.path("metadata").path("kernelspec").path("language").asText("");
          }
          return name.isEmpty() ? Optional.<String>empty() : Optional.of(name);
        });
  }

  /** The whole notebook's JSON object; empty when the text does not read as one. */
  private static Optional<ObjectNode> root(String text) {
    try {
      return JSON.readTree(text) instanceof ObjectNode o ? Optional.of(o) : Optional.empty();
    } catch (JsonProcessingException e) {
      return Optional.empty();
    }
  }

  /** The line ending the file uses: that of its first line, {@code \n} when it has one line. */
  static String newline(String text) {
    int nl = text.indexOf('\n');
    return nl > 0 && text.charAt(nl - 1) == '\r' ? "\r\n" : "\n";
  }

  /**
   * {@code text} with the cell {@code ref} names given {@code source}, and {@code type} if set. A
   * cell that becomes code loses {@code attachments} and gets {@code outputs} and {@code
   * execution_count} if it has none; one that stops being code loses those two. A cell with no id
   * in a format that has ids (4.5 or later) gets {@code newId}. Refused when the cell would not be
   * valid.
   */
  static Edited replace(String text, Ref ref, Optional<Kind> type, String source, String newId) {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(newId, "newId");
    var found = find(text, ref);
    if (found instanceof Found.Missing(var reason)) {
      return new Edited.Failed(reason);
    }
    var at = (Found.At) found;
    var old = at.cell();
    boolean named = !old.path("id").asText("").isEmpty();
    var id = named || !at.ids() ? old.path("id").asText("") : newId;
    var oldSource = old.path("source");
    boolean retype = type.isPresent() && !type.get().json().equals(old.path("cell_type").asText());
    boolean resource =
        !(oldSource.isTextual() || oldSource.isArray()) || !joined(oldSource).equals(source);
    if (!retype && !resource) {
      return new Edited.Done(text, at.index(), old.path("id").asText(""));
    }
    var span = at.layout().cells().get(at.index());
    var members = members(text, span);
    if (members.isEmpty()) {
      return new Edited.Failed("cell " + at.index() + " could not be read");
    }
    var cell = new Members(text, span, members.get(), style(text, at.layout()).unit());
    if (resource) {
      cell.set("source", sourceNode(source, oldSource.isTextual()));
    }
    if (!named && at.ids()) {
      cell.set("id", JsonNodeFactory.instance.textNode(id));
    }
    if (retype) {
      cell.set("cell_type", JsonNodeFactory.instance.textNode(type.get().json()));
      if (type.get() == Kind.CODE) {
        cell.remove("attachments");
        cell.add("execution_count", JsonNodeFactory.instance.nullNode());
        cell.add("outputs", JsonNodeFactory.instance.arrayNode());
      } else {
        cell.remove("execution_count");
        cell.remove("outputs");
      }
    }
    cell.add("metadata", JsonNodeFactory.instance.objectNode());
    var written = cell.text();
    var out = text.substring(0, span.start()) + written + text.substring(span.end());
    return checked(
        out, new Span(span.start(), span.start() + written.length()), at.index(), id, at.ids());
  }

  /**
   * {@code text} with a new cell of {@code type} holding {@code source} after the cell {@code
   * after} names, or first when it names none. It gets {@code id} when the notebook's format (4.5
   * or later) has cell ids.
   */
  static Edited insert(String text, Optional<Ref> after, Kind type, String source, String id) {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(id, "id");
    var root = root(text);
    var layout = layout(text);
    if (root.isEmpty() || layout.isEmpty()) {
      return new Edited.Failed(unread(text));
    }
    int place = 0;
    if (after.isPresent()) {
      var found = find(text, after.get());
      if (found instanceof Found.Missing(var reason)) {
        return new Edited.Failed(reason);
      }
      place = ((Found.At) found).index() + 1;
    }
    var cell = JsonNodeFactory.instance.objectNode();
    cell.put("cell_type", type.json());
    if (type == Kind.CODE) {
      cell.putNull("execution_count");
    }
    var withIds = hasIds(root.get());
    if (withIds) {
      cell.put("id", id);
    }
    cell.set("metadata", JsonNodeFactory.instance.objectNode());
    if (type == Kind.CODE) {
      cell.set("outputs", JsonNodeFactory.instance.arrayNode());
    }
    cell.set("source", sourceNode(source, false));
    var l = layout.get();
    var style = style(text, l);
    var nl = newline(text);
    var written = write(cell, style.unit(), style.cellIndent()).replace("\n", nl);
    var between = style.between().replace("\r\n", "\n").replace("\n", nl);
    var spans = l.cells();
    String out;
    int start;
    if (spans.isEmpty()) {
      var lead = style.unit() == null ? "" : nl + style.cellIndent();
      var inner = style.unit() == null ? written : lead + written + nl + style.topIndent();
      start = l.open() + 1 + lead.length();
      out = text.substring(0, l.open() + 1) + inner + text.substring(l.close());
    } else if (place == 0) {
      start = spans.getFirst().start();
      out = text.substring(0, start) + written + "," + between + text.substring(start);
    } else {
      int end = spans.get(place - 1).end();
      start = end + 1 + between.length();
      out = text.substring(0, end) + "," + between + written + text.substring(end);
    }
    return checked(
        out, new Span(start, start + written.length()), place, withIds ? id : "", withIds);
  }

  /** {@code text} without the cell {@code ref} names. */
  static Edited delete(String text, Ref ref) {
    var found = find(text, ref);
    if (found instanceof Found.Missing(var reason)) {
      return new Edited.Failed(reason);
    }
    var at = (Found.At) found;
    var spans = at.layout().cells();
    int i = at.index();
    String out;
    if (i > 0) {
      out = text.substring(0, spans.get(i - 1).end()) + text.substring(spans.get(i).end());
    } else if (spans.size() > 1) {
      out = text.substring(0, spans.get(0).start()) + text.substring(spans.get(1).start());
    } else {
      out = text.substring(0, at.layout().open() + 1) + text.substring(at.layout().close());
    }
    return new Edited.Done(out, i, at.cell().path("id").asText(""));
  }

  /**
   * What an edit would do, as the user approving it reads it.
   *
   * @param cell the edit and its cell: its place, id and type, or where a new cell goes
   * @param before the source the edit replaces or deletes, cut to {@link CellEdit#SHOWN_LINES}
   *     lines and {@link CellEdit#SHOWN_CHARS} characters; {@code ""} for an insert
   */
  record Preview(String cell, String before) {
    Preview {
      Objects.requireNonNull(cell, "cell");
      Objects.requireNonNull(before, "before");
    }
  }

  /**
   * What {@code mode} on the cell {@code ref} names, with {@code type} if set, would do to {@code
   * text}; empty when it names no cell of a notebook, and then the edit is refused too.
   */
  static Optional<Preview> preview(
      String text, CellEdit mode, Optional<Ref> ref, Optional<Kind> type) {
    if (mode == CellEdit.INSERT && ref.isEmpty()) {
      return layout(text)
          .map(l ->
              new Preview("Insert a " + type.map(Kind::json).orElse("new") + " cell first", ""));
    }
    if (ref.isEmpty() || !(find(text, ref.get()) instanceof Found.At at)) {
      return Optional.empty();
    }
    var c = cell(at.index(), at.cell());
    var name = "cell " + c.index() + (c.id().isEmpty() ? "" : " · id " + cut(c.id(), MAX_NAME));
    var named = name + " · " + cut(c.type(), MAX_NAME);
    return Optional.of(
        switch (mode) {
          case REPLACE ->
              new Preview(
                  "Replace "
                      + named
                      + type.filter(k -> !k.json().equals(c.type()))
                          .map(k -> ", as " + k.json())
                          .orElse(""),
                  shown(c.source()));
          case INSERT ->
              new Preview(
                  "Insert a " + type.map(Kind::json).orElse("new") + " cell after " + named, "");
          case DELETE -> new Preview("Delete " + named, shown(c.source()));
        });
  }

  private static String shown(String source) {
    int end = -1;
    for (int i = 0; i < CellEdit.SHOWN_LINES && end < source.length(); i++) {
      int nl = source.indexOf('\n', end + 1);
      end = nl < 0 ? source.length() : nl;
    }
    return cut(
        end >= source.length() - 1 ? source : source.substring(0, end), CellEdit.SHOWN_CHARS);
  }

  /**
   * What an edit's card showed of its cell: its id ({@code ""} when it has none) and a digest of
   * its source. The tool compares it with the cell it is about to touch.
   */
  record Seen(String id, String digest) {
    Seen {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(digest, "digest");
    }
  }

  /** What the cell {@code ref} names in {@code text} is now; empty when it names none. */
  static Optional<Seen> seen(String text, Ref ref) {
    if (!(find(text, ref) instanceof Found.At at)) {
      return Optional.empty();
    }
    var c = cell(at.index(), at.cell());
    try {
      var digest =
          MessageDigest.getInstance("SHA-256").digest(c.source().getBytes(StandardCharsets.UTF_8));
      return Optional.of(new Seen(c.id(), HexFormat.of().formatHex(digest)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** What {@link #find} found. */
  private sealed interface Found {
    record At(Layout layout, int index, ObjectNode cell, boolean ids) implements Found {}

    record Missing(String reason) implements Found {}
  }

  private static Found find(String text, Ref ref) {
    var root = root(text);
    var layout = layout(text);
    if (root.isEmpty() || layout.isEmpty()) {
      return new Found.Missing(unread(text));
    }
    var ids = hasIds(root.get());
    var spans = layout.get().cells();
    switch (ref) {
      case Ref.At(int index) -> {
        if (index < 0 || index >= spans.size()) {
          return new Found.Missing(
              "no cell at index " + index + "; the notebook has " + spans.size() + " (from 0)");
        }
        return node(text, spans.get(index))
            .<Found>map(n -> new Found.At(layout.get(), index, n, ids))
            .orElse(new Found.Missing("cell " + index + " is not a JSON object"));
      }
      case Ref.Id(String id) -> {
        for (int i = 0; i < spans.size(); i++) {
          var n = node(text, spans.get(i));
          if (n.isPresent() && n.get().path("id").asText("").equals(id)) {
            return new Found.At(layout.get(), i, n.get(), ids);
          }
        }
        return new Found.Missing("no cell has id " + id);
      }
    }
  }

  private static String unread(String text) {
    return layout(text).isEmpty()
        ? "the file is not a notebook: no cells array was found"
        : "the notebook is not valid JSON, so it was left as it is; fix it with edit_file";
  }

  private static boolean hasIds(ObjectNode root) {
    int major = root.path("nbformat").asInt(4);
    int minor = root.path("nbformat_minor").asInt(0);
    return major > 4 || major == 4 && minor >= 5;
  }

  /** {@code text} as done, or refused when the cell at {@code span} is not a valid cell. */
  private static Edited checked(String text, Span span, int index, String id, boolean ids) {
    var problem =
        node(text, span).map(n -> problem(n, ids)).orElse(Optional.of("it is not a JSON object"));
    return problem
        .<Edited>map(p ->
            new Edited.Failed(
                "the edit would leave cell "
                    + index
                    + " invalid ("
                    + p
                    + "), so the notebook was left as it is"))
        .orElseGet(() -> new Edited.Done(text, index, id));
  }

  /**
   * Why {@code cell} is not a valid cell of nbformat 4, with ids when {@code ids}; empty when it
   * is.
   */
  static Optional<String> problem(ObjectNode cell, boolean ids) {
    var type = Kind.named(cell.path("cell_type").asText(""));
    if (!cell.path("cell_type").isTextual() || type.isEmpty()) {
      return Optional.of("its cell_type is not code, markdown or raw");
    }
    if (!cell.path("metadata").isObject()) {
      return Optional.of("it has no metadata object");
    }
    var source = cell.path("source");
    boolean lines = source.isArray();
    for (var line : source) {
      lines &= line.isTextual();
    }
    if (!source.isTextual() && !lines) {
      return Optional.of("its source is not text or a list of lines");
    }
    if (ids && !CELL_ID.matcher(cell.path("id").asText("")).matches()) {
      return Optional.of("it has no id of 1 to 64 letters, digits, - or _");
    }
    if (type.get() == Kind.CODE) {
      var count = cell.path("execution_count");
      if (!cell.path("outputs").isArray()) {
        return Optional.of("a code cell needs outputs");
      }
      if (!cell.has("execution_count") || !(count.isNull() || count.isIntegralNumber())) {
        return Optional.of("a code cell needs an execution_count, a number or null");
      }
      if (cell.has("attachments")) {
        return Optional.of("a code cell has no attachments");
      }
    } else if (cell.has("outputs") || cell.has("execution_count")) {
      return Optional.of("only a code cell has outputs and an execution_count");
    }
    return Optional.empty();
  }

  /** One key of a cell's object and where its key and value are. */
  record Member(String key, int keyStart, int keyEnd, int valueStart, int valueEnd) {}

  /** The members of the object at {@code span}, in order; empty when it is not an object. */
  static Optional<List<Member>> members(String text, Span span) {
    try {
      var s = new Scanner(text);
      s.at = span.start();
      s.expect('{');
      s.space();
      var out = new ArrayList<Member>();
      if (s.peek() == '}') {
        return Optional.of(List.of());
      }
      while (true) {
        s.space();
        int keyStart = s.at;
        var key = s.string();
        int keyEnd = s.at;
        s.space();
        s.expect(':');
        s.space();
        int valueStart = s.at;
        s.value();
        out.add(new Member(key, keyStart, keyEnd, valueStart, s.at));
        s.space();
        if (s.peek() != ',') {
          break;
        }
        s.at++;
      }
      return s.peek() == '}' ? Optional.of(List.copyOf(out)) : Optional.empty();
    } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /**
   * A cell's text as its members, changed one key at a time: an untouched member keeps its text, a
   * set value is written at the member's indentation, and a new key goes where Jupyter's sorted
   * order puts it. Local mutation inside {@link #replace} only.
   */
  private static final class Members {
    private final String prefix;
    private final String suffix;
    private final String colon;
    private final List<String> separators;
    private final String separator;
    private final String unit;
    private final String indent;
    private final String newline;
    private final List<String> keys = new ArrayList<>();
    private final List<String> heads = new ArrayList<>();
    private final List<String> values = new ArrayList<>();

    Members(String text, Span span, List<Member> members, String unit) {
      newline = newline(text);
      var seps = new ArrayList<String>();
      for (int i = 0; i < members.size(); i++) {
        var m = members.get(i);
        keys.add(m.key());
        heads.add(text.substring(m.keyStart(), m.valueStart()));
        values.add(text.substring(m.valueStart(), m.valueEnd()));
        if (i > 0) {
          seps.add(text.substring(members.get(i - 1).valueEnd(), m.keyStart()));
        }
      }
      separators = List.copyOf(seps);
      if (members.isEmpty()) {
        prefix = "{";
        suffix = "}";
        colon = ": ";
        indent = null;
      } else {
        var first = members.getFirst();
        prefix = text.substring(span.start(), first.keyStart());
        suffix = text.substring(members.getLast().valueEnd(), span.end());
        colon = text.substring(first.keyEnd(), first.valueStart());
        indent = indentBefore(text, first.keyStart()).orElse(null);
      }
      this.unit = indent == null ? null : unit;
      separator =
          !separators.isEmpty()
              ? separators.getFirst()
              : indent == null ? ", " : "," + newline + indent;
    }

    void set(String key, JsonNode value) {
      int i = keys.indexOf(key);
      if (i < 0) {
        add(key, value);
      } else {
        values.set(i, written(value));
      }
    }

    void add(String key, JsonNode value) {
      if (keys.contains(key)) {
        return;
      }
      int i = 0;
      while (i < keys.size() && keys.get(i).compareTo(key) < 0) {
        i++;
      }
      keys.add(i, key);
      heads.add(i, scalar(JsonNodeFactory.instance.textNode(key)) + colon);
      values.add(i, written(value));
    }

    void remove(String key) {
      int i = keys.indexOf(key);
      if (i >= 0) {
        keys.remove(i);
        heads.remove(i);
        values.remove(i);
      }
    }

    private String written(JsonNode value) {
      return write(value, unit, indent == null ? "" : indent).replace("\n", newline);
    }

    String text() {
      var out = new StringBuilder(prefix);
      for (int i = 0; i < keys.size(); i++) {
        if (i > 0) {
          out.append(i - 1 < separators.size() ? separators.get(i - 1) : separator);
        }
        out.append(heads.get(i)).append(values.get(i));
      }
      return out.append(suffix).toString();
    }
  }

  private static Optional<ObjectNode> node(String text, Span span) {
    try {
      return JSON.readTree(text.substring(span.start(), span.end())) instanceof ObjectNode o
          ? Optional.of(o)
          : Optional.empty();
    } catch (JsonProcessingException e) {
      return Optional.empty();
    }
  }

  /** A source as Jupyter keeps it: lines that keep their line breaks, or one string. */
  private static JsonNode sourceNode(String source, boolean asString) {
    if (asString) {
      return JsonNodeFactory.instance.textNode(source);
    }
    var lines = JsonNodeFactory.instance.arrayNode();
    int from = 0;
    while (from < source.length()) {
      int nl = source.indexOf('\n', from);
      int to = nl < 0 ? source.length() : nl + 1;
      lines.add(source.substring(from, to));
      from = to;
    }
    return lines;
  }

  /**
   * How the file is indented: one level ({@code null} when it is written on one line), the indent
   * of a cell, of the top level's keys, and what goes between two cells after the comma.
   */
  record Style(String unit, String cellIndent, String topIndent, String between) {}

  static Style style(String text, Layout layout) {
    var spans = layout.cells();
    var top = indentBefore(text, layout.open());
    var topKeys = top.orElse("");
    if (!spans.isEmpty()) {
      var cellIndent = indentBefore(text, spans.getFirst().start());
      if (cellIndent.isEmpty()) {
        var between =
            spans.size() > 1 ? text.substring(spans.get(0).end() + 1, spans.get(1).start()) : "";
        return new Style(null, "", topKeys, between);
      }
      var start = spans.getFirst().start();
      int key = text.indexOf('"', start);
      var inner = key < 0 ? Optional.<String>empty() : indentBefore(text, key);
      var unit =
          inner
              .filter(s -> s.length() > cellIndent.get().length())
              .map(s -> s.substring(cellIndent.get().length()))
              .orElse(" ");
      var between =
          spans.size() > 1
              ? text.substring(spans.get(0).end() + 1, spans.get(1).start())
              : "\n" + cellIndent.get();
      return new Style(unit, cellIndent.get(), topKeys, between);
    }
    if (top.isEmpty()) {
      return new Style(null, "", "", "");
    }
    var unit = topKeys.isEmpty() ? " " : topKeys;
    return new Style(unit, topKeys + unit, topKeys, "\n" + topKeys + unit);
  }

  /**
   * The whitespace between the start of {@code at}'s line and {@code at}, when only whitespace is
   * there; for the {@code [} of the cells array, its key's line.
   */
  private static Optional<String> indentBefore(String text, int at) {
    int i = at - 1;
    while (i >= 0 && text.charAt(i) != '\n') {
      i--;
    }
    var before = text.substring(i + 1, at);
    if (i < 0) {
      return Optional.empty();
    }
    int ws = 0;
    while (ws < before.length() && (before.charAt(ws) == ' ' || before.charAt(ws) == '\t')) {
      ws++;
    }
    if (ws == before.length() || text.charAt(at) == '[') {
      return Optional.of(before.substring(0, ws));
    }
    return Optional.empty();
  }

  /**
   * {@code node} as Jupyter writes it at one level of {@code unit} per depth from {@code indent}:
   * one key or item per line, {@code "key": value}, empty objects and arrays as {@code {}} and
   * {@code []}; on one line when {@code unit} is {@code null}.
   */
  static String write(JsonNode node, String unit, String indent) {
    if (unit == null) {
      try {
        return JSON.writeValueAsString(node);
      } catch (JsonProcessingException e) {
        throw new IllegalStateException(e);
      }
    }
    var out = new StringBuilder();
    write(node, unit, indent, out);
    return out.toString();
  }

  private static void write(JsonNode node, String unit, String indent, StringBuilder out) {
    var inner = indent + unit;
    if (node.isObject() && !node.isEmpty()) {
      out.append("{\n");
      var first = true;
      for (var e : node.properties()) {
        if (!first) {
          out.append(",\n");
        }
        first = false;
        out.append(inner).append(scalar(JsonNodeFactory.instance.textNode(e.getKey())));
        out.append(": ");
        write(e.getValue(), unit, inner, out);
      }
      out.append('\n').append(indent).append('}');
    } else if (node.isArray() && !node.isEmpty()) {
      out.append("[\n");
      for (int i = 0; i < node.size(); i++) {
        if (i > 0) {
          out.append(",\n");
        }
        out.append(inner);
        write(node.get(i), unit, inner, out);
      }
      out.append('\n').append(indent).append(']');
    } else {
      out.append(scalar(node));
    }
  }

  private static String scalar(JsonNode node) {
    try {
      return LOWER_HEX
          .matcher(JSON.writeValueAsString(node))
          .replaceAll(m ->
              Matcher.quoteReplacement(m.group(1) + "\\u" + m.group(2).toLowerCase(Locale.ROOT)));
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Where the top-level {@code cells} array and its cells are; empty when there is none. */
  static Optional<Layout> layout(String text) {
    try {
      var s = new Scanner(text);
      s.space();
      s.expect('{');
      s.space();
      if (s.peek() == '}') {
        return Optional.empty();
      }
      while (true) {
        s.space();
        var key = s.string();
        s.space();
        s.expect(':');
        s.space();
        if (key.equals("cells") && s.peek() == '[') {
          int open = s.at;
          s.at++;
          var spans = new ArrayList<Span>();
          s.space();
          if (s.peek() != ']') {
            while (true) {
              s.space();
              int start = s.at;
              s.value();
              spans.add(new Span(start, s.at));
              s.space();
              if (s.peek() == ',') {
                s.at++;
                continue;
              }
              break;
            }
          }
          s.space();
          if (s.peek() != ']') {
            return Optional.empty();
          }
          return Optional.of(new Layout(open, s.at, spans));
        }
        s.value();
        s.space();
        if (s.peek() != ',') {
          return Optional.empty();
        }
        s.at++;
      }
    } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** Walks JSON text without building it: only where values start and end. */
  private static final class Scanner {
    private final String text;
    private int at;

    Scanner(String text) {
      this.text = text;
    }

    char peek() {
      return text.charAt(at);
    }

    void space() {
      while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
        at++;
      }
    }

    void expect(char c) {
      if (peek() != c) {
        throw new IllegalArgumentException("expected " + c + " at " + at);
      }
      at++;
    }

    String string() {
      int start = at;
      skipString();
      try {
        return JSON.readValue(text.substring(start, at), String.class);
      } catch (JsonProcessingException e) {
        throw new IllegalArgumentException(e);
      }
    }

    void skipString() {
      expect('"');
      while (true) {
        char c = text.charAt(at++);
        if (c == '\\') {
          at++;
        } else if (c == '"') {
          return;
        }
      }
    }

    void value() {
      char c = peek();
      if (c == '"') {
        skipString();
      } else if (c == '{' || c == '[') {
        int depth = 0;
        while (true) {
          char d = peek();
          if (d == '"') {
            skipString();
            continue;
          }
          at++;
          if (d == '{' || d == '[') {
            depth++;
          } else if ((d == '}' || d == ']') && --depth == 0) {
            return;
          }
        }
      } else {
        int start = at;
        while (at < text.length() && ",]} \t\r\n".indexOf(text.charAt(at)) < 0) {
          at++;
        }
        if (at == start) {
          throw new IllegalArgumentException("no value at " + at);
        }
      }
    }
  }
}
