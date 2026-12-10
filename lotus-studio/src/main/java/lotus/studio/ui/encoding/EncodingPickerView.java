package lotus.studio.ui.encoding;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.encoding.EncodingMessage;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.ui.common.Picking;

/**
 * Reopen with Encoding and Save with Encoding drawn over the window while open: a switch between
 * the two, a field that filters the encodings, and the encodings, the file's own marked. Pure view.
 */
public final class EncodingPickerView {

  private EncodingPickerView() {}

  /** How wide the card is. */
  static final float WIDTH = 520;

  /** The layer over the window, while the picker is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    if (s.encoding().isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var p = s.encoding().get();
    boolean save = p.mode() == EncodingPicker.Mode.SAVE;
    var current =
        s.editors().tab(p.file()).orElse(null) instanceof Tab.Doc d ? d.charset() : Encodings.UTF_8;
    var rows = p.rows();
    var mode =
        k.segmented(
            k.segment(
                "Reopen",
                !save,
                (Message) new EncodingMessage.Show(EncodingPicker.Mode.REOPEN),
                Kit.Size.SM),
            k.segment(
                "Save",
                save,
                (Message) new EncodingMessage.Show(EncodingPicker.Mode.SAVE),
                Kit.Size.SM));
    var field =
        Picking.<Message>field(
            k,
            p.typed(),
            save ? "Save with encoding…" : "Reopen with encoding…",
            EncodingMessage.Typed::new,
            Map.of(
                "up", new EncodingMessage.Move(-1),
                "down", new EncodingMessage.Move(1),
                "enter", new EncodingMessage.Confirm(),
                "escape", new EncodingMessage.Close()),
            "encoding-picker-text");
    Node<Message> body =
        rows.isEmpty()
            ? k.muted("No encoding matches")
            : Picking.list(
                k,
                rows.size(),
                p.selected(),
                (i, chosen) -> {
                  var e = rows.get(i);
                  return row(k, e, e.charset().equalsIgnoreCase(current), chosen);
                });
    var card =
        ui.column(ui.row(mode, field.grow(1)).gap(t.space(2)).align(Align.CENTER), body)
            .gap(t.space(2))
            .width(WIDTH)
            .padding(Insets.all(t.space(2)))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip()
            .passThrough(false)
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var placed =
        ui.column(ui.row(card))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(16), 0, 0, 0))
            .passThrough(true);
    var scrim = ui.row().onPress((Message) new EncodingMessage.Close()).role(Role.NONE);
    return Optional.of(
        ui.stack(scrim, placed)
            .access(
                Access.of(Role.DIALOG)
                    .label(save ? "Save with encoding" : "Reopen with encoding")));
  }

  private static Node.Box<Message> row(
      Kit<Message> k, Encodings.Encoding e, boolean current, boolean chosen) {
    var ui = k.ui();
    var t = k.theme();
    var name =
        k.text(e.label(), Type.SM)
            .fontWeight(chosen ? FontWeight.MEDIUM : FontWeight.REGULAR)
            .color(t.foreground())
            .noWrap();
    var detail = k.text(e.charset(), Type.XS).color(t.mutedForeground()).noWrap().grow(1);
    Node<Message> mark =
        current
            ? ui.icon(Icons.CHECK).size(k.metrics(Kit.Size.DEFAULT).icon()).color(t.foreground())
            : ui.spacer();
    return k.item(Kit.Size.DEFAULT, chosen, List.of(name, detail, mark))
        .onPress(new EncodingMessage.Pick(e));
  }
}
