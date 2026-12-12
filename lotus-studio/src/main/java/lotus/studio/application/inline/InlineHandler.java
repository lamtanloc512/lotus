package lotus.studio.application.inline;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.agent.AgentHandler;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Mentions;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.inline.InlineAssist;
import lotus.studio.domain.inline.InlineMessage;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;

/**
 * Inline Assist: the lines the shown file's selection touches (or the caret's line) rewritten by
 * the model as the user asks, shown as a diff over the editor to accept or discard. The model is
 * asked once, with no tools ({@link AskRewrite}); an accepted answer goes into the file as one
 * edit, which Undo takes back, and only while the lines are as they were when the model was asked.
 */
@Singleton
public final class InlineHandler implements Handler<InlineMessage> {

  /** What is said when the assist is asked on a file that cannot be changed. */
  public static final String READ_ONLY =
      "This file is read-only, so Inline Assist cannot change it.";

  @Override
  public Class<InlineMessage> owns() {
    return InlineMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(AskRewrite.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, InlineMessage msg) {
    var pending = s.inline();
    return switch (msg) {
      case InlineMessage.Show() -> show(s);
      case InlineMessage.Text(var text) ->
          Next.of(pending.map(p -> s.inline(Optional.of(p.instruction(text)))).orElse(s));
      case InlineMessage.Ask() -> pending.map(p -> ask(s, p)).orElseGet(() -> Next.of(s));
      case InlineMessage.Answered(var text) ->
          pending
              .filter(p -> p.phase() == InlineAssist.Phase.ASKING)
              .map(p -> answered(s, p, text))
              .orElseGet(() -> Next.of(s));
      case InlineMessage.Accept() ->
          pending
              .filter(p -> p.phase() == InlineAssist.Phase.PROPOSED)
              .map(p -> accept(s, p))
              .orElseGet(() -> Next.of(s));
      case InlineMessage.Discard() -> Next.of(s.inline(Optional.empty()));
    };
  }

  /**
   * The assist begun on the shown file's selected lines; a file with no name or read-only is said.
   */
  private static Next<Studio, Message> show(Studio s) {
    if (!(s.editors().current().orElse(null) instanceof Tab.Doc d) || d.untitled()) {
      return Notify.show(
          s, Kit.Tone.INFO, "Save the file first", "Inline Assist works on a file with a name.");
    }
    if (EditorRules.readOnly(d.file(), s.folder().facts())) {
      return Next.of(s.notice(READ_ONLY));
    }
    return Next.of(
        s.inline(
            Optional.of(
                InlineAssist.begin(d.file(), d.text(), d.caret().start(), d.caret().end()))));
  }

  /**
   * The model asked to rewrite the lines; nothing while it is asked already or nothing is written,
   * and the assist closed when its file is no longer open.
   */
  private static Next<Studio, Message> ask(Studio s, InlineAssist p) {
    if (p.instruction().isBlank() || p.phase() == InlineAssist.Phase.ASKING) {
      return Next.of(s);
    }
    if (!(s.editors().tab(p.file()).orElse(null) instanceof Tab.Doc d)) {
      return Next.of(s.inline(Optional.empty()));
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(AgentHandler.NO_FOLDER));
    }
    if (!s.agent().ready()) {
      return Next.of(s.notice(AgentHandler.NO_MODEL));
    }
    var path = path(root.get(), p.file());
    var prompt = InlineAssist.prompt(path, d.text(), p.start(), p.end(), p.instruction());
    return Next.of(
        s.inline(Optional.of(p.phase(InlineAssist.Phase.ASKING, ""))),
        Requests.ask(new AskRewrite(root.get(), prompt), InlineMessage.Answered::new));
  }

  private static String path(Path root, Path file) {
    return file.startsWith(root) ? Mentions.relative(root, file) : file.toString();
  }

  /** The model's lines shown to accept; a failure said, and the words kept to ask again. */
  private static Next<Studio, Message> answered(Studio s, InlineAssist p, Result<String> text) {
    return text.fold(
        answer ->
            Next.of(
                s.inline(
                    Optional.of(
                        p.phase(
                            InlineAssist.Phase.PROPOSED,
                            InlineAssist.clean(answer, p.original()))))),
        why ->
            Notify.show(
                s.inline(Optional.of(p.phase(InlineAssist.Phase.TYPING, ""))),
                Kit.Tone.ERROR,
                "The model did not answer",
                why));
  }

  /** The model's lines put in, as one edit; not when the lines changed meanwhile. */
  private static Next<Studio, Message> accept(Studio s, InlineAssist p) {
    var closed = s.inline(Optional.empty());
    if (!(s.editors().tab(p.file()).orElse(null) instanceof Tab.Doc d) || !p.fits(d.text())) {
      return Notify.show(
          closed,
          Kit.Tone.WARNING,
          "Not applied",
          "The lines changed while the model was answering.");
    }
    var text = d.text();
    var edit =
        new Lsp.Edit(new Lsp.Span(Lsp.pos(text, p.start()), Lsp.pos(text, p.end())), p.proposal());
    var applied =
        CodeRules.apply(
            closed, new Lsp.WorkspaceEdit(Map.of(p.file(), List.of(edit)), List.of(), Map.of()));
    return Next.of(applied.studio());
  }
}
