package lotus.studio.application.git;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lotus.api.Next;
import lotus.api.Rope;
import lotus.git.Gutter;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.Base;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.HunkMessage;
import lotus.studio.domain.git.Hunks;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;

/**
 * Changes shown where they are: a press on a gutter bar, or Show or Hide Change at Caret, opens the
 * change inline with its removed lines above it; Expand and Collapse All open and close every
 * change of the file shown. Restoring a change asks first, then puts its base lines back in the
 * text, an edit like any other; staging applies a patch of that change alone to the index ({@link
 * Hunks#stagePatch}), or stages a file new to git whole, then reads the status again.
 */
@Singleton
public final class HunksHandler implements Handler<HunkMessage> {

  @Override
  public Class<HunkMessage> owns() {
    return HunkMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(WriteGit.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, HunkMessage msg) {
    return switch (msg) {
      case HunkMessage.Toggle(var file, var base) -> {
        var keys = new TreeSet<>(s.git().open(file));
        if (!keys.remove(base)) {
          keys.add(base);
        }
        yield Next.of(withOpen(s, file, keys));
      }
      case HunkMessage.ToggleAtCaret() ->
          Hunks.atCaret(s)
              .map(h -> update(s, new HunkMessage.Toggle(h.file(), h.mark().baseFrom())))
              .orElseGet(() -> Next.of(s.notice("No change at the caret")));
      case HunkMessage.ExpandAll() ->
          Hunks.shown(s)
              .map(d -> {
                var keys = new TreeSet<Integer>();
                GitRules.marks(s.git(), d).forEach(k -> keys.add(k.baseFrom()));
                return Next.<Studio, Message>of(withOpen(s, d.file(), keys));
              })
              .orElseGet(() -> Next.of(s));
      case HunkMessage.CollapseAll() ->
          Hunks.shown(s)
              .map(d -> Next.<Studio, Message>of(withOpen(s, d.file(), Set.of())))
              .orElseGet(() -> Next.of(s));
      case HunkMessage.Restore(var file, var base) -> ask(s, file, base);
      case HunkMessage.RestoreAtCaret() ->
          Hunks.atCaret(s)
              .map(h -> ask(s, h.file(), h.mark().baseFrom()))
              .orElseGet(() -> Next.of(s.notice("No change at the caret")));
      case HunkMessage.Restored(var file, var base) -> restore(s, file, base);
      case HunkMessage.Stage(var file, var base) -> stage(s, file, base);
      case HunkMessage.StageAtCaret() ->
          Hunks.atCaret(s)
              .map(h -> stage(s, h.file(), h.mark().baseFrom()))
              .orElseGet(() -> Next.of(s.notice("No change at the caret")));
      case HunkMessage.Staged(var file, var lines, var result) -> {
        var reread = StatusReads.also(Next.of(s), true);
        yield Next.of(
            result.fold(
                ok -> reread.state().notice("Staged " + lines + " of " + file.getFileName()),
                why -> reread.state().notice("Could not stage the change: " + why)),
            reread.cmd());
      }
      case HunkMessage.Step(var file, var base, var next) -> step(s, file, base, next);
    };
  }

  private static Studio withOpen(Studio s, Path file, Set<Integer> keys) {
    var g = s.git();
    var open = new HashMap<>(g.open());
    if (keys.isEmpty()) {
      open.remove(file);
    } else {
      open.put(file, Set.copyOf(keys));
    }
    return s.git(g.open(open));
  }

  private static Optional<Tab.Doc> doc(Studio s, Path file) {
    return s.editors().tab(file).filter(Tab.Doc.class::isInstance).map(Tab.Doc.class::cast);
  }

  private static Optional<Gutter.Mark> mark(Studio s, Tab.Doc d, int base) {
    return GitRules.marks(s.git(), d).stream().filter(k -> k.baseFrom() == base).findFirst();
  }

  private static Set<Integer> without(Set<Integer> keys, int key) {
    var out = new TreeSet<>(keys);
    out.remove(key);
    return out;
  }

  private static Next<Studio, Message> ask(Studio s, Path file, int base) {
    var d = doc(s, file);
    if (d.isEmpty()) {
      return Next.of(s);
    }
    if (!(s.git().files().get(file) instanceof Base.Based)) {
      return Next.of(s.notice("Only a change to a file git knows can be restored"));
    }
    return mark(s, d.get(), base)
        .map(m ->
            Next.<Studio, Message>of(
                s,
                Requests.send(
                    new PanelMessage.Ask(
                        new Panel.Alert(
                            "Restore " + Hunks.lines(m) + "?",
                            "The text goes back to what HEAD holds there. Undo brings the change"
                                + " back.",
                            "Restore",
                            new HunkMessage.Restored(file, base))))))
        .orElseGet(() -> Next.of(s));
  }

  private static Next<Studio, Message> restore(Studio s, Path file, int base) {
    var d = doc(s, file);
    if (d.isEmpty() || !(s.git().files().get(file) instanceof Base.Based based)) {
      return Next.of(s);
    }
    var found = mark(s, d.get(), base);
    if (found.isEmpty()) {
      return Next.of(s);
    }
    var text = Rope.of(Hunks.restored(d.get().text(), based.base(), found.get()));
    var edited = s.editors(EditorRules.edited(s.editors(), file, text));
    return Next.of(
        withOpen(edited, file, without(s.git().open(file), base))
            .notice("Restored " + Hunks.lines(found.get())));
  }

  private static Next<Studio, Message> stage(Studio s, Path file, int base) {
    var d = doc(s, file);
    var repo = s.git().repo();
    var rel = repo.flatMap(r -> r.relative(file));
    if (d.isEmpty() || rel.isEmpty()) {
      return Next.of(s.notice("Not in a git repository"));
    }
    var found = mark(s, d.get(), base);
    if (found.isEmpty()) {
      return Next.of(s);
    }
    var top = repo.get().top();
    var path = rel.get();
    var what = Hunks.lines(found.get());
    var closed = withOpen(s, file, without(s.git().open(file), base));
    if (s.git().files().get(file) instanceof Base.Based b) {
      var patch = Hunks.stagePatch(b.base().toString(), d.get().text().toString(), found.get());
      return Next.of(
          closed,
          Requests.ask(
              new WriteGit.Apply(top, path, patch, false),
              r -> new HunkMessage.Staged(file, what, r)));
    }
    return Next.of(
        closed,
        Requests.ask(
            new WriteGit.Stage(top, List.of(path)),
            r -> new HunkMessage.Staged(file, "the new file", r)));
  }

  private static Next<Studio, Message> step(Studio s, Path file, int base, boolean next) {
    var d = doc(s, file);
    if (d.isEmpty()) {
      return Next.of(s);
    }
    var marks = GitRules.marks(s.git(), d.get());
    int i = 0;
    while (i < marks.size() && marks.get(i).baseFrom() != base) {
      i++;
    }
    if (marks.isEmpty() || i == marks.size()) {
      return Next.of(s);
    }
    var target = marks.get(Math.floorMod(i + (next ? 1 : -1), marks.size()));
    var keys = new TreeSet<>(s.git().open(file));
    keys.add(target.baseFrom());
    int line = Math.min(target.from(), Math.max(0, d.get().text().lineCount() - 1));
    var pos = new Lsp.Pos(line, 0);
    return Next.of(
        withOpen(s, file, keys),
        Requests.send(new LspMessage.GoTo(new Lsp.Location(file, new Lsp.Span(pos, pos)))));
  }
}
