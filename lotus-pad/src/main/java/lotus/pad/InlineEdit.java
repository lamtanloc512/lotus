package lotus.pad;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Diff;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.Lsp;
import lotus.pad.text.Chars;

/**
 * Inline assist (⌘K, Ctrl+K): the selected lines (or the caret's) rewritten by the model as the
 * user asks, shown as a diff above the editor to accept or discard. The model is asked once,
 * without tools ({@link AgentPort#summarize}); an accepted answer goes into the document as one
 * edit, which ⌘Z takes back. The update is pure; the asking is a command.
 */
final class InlineEdit {

  private InlineEdit() {}

  /** Where the assist is. */
  enum Phase {
    /** The user writes what to do. */
    TYPING,
    /** The model is asked. */
    ASKING,
    /** The model's text is shown, to accept or discard. */
    PROPOSED
  }

  /**
   * The assist under way.
   *
   * @param file the document's file
   * @param start where the rewritten text starts in the document
   * @param end where it ends
   * @param original the text there when the assist began
   * @param instruction what the user asked
   * @param phase where the assist is
   * @param proposal the model's text, once it answered
   */
  record Pending(
      Path file,
      int start,
      int end,
      String original,
      String instruction,
      Phase phase,
      String proposal) {
    Pending {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(original, "original");
      Objects.requireNonNull(instruction, "instruction");
      Objects.requireNonNull(phase, "phase");
      Objects.requireNonNull(proposal, "proposal");
    }

    Pending instruction(String text) {
      return new Pending(file, start, end, original, text, phase, proposal);
    }

    Pending phase(Phase p, String text) {
      return new Pending(file, start, end, original, instruction, p, text);
    }
  }

  /** Messages of the assist. */
  sealed interface Msg extends Pad.Msg permits Show, Text, Ask, Answered, Accept, Discard {}

  /** Start the assist on the selection (⌃↩, Ctrl+Enter). */
  record Show() implements Msg {}

  /** What the user asks changed. */
  record Text(String text) implements Msg {}

  /** Ask the model. */
  record Ask() implements Msg {}

  /** The model's answer, or why there is none. */
  record Answered(Result<String> text) implements Msg {}

  /** Put the model's text in the document. */
  record Accept() implements Msg {}

  /**
   * Close the assist, changing nothing; while the setup ({@link Connect}) covers it, which only
   * Escape reaches, close the setup instead and keep the assist.
   */
  record Discard() implements Msg {}

  /**
   * The lines a selection from {@code start} to {@code end} touches in {@code text}: from the start
   * of the first to the end of the last (its line break included); the caret's line when nothing is
   * selected. Pure.
   */
  static int[] lines(CharSequence text, int start, int end) {
    int a = Math.max(0, Math.min(start, end));
    int b = Math.min(text.length(), Math.max(start, end));
    if (b > a && text.charAt(b - 1) == '\n') {
      b--; // a selection that ends at a line's start does not take that line
    }
    int from = Chars.lastIndexOf(text, '\n', a - 1) + 1;
    int nl = Chars.indexOf(text, '\n', b);
    int to = nl < 0 ? text.length() : nl + 1;
    return new int[] {from, to};
  }

  /** What the model is asked: the file around the lines, the lines, and the user's words. Pure. */
  static String prompt(String path, String text, int start, int end, String instruction) {
    var before = text.substring(Math.max(0, start - 3000), start);
    var after = text.substring(end, Math.min(text.length(), end + 1500));
    return """
    Rewrite the selected lines of %s as the user asks. Answer with the new lines only, exactly as they \
    should stand in the file (same indentation style), with no explanation and no code fences.

    The user asks: %s

    The file before the selection:
    <before>
    %s</before>

    The selected lines:
    <selection>
    %s</selection>

    The file after the selection:
    <after>
    %s</after>
    """
        .formatted(path, instruction.strip(), before, text.substring(start, end), after);
  }

  /**
   * The model's answer as the lines to put in: without a code fence around it, ending in a line
   * break when the lines it replaces did. Pure.
   */
  static String clean(String answer, String original) {
    var t = answer;
    var fenced = t.strip();
    if (fenced.startsWith("```")) {
      int nl = fenced.indexOf('\n');
      t = nl < 0 ? "" : fenced.substring(nl + 1);
      int close = t.lastIndexOf("```");
      if (close >= 0) {
        t = t.substring(0, close);
      }
    }
    t =
        t.replaceFirst("^([ \\t]*\\n)+", "")
            .stripTrailing(); // blank lines around it, not the indentation
    return original.endsWith("\n") ? t + "\n" : t;
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var code = m.code();
    var pending = code.inline();
    return switch (msg) {
      case Show() when Pad.readOnly(m) -> Pad.refuse(m);
      case Show() -> {
        var d = m.doc();
        if (d.isEmpty() || d.get().path().isEmpty()) {
          yield Toasts.show(
              m,
              Kit.Tone.INFO,
              "Save the file first",
              "Inline assist works on a file with a name.");
        }
        var doc = d.get();
        var range = lines(doc.text(), doc.caret().start(), doc.caret().end());
        var p =
            new Pending(
                doc.path().get(),
                range[0],
                range[1],
                Chars.substring(doc.text(), range[0], range[1]),
                "",
                Phase.TYPING,
                "");
        yield Next.of(m.code(code.inline(Optional.of(p))));
      }
      case Text(var text) ->
          Next.of(
              pending.map(p -> m.code(code.inline(Optional.of(p.instruction(text))))).orElse(m));
      case Ask() -> {
        if (pending.isEmpty()
            || pending.get().instruction().isBlank()
            || pending.get().phase() == Phase.ASKING) {
          yield Next.of(m);
        }
        var p = pending.get();
        var d = m.doc().filter(x -> x.path().equals(Optional.of(p.file())));
        if (d.isEmpty()) {
          yield Next.of(m.code(code.inline(Optional.empty())));
        }
        if (!m.harness().ready()) {
          yield Connect.ask(m, msg);
        }
        var rel =
            p.file().startsWith(m.root())
                ? m.root().relativize(p.file()).toString()
                : p.file().toString();
        var prompt = prompt(rel, d.get().text().toString(), p.start(), p.end(), p.instruction());
        var port = env.agent();
        var root = m.root();
        yield Next.of(
            m.code(code.inline(Optional.of(p.phase(Phase.ASKING, "")))),
            Cmd.perform(() -> port.summarize(root, prompt), Answered::new));
      }
      case Answered(var text) -> {
        if (pending.isEmpty() || pending.get().phase() != Phase.ASKING) {
          yield Next.of(m);
        }
        var p = pending.get();
        if (text instanceof Result.Err<String>(var e)) {
          yield Toasts.show(
              m.code(code.inline(Optional.of(p.phase(Phase.TYPING, "")))),
              Kit.Tone.ERROR,
              "The model did not answer",
              e);
        }
        var proposal = clean(text.fold(x -> x, e -> ""), p.original());
        yield Next.of(m.code(code.inline(Optional.of(p.phase(Phase.PROPOSED, proposal)))));
      }
      case Accept() -> {
        if (pending.isEmpty() || pending.get().phase() != Phase.PROPOSED) {
          yield Next.of(m);
        }
        var p = pending.get();
        var closed = m.code(code.inline(Optional.empty()));
        var d = m.texts().stream().filter(x -> x.path().equals(Optional.of(p.file()))).findFirst();
        if (d.isEmpty()
            || d.get().text().length() < p.end()
            || !Chars.substring(d.get().text(), p.start(), p.end()).equals(p.original())) {
          yield Toasts.show(
              closed,
              Kit.Tone.WARNING,
              "Not applied",
              "The lines changed while the model was answering.");
        }
        var text = d.get().text();
        var edit =
            new Lsp.Edit(
                new Lsp.Span(Lsp.pos(text, p.start()), Lsp.pos(text, p.end())), p.proposal());
        yield Code.applyEdit(
            closed,
            "Inline edit",
            Map.of(p.file(), text.toString()),
            new Lsp.WorkspaceEdit(Map.of(p.file(), List.of(edit)), List.of(), Map.of()),
            Optional.empty(),
            env);
      }
      case Discard() when Connect.asking(m) -> Next.of(Connect.closed(m));
      case Discard() -> Next.of(m.code(code.inline(Optional.empty())));
    };
  }

  /** The bar above the editor while the assist is under way, if it is. */
  static Optional<Node<Pad.Msg>> view(Pad.Model m, Kit<Pad.Msg> k) {
    var pending = m.code().inline();
    if (pending.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var p = pending.get();
    Node<Pad.Msg> body =
        switch (p.phase()) {
          case TYPING ->
              ui.row(
                      k.input(
                              p.instruction(),
                              "Ask for a change to these lines…",
                              Text::new,
                              true,
                              Kit.Size.SM)
                          .grow(1),
                      k.button("Ask", new Ask(), Kit.Variant.PRIMARY, Kit.Size.SM),
                      k.button("Cancel", new Discard(), Kit.Variant.GHOST, Kit.Size.SM))
                  .gap(t.space(2))
                  .align(Align.CENTER)
                  .onKey("enter", new Ask())
                  .onKey("escape", new Discard());
          case ASKING ->
              ui.row(
                      k.dot(8, t.info()),
                      k.text("Asking the model: " + p.instruction(), Type.SM)
                          .color(t.mutedForeground())
                          .maxLines(1)
                          .grow(1),
                      k.button("Cancel", new Discard(), Kit.Variant.GHOST, Kit.Size.SM))
                  .gap(t.space(2))
                  .align(Align.CENTER);
          case PROPOSED ->
              ui.column(
                      ui.row(
                              k.text(p.instruction(), Type.SM)
                                  .color(t.foreground())
                                  .maxLines(1)
                                  .grow(1),
                              k.button("Accept", new Accept(), Kit.Variant.PRIMARY, Kit.Size.SM),
                              k.button("Discard", new Discard(), Kit.Variant.GHOST, Kit.Size.SM))
                          .gap(t.space(2))
                          .align(Align.CENTER),
                      ui.column(
                              HarnessView.diffPreview(
                                  Diff.lines(p.original(), p.proposal()), k, 18))
                          .grow(1))
                  .gap(t.space(2))
                  .onKey("mod-enter", new Accept())
                  .onKey("escape", new Discard());
        };
    return Optional.of(ui.column(body).padding(Insets.symmetric(t.space(2), t.space(3))));
  }
}
