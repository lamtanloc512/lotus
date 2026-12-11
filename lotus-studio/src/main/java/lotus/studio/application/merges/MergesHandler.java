package lotus.studio.application.merges;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.git.Conflicts;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.git.Hunks;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.merges.Merges;
import lotus.studio.domain.merges.MergesMessage;
import lotus.studio.domain.search.FindRules;

/**
 * Merge conflicts in the editor (ADR 0117): accepting the current change, the incoming one or both
 * replaces the region in the document as one edit, so one undo brings it back, and says so; a
 * read-only document refuses. Compare opens the two sides in a dialog; Go to Next and Previous
 * Conflict go to the region after or before the caret, going round.
 */
@Singleton
public final class MergesHandler implements Handler<MergesMessage> {

  @Override
  public Class<MergesMessage> owns() {
    return MergesMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, MergesMessage msg) {
    return switch (msg) {
      case MergesMessage.Accept(var file, var line, var how) -> accept(s, file, line, how);
      case MergesMessage.AcceptAtCaret(var how) ->
          FindRules.doc(s)
              .flatMap(d ->
                  Merges.atCaret(d).map(r -> accept(s, d.file(), r.whole().from(), how)))
              .orElseGet(() -> Next.of(s.notice("No conflict at the caret")));
      case MergesMessage.Compare(var file, var line) -> compare(s, file, line);
      case MergesMessage.CloseCompare() -> Next.of(s.git(s.git().conflict(Optional.empty())));
      case MergesMessage.Go(var next) -> go(s, next);
    };
  }

  private static Optional<Tab.Doc> doc(Studio s, Path file) {
    return s.editors().tab(file).filter(Tab.Doc.class::isInstance).map(Tab.Doc.class::cast);
  }

  private static Next<Studio, Message> accept(
      Studio s, Path file, int line, Conflicts.Choice how) {
    var found = doc(s, file);
    if (found.isEmpty()) {
      return Next.of(s);
    }
    var d = found.get();
    if (Merges.readOnly(s, d)) {
      return Notify.show(
          s,
          Kit.Tone.INFO,
          d.name() + " is read-only",
          "It is a library's source. Save As keeps a copy you can edit.");
    }
    var region = Merges.starting(Merges.of(d), line);
    if (region.isEmpty()) {
      return Next.of(s);
    }
    var resolved = Merges.accepted(d.text(), region.get(), how);
    return Next.of(
        s.editors(EditorRules.edited(s.editors(), file, resolved)).notice(Merges.accepted(how)));
  }

  private static Next<Studio, Message> compare(Studio s, Path file, int line) {
    var found = doc(s, file);
    if (found.isEmpty()) {
      return Next.of(s);
    }
    var d = found.get();
    var region = Merges.starting(Merges.of(d), line);
    if (region.isEmpty()) {
      return Next.of(s);
    }
    var view = Merges.compared(s.folder().root(), d, region.get());
    var g = s.git();
    return Next.of(s.git(g.diff(Optional.empty()).conflict(Optional.of(view))));
  }

  private static Next<Studio, Message> go(Studio s, boolean next) {
    var found = Hunks.shown(s);
    if (found.isEmpty()) {
      return Next.of(s);
    }
    var d = found.get();
    var to = Merges.hop(d, next);
    if (to.isEmpty()) {
      return Next.of(s.notice("No conflicts in this file"));
    }
    return Next.of(
        s,
        Requests.send(
            new LspMessage.GoTo(new Lsp.Location(d.file(), new Lsp.Span(to.get(), to.get())))));
  }
}
