package lotus.agent.scope;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * A Jupyter notebook ({@code .ipynb}) as the agent reads and edits it. Pure (FP core): text in,
 * text out.
 *
 * <p>An edit works on the file's text, not on a parsed and rewritten tree: a small scanner finds
 * where each cell of the top-level {@code cells} array starts and ends, and only the touched cell's
 * span (with the separator next to it) is replaced. Everything else keeps its bytes: key order,
 * indentation, metadata and the other cells. A new or replaced cell is written in the indentation
 * the file already uses, in Jupyter's key order.
 *
 * <p>Laws ({@code NotebookLawsTest}): after a replace, the cell reads back with the new source and
 * the text before and after its span is unchanged; inserting a cell then deleting it gives back the
 * text byte for byte; a delete leaves every other cell's text as it was.
 */
final class Notebook {

  private Notebook() {}

  /** The most characters of one cell's outputs that {@link #render} shows. */
  static final int MAX_OUTPUT = 2_000;

  private static final ObjectMapper JSON = new ObjectMapper();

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
   * (from 0), at most {@code limit} of them and about {@code maxChars} characters, each with its
   * place, id, type, source and outputs (each cell's outputs cut at {@link #MAX_OUTPUT}). Empty
   * when {@code text} is not a notebook.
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
              .append(language(text).map(l -> ", language " + l).orElse(""))
              .append(". Edit cells with notebook_edit, by id or index.\n");
          int last = start - 1;
          for (int i = start; i < end; i++) {
            var block = block(cells.get(i));
            if (out.length() + block.length() > maxChars && i > start) {
              break;
            }
            out.append(block);
            last = i;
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

  private static String block(Cell c) {
    var out = new StringBuilder("\n## Cell ").append(c.index());
    if (!c.id().isEmpty()) {
      out.append(" · id ").append(c.id());
    }
    out.append(" · ").append(c.type());
    c.executionCount().ifPresent(n -> out.append(" · [").append(n).append(']'));
    out.append('\n').append(c.source());
    if (!c.source().endsWith("\n")) {
      out.append('\n');
    }
    if (!c.outputs().isEmpty()) {
      var all = String.join("\n", c.outputs());
      out.append("### Outputs\n")
          .append(all.length() > MAX_OUTPUT ? all.substring(0, MAX_OUTPUT) : all);
      if (!all.endsWith("\n")) {
        out.append('\n');
      }
      if (all.length() > MAX_OUTPUT) {
        out.append("[Outputs cut at ")
            .append(MAX_OUTPUT)
            .append(" of ")
            .append(all.length())
            .append(" characters.]\n");
      }
    }
    return out.toString();
  }

  private static Optional<String> language(String text) {
    try {
      var root = JSON.readTree(text);
      var name = root.path("metadata").path("language_info").path("name").asText("");
      if (name.isEmpty()) {
        name = root.path("metadata").path("kernelspec").path("language").asText("");
      }
      return name.isEmpty() ? Optional.empty() : Optional.of(name);
    } catch (JsonProcessingException e) {
      return Optional.empty();
    }
  }

  /** {@code text} with the cell {@code ref} names given {@code source}, and {@code type} if set. */
  static Edited replace(String text, Ref ref, Optional<Kind> type, String source) {
    Objects.requireNonNull(source, "source");
    var found = find(text, ref);
    if (found instanceof Found.Missing(var reason)) {
      return new Edited.Failed(reason);
    }
    var at = (Found.At) found;
    var old = at.cell();
    ObjectNode cell;
    if (type.isEmpty() || type.get().json().equals(old.path("cell_type").asText())) {
      cell = old.deepCopy();
      cell.set("source", sourceNode(source, old.path("source").isTextual()));
    } else {
      var fields = new TreeMap<String, JsonNode>();
      old.properties().forEach(e -> fields.put(e.getKey(), e.getValue()));
      fields.put("cell_type", JsonNodeFactory.instance.textNode(type.get().json()));
      fields.put("source", sourceNode(source, old.path("source").isTextual()));
      if (type.get() == Kind.CODE) {
        fields.putIfAbsent("execution_count", JsonNodeFactory.instance.nullNode());
        fields.putIfAbsent("outputs", JsonNodeFactory.instance.arrayNode());
      } else {
        fields.remove("execution_count");
        fields.remove("outputs");
      }
      cell = JsonNodeFactory.instance.objectNode();
      fields.forEach(cell::set);
    }
    var style = style(text, at.layout());
    var span = at.layout().cells().get(at.index());
    var written = write(cell, style.unit(), style.cellIndent());
    return new Edited.Done(
        text.substring(0, span.start()) + written + text.substring(span.end()),
        at.index(),
        cell.path("id").asText(""));
  }

  /**
   * {@code text} with a new cell of {@code type} holding {@code source} after the cell {@code
   * after} names, or first when it names none. It gets {@code id} when the notebook's format (4.5
   * or later) has cell ids.
   */
  static Edited insert(String text, Optional<Ref> after, Kind type, String source, String id) {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(id, "id");
    var layout = layout(text);
    if (layout.isEmpty()) {
      return new Edited.Failed("the file is not a notebook: no cells array was found");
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
    var withIds = hasIds(text);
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
    var written = write(cell, style.unit(), style.cellIndent());
    var spans = l.cells();
    String out;
    if (spans.isEmpty()) {
      var inner =
          style.unit() == null
              ? written
              : "\n" + style.cellIndent() + written + "\n" + style.topIndent();
      out = text.substring(0, l.open() + 1) + inner + text.substring(l.close());
    } else if (place == 0) {
      int start = spans.getFirst().start();
      out = text.substring(0, start) + written + "," + style.between() + text.substring(start);
    } else {
      int end = spans.get(place - 1).end();
      out = text.substring(0, end) + "," + style.between() + written + text.substring(end);
    }
    return new Edited.Done(out, place, withIds ? id : "");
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

  /** What {@link #find} found. */
  private sealed interface Found {
    record At(Layout layout, int index, ObjectNode cell) implements Found {}

    record Missing(String reason) implements Found {}
  }

  private static Found find(String text, Ref ref) {
    var layout = layout(text);
    if (layout.isEmpty()) {
      return new Found.Missing("the file is not a notebook: no cells array was found");
    }
    var spans = layout.get().cells();
    switch (ref) {
      case Ref.At(int index) -> {
        if (index < 0 || index >= spans.size()) {
          return new Found.Missing(
              "no cell at index " + index + "; the notebook has " + spans.size() + " (from 0)");
        }
        return node(text, spans.get(index))
            .<Found>map(n -> new Found.At(layout.get(), index, n))
            .orElse(new Found.Missing("cell " + index + " is not a JSON object"));
      }
      case Ref.Id(String id) -> {
        for (int i = 0; i < spans.size(); i++) {
          var n = node(text, spans.get(i));
          if (n.isPresent() && n.get().path("id").asText("").equals(id)) {
            return new Found.At(layout.get(), i, n.get());
          }
        }
        return new Found.Missing("no cell has id " + id);
      }
    }
  }

  private static boolean hasIds(String text) {
    try {
      var root = JSON.readTree(text);
      int major = root.path("nbformat").asInt(4);
      int minor = root.path("nbformat_minor").asInt(0);
      return major > 4 || major == 4 && minor >= 5;
    } catch (JsonProcessingException e) {
      return false;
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
          .replaceAll(m -> m.group(1) + "\\\\u" + m.group(2).toLowerCase(Locale.ROOT));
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
