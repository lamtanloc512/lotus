package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lotus.studio.domain.editor.Tab;

/**
 * The language servers' pure rules: what to tell them when the open documents change, and how what
 * they report changes the state.
 *
 * <p>Laws ({@code LspRulesLawsTest}): the same tabs tell nothing; each update has the next number;
 * the files told open, folded over the updates from no tabs, are the text tabs open.
 */
public final class LspRules {

  private LspRules() {}

  /**
   * What to tell the servers, and the last number used.
   *
   * @param updates the updates, in the order they are to be sent
   * @param seq the number of the last one, or the one given when there are none
   */
  public record Sync(List<DocSync> updates, long seq) {
    public Sync {
      updates = List.copyOf(updates);
    }
  }

  /**
   * The updates that take the servers from the text tabs {@code before} to those {@code after}:
   * each file opened is opened with its text, each changed text sent, each save said, each file
   * closed closed; numbered from {@code seq + 1}. A text is compared by instance: an edit makes a
   * new one, and an unchanged tab keeps its own.
   */
  public static Sync sync(List<Tab> before, List<Tab> after, long seq) {
    if (before == after) {
      return new Sync(List.of(), seq);
    }
    var was = docs(before);
    var now = docs(after);
    var out = new ArrayList<DocSync>();
    long n = seq;
    for (var e : now.entrySet()) {
      var file = e.getKey();
      var d = e.getValue();
      var old = was.get(file);
      if (old == null) {
        out.add(new DocSync.Open(file, d.text(), ++n));
        continue;
      }
      if (old.text() != d.text() && !old.text().equals(d.text())) {
        out.add(new DocSync.Change(file, d.text(), ++n));
      }
      if (old.saved() != d.saved() && !d.dirty()) {
        out.add(new DocSync.Save(file, ++n));
      }
    }
    for (var file : was.keySet()) {
      if (!now.containsKey(file)) {
        out.add(new DocSync.Close(file, ++n));
      }
    }
    return new Sync(out, n);
  }

  /** Every text tab of {@code tabs} opened, numbered from {@code seq + 1}: after a restart. */
  public static Sync reopen(List<Tab> tabs, long seq) {
    return sync(List.of(), tabs, seq);
  }

  private static Map<Path, Tab.Doc> docs(List<Tab> tabs) {
    var out = new LinkedHashMap<Path, Tab.Doc>();
    for (var t : tabs) {
      if (t instanceof Tab.Doc d && !d.untitled()) {
        out.put(d.file(), d);
      }
    }
    return out;
  }

  /** {@code s} after the server's report {@code e}. */
  public static LspState event(LspState s, Lsp.Event e) {
    return switch (e) {
      case Lsp.Diagnostics(var file, var found) -> {
        var problems = new HashMap<>(s.problems());
        if (found.isEmpty()) {
          problems.remove(file);
        } else {
          problems.put(file, found);
        }
        yield s.problems(problems);
      }
      case Lsp.Status(var language, var text) -> {
        var status = new HashMap<>(s.status());
        status.put(language, text);
        yield s.status(status);
      }
      case Lsp.Notice n -> s;
      case Lsp.Untrusted u -> s;
      case Lsp.ApplyEdit a -> s;
      case Lsp.Refresh r -> s.decorations(s.decorations().stale());
    };
  }

  /**
   * {@code s} told that no server serves {@code missing}'s languages: each one not told before is
   * noted in the servers' states as missing, with how to install one, and remembered as told.
   */
  public static LspState missing(LspState s, List<MissingServer> missing) {
    var told = new HashSet<>(s.told());
    var status = new HashMap<>(s.status());
    for (var m : missing) {
      if (told.add(m.language())) {
        status.putIfAbsent(
            m.language(),
            Lsp.Status.missing(m.language(), m.install().orElse("install " + m.server())).text());
      }
    }
    return told.size() == s.told().size() ? s : s.told(told).status(status);
  }

  /**
   * The languages {@code s} waits on a server for: said missing, or being installed. A command that
   * ends well looks for their servers again ({@link LspMessage.Recheck}).
   */
  public static Set<String> waiting(LspState s) {
    var out = new HashSet<String>();
    s.status()
        .forEach((language, text) -> {
          if (Lsp.Status.stateOf(text) == Lsp.ServerState.MISSING
              || text.startsWith("Installing ")) {
            out.add(language);
          }
        });
    return Set.copyOf(out);
  }

  /** {@code s} no longer waiting on {@code languages}: neither said missing nor told. */
  public static LspState unwait(LspState s, Set<String> languages) {
    if (languages.isEmpty()) {
      return s;
    }
    var status = new HashMap<>(s.status());
    status.keySet().removeAll(languages);
    var told = new HashSet<>(s.told());
    told.removeAll(languages);
    return s.status(status).told(told);
  }

  /** Problems counted by how serious they are. */
  public record Counts(int errors, int warnings) {
    /** Whether there is any. */
    public boolean any() {
      return errors > 0 || warnings > 0;
    }
  }

  /** Errors and warnings in {@code list}. */
  public static Counts count(List<Lsp.Diagnostic> list) {
    int errors = 0;
    int warnings = 0;
    for (var p : list) {
      if (p.severity() == Lsp.Severity.ERROR) {
        errors++;
      } else if (p.severity() == Lsp.Severity.WARNING) {
        warnings++;
      }
    }
    return new Counts(errors, warnings);
  }
}
