package lotus.pad;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.pad.files.Disk;
import lotus.pad.files.EditorConfig;
import lotus.pad.lsp.Lsp;

/**
 * What a save does before it writes (task 5.11): reads the file's {@code .editorconfig}, has the
 * language server format the text when Settings asks, trims trailing whitespace and ends the text
 * with a line break when Settings or the {@code .editorconfig} ask, and writes it with the line
 * ends the {@code .editorconfig} names. The fixes are made to the document, so the editor shows
 * what was written. Opening a file takes the indent and the line ends its {@code .editorconfig}
 * names.
 */
final class Saves {

  private Saves() {}

  sealed interface Msg extends Pad.Msg permits Configured, Formatted, Opened {}

  /** The {@code .editorconfig} properties for saving document {@code id} as {@code file}. */
  record Configured(int id, Path file, Map<String, String> config) implements Msg {
    Configured {
      config = Map.copyOf(config);
    }
  }

  /**
   * The server's formatting of document {@code id} as it was ({@code before}), to save as {@code
   * file}.
   */
  record Formatted(
      int id, Path file, Rope before, Map<String, String> config, Result<List<Lsp.Edit>> edits)
      implements Msg {
    Formatted {
      config = Map.copyOf(config);
    }
  }

  /** The {@code .editorconfig} properties of a file just opened as document {@code id}. */
  record Opened(int id, Map<String, String> config) implements Msg {
    Opened {
      config = Map.copyOf(config);
    }
  }

  static boolean background(Msg msg) {
    return true;
  }

  /**
   * Saves {@code d} as {@code file}: first its {@code .editorconfig} is read. A read-only {@code
   * file} ({@link Pad#readOnly(Pad.Model, Path)}) is refused.
   */
  static Next<Pad.Model, Pad.Msg> save(Pad.Model m, Pad.Doc d, Path file) {
    if (Pad.readOnly(m, file)) {
      return Pad.refuse(m);
    }
    return Next.of(
        m.notice("Saving…"),
        Cmd.perform(
            () -> EditorConfig.lookup(file),
            r -> new Configured(d.id(), file, r.fold(c -> c, e -> Map.of()))));
  }

  /** Reads the {@code .editorconfig} of a file just opened as {@code id}. */
  static Cmd<Pad.Msg> configure(int id, Path file) {
    return Cmd.perform(
        () -> EditorConfig.lookup(file), r -> new Opened(id, r.fold(c -> c, e -> Map.of())));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Configured(var id, var file, var config) ->
          doc(m, id)
              .map(d -> {
                if (m.prefs().saving().format()
                    && file.equals(d.path().orElse(null))
                    && Code.served(d, env)) {
                  var text = d.text();
                  var indent = EditorConfig.indent(config, d.indent()).orElse(d.indent());
                  var port = env.languages();
                  return Next.<Pad.Model, Pad.Msg>of(
                      m,
                      Cmd.perform(
                          () -> port.format(file, indent.columns(), !indent.tabs()),
                          r -> new Formatted(id, file, text, config, r)));
                }
                return write(m, d, file, config);
              })
              .orElse(Next.of(m.notice("")));
      case Formatted(var id, var file, var before, var config, var edits) ->
          doc(m, id)
              .map(d -> {
                // a server that fails or answers late does not stop the save; its edit applies to
                // the text it saw
                var list = edits.fold(l -> l, e -> List.<Lsp.Edit>of());
                var formatted =
                    d.text().equals(before) && !list.isEmpty()
                        ? d.text(Lsp.apply(before.toString(), Lsp.forDocument(list)))
                        : d;
                return write(m, formatted, file, config);
              })
              .orElse(Next.of(m.notice("")));
      case Opened(var id, var config) ->
          Next.of(
              doc(m, id)
                  .map(d -> {
                    var shaped = EditorConfig.indent(config, d.indent()).map(d::indent).orElse(d);
                    shaped = EditorConfig.eol(config).map(shaped::eol).orElse(shaped);
                    return shaped.equals(d) ? m : replace(m, shaped);
                  })
                  .orElse(m));
    };
  }

  /** Makes the fixes to the document, then writes it. */
  private static Next<Pad.Model, Pad.Msg> write(
      Pad.Model m, Pad.Doc d, Path file, Map<String, String> config) {
    var fixed = SaveFixes.of(m.prefs(), config).apply(d.text().toString());
    var ready = fixed.contentEquals(d.text()) ? d : d.text(fixed);
    ready = enforcedEol(m.prefs()).map(ready::eol).orElse(ready);
    ready = EditorConfig.eol(config).map(ready::eol).orElse(ready);
    ready = EditorConfig.charset(config).map(ready::encoding).orElse(ready);
    return Next.of(replace(m, ready), Pad.write(ready, file));
  }

  /**
   * The line end a new file gets: CRLF when {@code line_ending} prefers or enforces it, else LF.
   */
  static Disk.Eol newEol(Prefs p) {
    return p.options().text("line_ending").endsWith("crlf") ? Disk.Eol.CRLF : Disk.Eol.LF;
  }

  /** The line end every save makes, when {@code line_ending} enforces one. */
  static Optional<Disk.Eol> enforcedEol(Prefs p) {
    return switch (p.options().text("line_ending")) {
      case "enforce_lf" -> Optional.of(Disk.Eol.LF);
      case "enforce_crlf" -> Optional.of(Disk.Eol.CRLF);
      default -> Optional.empty();
    };
  }

  private static Optional<Pad.Doc> doc(Pad.Model m, int id) {
    return m.texts().stream().filter(d -> d.id() == id).findFirst();
  }

  private static Pad.Model replace(Pad.Model m, Pad.Doc d) {
    return m.replaced(d);
  }
}
