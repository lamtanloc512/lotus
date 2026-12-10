package lotus.studio.application.encoding;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.editor.ReadFile;
import lotus.studio.application.editor.WriteFile;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.encoding.EncodingMessage;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.encoding.EncodingRules;
import lotus.studio.domain.encoding.Encodings;

/**
 * Reopen with Encoding and Save with Encoding: the picker's messages ({@link EncodingRules}), and
 * the I/O a pick asks: the file read again in the encoding, or written in it. A file with unsaved
 * edits is not read again, so no edit is lost; a text the encoding cannot hold is not written, and
 * the notice says which character.
 */
@Singleton
public final class EncodingHandler implements Handler<EncodingMessage> {

  @Override
  public Class<EncodingMessage> owns() {
    return EncodingMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadFile.class, WriteFile.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, EncodingMessage msg) {
    return switch (msg) {
      case EncodingMessage.Show(var mode) -> Next.of(EncodingRules.open(s, mode));
      case EncodingMessage.Typed(var text) -> Next.of(EncodingRules.typed(s, text));
      case EncodingMessage.Move(var delta) -> Next.of(EncodingRules.move(s, delta));
      case EncodingMessage.Pick(var encoding) -> pick(s, encoding);
      case EncodingMessage.Confirm() ->
          EncodingRules.chosen(s)
              .map(e -> pick(s, e))
              .orElseGet(() -> Next.of(s.encoding(Optional.empty())));
      case EncodingMessage.Close() -> Next.of(s.encoding(Optional.empty()));
      case EncodingMessage.Reopened(var file, var charset, var read) ->
          Next.of(
              read.fold(
                  contents ->
                      contents instanceof Contents.Text(var text, var eol, var c)
                          ? s.editors(
                                  EditorRules.doc(s.editors(), file, d -> d.reread(text, eol, c)))
                              .notice("Reopened in " + Encodings.shortLabel(c))
                          : s.notice(
                              "The file does not read as "
                                  + Encodings.shortLabel(charset)
                                  + " text; it is left as it was."),
                  err -> s.notice("Could not reopen " + file.getFileName() + ": " + err)));
      case EncodingMessage.Saved(var file, var charset, var written) ->
          Next.of(
              written.fold(
                  text ->
                      s.editors(
                              EditorRules.doc(
                                  s.editors(),
                                  file,
                                  d -> d.charset(charset).saved(text).onDisk(OnDisk.SAME)))
                          .notice("Saved in " + Encodings.shortLabel(charset)),
                  err -> s.notice("Could not save " + file.getFileName() + ": " + err)));
    };
  }

  private static Next<Studio, Message> pick(Studio s, Encodings.Encoding encoding) {
    var closed = s.encoding(Optional.empty());
    var picker = s.encoding();
    var tab = picker.flatMap(p -> s.editors().tab(p.file()));
    if (picker.isEmpty() || !(tab.orElse(null) instanceof Tab.Doc d)) {
      return Next.of(closed);
    }
    var file = d.file();
    var charset = encoding.charset();
    if (d.untitled()) {
      return Next.of(closed.editors(EditorRules.doc(s.editors(), file, x -> x.charset(charset))));
    }
    if (picker.get().mode() == EncodingPicker.Mode.SAVE) {
      return Next.of(
          closed,
          Requests.ask(
              new WriteFile(file, d.text(), d.eol(), charset),
              r -> new EncodingMessage.Saved(file, charset, r)));
    }
    if (d.dirty()) {
      return Next.of(
          closed.notice(
              "Save or undo the edits before reading the file again in another encoding."));
    }
    return Next.of(
        closed,
        Requests.ask(
            new ReadFile(file, Optional.of(charset)),
            r -> new EncodingMessage.Reopened(file, charset, r)));
  }
}
