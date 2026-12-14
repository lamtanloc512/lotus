package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Delta;
import lotus.api.Rope;
import lotus.studio.domain.settings.Options;

/**
 * What the language servers add to the shown text besides its problems and its structure (ADR
 * 0139): inlay hints ({@code textDocument/inlayHint}), drawn inside the lines, and semantic tokens
 * ({@code textDocument/semanticTokens/full}), whose names are painted over the highlighter's
 * colours in the syntax theme's colour for their TextMate scope ({@link #scope}). Value type.
 *
 * <p>They follow the editor as the folding ranges do: once the shown text rests ({@link #REST}) and
 * the answers are not for it, the server is asked again, both questions in one request. Inlay hints
 * are asked only for the lines around the editor's top ({@link #window}); when the editor scrolls
 * past them ({@link Entry#covers}) and rests, only the hints of the new lines are asked, the
 * semantic tokens, asked of the whole text, kept. A server that says its hints or tokens changed
 * ({@code workspace/inlayHint/refresh}, {@code workspace/semanticTokens/refresh}) makes every entry
 * stale ({@link #stale}), so the shown one is asked again. Meanwhile the last answers stay, carried
 * through each edit ({@link Entry#moved}). An answer for a text that is no longer the one asked
 * about is dropped. A server still loading that answers with nothing is asked again a little later
 * ({@link #RETRY}). With both settings off ({@link Flags#asks}) nothing is asked.
 *
 * @param docs each open document's answers, by file
 */
public record Decorations(Map<Path, Decorations.Entry> docs) {

  /** How long the text must rest before it is asked about. */
  public static final Duration REST = Duration.ofMillis(300);

  /**
   * How long to wait before asking again a server that is still loading and answered with nothing.
   */
  public static final Duration RETRY = Duration.ofSeconds(2);

  /** How many lines of an editor's text the tallest editor shows below its top. */
  public static final int SCREEN = 120;

  /** How many lines above and below what is shown get their hints too. */
  public static final int MARGIN = 100;

  /** Nothing asked yet. */
  public static final Decorations NONE = new Decorations(Map.of());

  public Decorations {
    docs = Map.copyOf(docs);
  }

  /**
   * A hint placed in a text.
   *
   * @param at the index it stands before
   * @param hint what the server said
   */
  public record Placed(int at, Lsp.Hint hint) {
    public Placed {
      Objects.requireNonNull(hint, "hint");
    }
  }

  /**
   * A name a server classed, placed in a text.
   *
   * @param start where it starts
   * @param end where it ends
   * @param scope its TextMate scope ({@link #scope})
   */
  public record Mark(int start, int end, String scope) {
    public Mark {
      Objects.requireNonNull(scope, "scope");
    }
  }

  /**
   * The lines {@code from} to {@code to}, the last left out, whose inlay hints an entry holds.
   * Value type.
   */
  public record Lines(int from, int to) {

    /** No lines. */
    public static final Lines NONE = new Lines(0, 0);

    public Lines {
      if (from < 0 || to < from) {
        throw new IllegalArgumentException("lines " + from + " to " + to);
      }
    }
  }

  /**
   * What the server answered, before it is placed in a text.
   *
   * @param hints the inlay hints, in no set order
   * @param tokens the classed names, in document order
   */
  public record Answer(List<Lsp.Hint> hints, List<Lsp.Token> tokens) {
    public Answer {
      hints = List.copyOf(hints);
      tokens = List.copyOf(tokens);
    }

    public boolean isEmpty() {
      return hints.isEmpty() && tokens.isEmpty();
    }
  }

  /**
   * Which of the settings are on: {@code inlay_hints.enabled}, {@code semantic_tokens.enabled} and
   * the three kinds of hints shown.
   *
   * @param hints whether inlay hints are shown
   * @param tokens whether names are coloured from the server
   * @param types whether type hints are shown
   * @param parameters whether parameter hints are shown
   * @param others whether hints of other kinds are shown
   */
  public record Flags(
      boolean hints, boolean tokens, boolean types, boolean parameters, boolean others) {

    /** The flags {@code o} sets. */
    public static Flags of(Options o) {
      return new Flags(
          o.bool("inlay_hints.enabled"),
          o.bool("semantic_tokens.enabled"),
          o.bool("inlay_hints.show_type_hints"),
          o.bool("inlay_hints.show_parameter_hints"),
          o.bool("inlay_hints.show_other_hints"));
    }

    /** Whether the server is asked at all. */
    public boolean asks() {
      return hints || tokens;
    }

    /** Whether a hint of {@code kind} is shown. */
    public boolean shows(Lsp.HintKind kind) {
      return hints
          && switch (kind) {
            case TYPE -> types;
            case PARAMETER -> parameters;
            case OTHER -> others;
          };
    }
  }

  /**
   * One document's answers.
   *
   * @param text the text {@code hints} and {@code marks} are placed in
   * @param fresh whether the answers were made for {@code text} (else they were carried through
   *     edits)
   * @param asking the text a question is waiting for, if one is
   * @param hints the inlay hints, by index
   * @param marks the classed names, sorted, not overlapping
   * @param lines the lines whose hints were asked
   */
  public record Entry(
      Rope text,
      boolean fresh,
      Optional<Rope> asking,
      List<Placed> hints,
      List<Mark> marks,
      Lines lines) {
    public Entry {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(asking, "asking");
      Objects.requireNonNull(lines, "lines");
      hints = List.copyOf(hints);
      marks = List.copyOf(marks);
    }

    /** Nothing known of {@code text}. */
    public static Entry empty(Rope text) {
      return new Entry(text, false, Optional.empty(), List.of(), List.of(), Lines.NONE);
    }

    public Entry asking(Optional<Rope> a) {
      return new Entry(text, fresh, a, hints, marks, lines);
    }

    /** These answers, fresh again for their text and asking nothing (a failed question). */
    public Entry settled() {
      return new Entry(text, true, Optional.empty(), hints, marks, lines);
    }

    /**
     * These answers, fresh again for their text, asking nothing and taken as the hints of {@code
     * asked} (a failed question about them, not asked again until the editor scrolls past them).
     */
    public Entry settled(Lines asked) {
      return new Entry(text, true, Optional.empty(), hints, marks, asked);
    }

    /**
     * These answers, kept to be drawn but no longer fresh and asking nothing, so they are asked
     * again; the same entry when it already is.
     */
    public Entry stale() {
      return !fresh && asking.isEmpty()
          ? this
          : new Entry(text, false, Optional.empty(), hints, marks, lines);
    }

    /** These answers with {@code m} as the classed names. */
    public Entry marks(List<Mark> m) {
      return new Entry(text, fresh, asking, hints, m, lines);
    }

    /**
     * Whether the hints held are of every line an editor whose top is {@code top} shows ({@link
     * #SCREEN}). Law: the lines of {@link #window}{@code (top, text)} cover {@code top}.
     */
    public boolean covers(int top) {
      int end = Math.min(text.lineCount(), top + SCREEN);
      int start = Math.min(top, end);
      return lines.from() <= start && end <= lines.to();
    }

    /**
     * The answers carried to {@code after}, an edit of {@code text}: a hint inside or at the edges
     * of what the edit replaced, and a mark that touches it, are dropped; what follows moves with
     * the text. Not fresh unless the text is equal. Laws ({@code DecorationsLawsTest}): every hint
     * and mark kept is over the same characters as before; a text that did not change keeps them
     * all.
     */
    public Entry moved(Rope after) {
      if (after == text) {
        return this;
      }
      var delta = Delta.diff(text, after);
      if (delta.isIdentity()) {
        return new Entry(after, fresh, asking, hints, marks, lines);
      }
      var r = delta.replacements().getFirst();
      int shift = r.text().length() - (r.to() - r.from());
      var keptHints = new ArrayList<Placed>(hints.size());
      for (var h : hints) {
        if (h.at() < r.from()) {
          keptHints.add(h);
        } else if (h.at() > r.to()) {
          keptHints.add(new Placed(h.at() + shift, h.hint()));
        }
      }
      var keptMarks = new ArrayList<Mark>(marks.size());
      for (var k : marks) {
        if (k.end() < r.from()) {
          keptMarks.add(k);
        } else if (k.start() > r.to()) {
          keptMarks.add(new Mark(k.start() + shift, k.end() + shift, k.scope()));
        }
      }
      return new Entry(after, false, asking, keptHints, keptMarks, lines);
    }
  }

  /** The entry of {@code file}, if one is kept. */
  public Optional<Entry> of(Path file) {
    return Optional.ofNullable(docs.get(file));
  }

  /** With {@code file}'s entry; documents no longer open ({@code open}) are dropped. */
  public Decorations with(Path file, Entry e, Set<Path> open) {
    var next = new HashMap<Path, Entry>();
    for (var x : docs.entrySet()) {
      if (open.contains(x.getKey())) {
        next.put(x.getKey(), x.getValue());
      }
    }
    next.put(file, e);
    return new Decorations(next);
  }

  /**
   * Every entry {@linkplain Entry#stale stale}; the same value when each already is. Law: a stale
   * entry keeps its hints and marks.
   */
  public Decorations stale() {
    Map<Path, Entry> next = null;
    for (var x : docs.entrySet()) {
      var e = x.getValue().stale();
      if (e != x.getValue()) {
        if (next == null) {
          next = new HashMap<>(docs);
        }
        next.put(x.getKey(), e);
      }
    }
    return next == null ? this : new Decorations(next);
  }

  /** The whole of {@code text} as the server counts it. Pure. */
  public static Lsp.Span whole(Rope text) {
    return new Lsp.Span(new Lsp.Pos(0, 0), Lsp.posInLines(text, text.length()));
  }

  /**
   * The lines of {@code text} whose hints are asked while an editor's top is {@code top}: what it
   * shows ({@link #SCREEN}) and {@link #MARGIN} lines either side, within the text. Pure.
   */
  public static Lines window(int top, Rope text) {
    int count = text.lineCount();
    int at = Math.min(Math.max(0, top), count);
    return new Lines(Math.max(0, at - MARGIN), Math.min(count, at + SCREEN + MARGIN));
  }

  /** {@code lines} of {@code text} as the server counts them. Pure. */
  public static Lsp.Span span(Lines lines, Rope text) {
    var end =
        lines.to() >= text.lineCount()
            ? Lsp.posInLines(text, text.length())
            : new Lsp.Pos(lines.to(), 0);
    return new Lsp.Span(new Lsp.Pos(Math.min(lines.from(), end.line()), 0), end);
  }

  /** {@code answer} placed in {@code text}, its hints asked of every line. Pure. */
  public static Entry placed(Rope text, Answer answer) {
    return placed(text, answer, new Lines(0, text.lineCount()));
  }

  /**
   * {@code answer} placed in {@code text}, a document's text whose lines end with {@code \n} alone,
   * its hints asked of {@code lines}. Hints past the text are dropped, tokens of a type with no
   * scope too; marks are cut to their line and keep their order, none overlapping the one before.
   * Pure.
   */
  public static Entry placed(Rope text, Answer answer, Lines lines) {
    return placed(text, answer, lines, Set.of());
  }

  /** The longest word a keyword list holds that the check looks at ({@code synchronized}). */
  private static final int KEYWORD_LENGTH = 16;

  /**
   * As {@link #placed(Rope, Answer, Lines)}, leaving out a token whose text is one of {@code
   * keywords}: what the highlighter colours as a keyword keeps that colour wherever the server's
   * answer reaches or not ({@code var}, which a server colours as the type it stands for).
   */
  public static Entry placed(Rope text, Answer answer, Lines lines, Set<String> keywords) {
    var hints = new ArrayList<Placed>(answer.hints().size());
    for (var h : answer.hints()) {
      if (h.at().line() < text.lineCount()) {
        hints.add(new Placed(Lsp.indexInLines(text, h.at()), h));
      }
    }
    hints.sort(Comparator.comparingInt(Placed::at));
    var marks = new ArrayList<Mark>(answer.tokens().size());
    int reached = 0;
    for (var t : answer.tokens()) {
      var scope = scope(t.type(), t.modifiers());
      if (scope.isEmpty() || t.line() >= text.lineCount() || t.length() == 0) {
        continue;
      }
      int start = Math.max(reached, Lsp.indexInLines(text, new Lsp.Pos(t.line(), t.character())));
      int end = Math.min(start + t.length(), text.lineEnd(t.line()));
      if (!keywords.isEmpty()
          && end > start
          && keywords.contains(text.subSequence(start, end).toString())) {
        continue;
      }
      if (end > start) {
        marks.add(new Mark(start, end, scope.get()));
        reached = end;
      }
    }
    return new Entry(text, true, Optional.empty(), hints, marks, lines);
  }

  /**
   * The TextMate scope a token of {@code type} with {@code modifiers} is coloured as; empty for
   * what the highlighter colours itself (keywords, comments, strings, numbers, operators) and for a
   * type it does not know. Pure.
   */
  public static Optional<String> scope(String type, List<String> modifiers) {
    boolean constant = modifiers.contains("readonly");
    return Optional.ofNullable(
        switch (type) {
          case "namespace" -> "entity.name.namespace";
          case "type" -> "entity.name.type";
          case "class" -> "entity.name.type.class";
          case "enum" -> "entity.name.type.enum";
          case "interface" -> "entity.name.type.interface";
          case "struct" -> "entity.name.type.struct";
          case "typeParameter" -> "entity.name.type.parameter";
          case "parameter" -> "variable.parameter";
          case "variable" -> constant ? "variable.other.constant" : "variable.other.readwrite";
          case "property" ->
              constant ? "variable.other.constant.property" : "variable.other.property";
          case "enumMember" -> "variable.other.enummember";
          case "event" -> "variable.other.event";
          case "function" -> "entity.name.function";
          case "method" -> "entity.name.function.member";
          case "macro" -> "entity.name.function.preprocessor";
          case "decorator" -> "entity.name.function.decorator";
          case "label" -> "entity.name.label";
          default -> null;
        });
  }
}
