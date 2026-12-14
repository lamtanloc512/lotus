package lotus.studio.domain.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.encoding.EncodingMessage;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.domain.goline.GoLineMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.picture.PictureRules;

/**
 * What the status bar says, worked out from the state; the view only draws it. On the left the
 * notice; on the right what the tab shown says of itself: for a text file the selection, the caret,
 * the language, the encoding when it is not UTF-8 (a press opens Reopen with Encoding, or Save with
 * Encoding when it has unsaved edits), the line breaks when they are not LF, and the indent; for a
 * picture its pixels, format and size. Pure functions, each a few fields of the state read,
 * whatever the length of the file.
 */
public final class Status {

  private Status() {}

  /**
   * One thing the bar says. Value type.
   *
   * @param key what it is, which keeps its place in the bar
   * @param text what it says
   * @param press what a press sends, if it is a button
   */
  public record Fact(
      String key, String text, Optional<Message> press, Optional<ContextMenu.Target> menu) {
    public Fact {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(press, "press");
      Objects.requireNonNull(menu, "menu");
    }

    /** A fact a press sends {@code press} from. */
    public Fact(String key, String text, Optional<Message> press) {
      this(key, text, press, Optional.empty());
    }

    static Fact of(String key, String text) {
      return new Fact(key, text, Optional.empty());
    }

    /** A fact a press opens the menu about {@code target} from. */
    static Fact menu(String key, String text, ContextMenu.Target target) {
      return new Fact(key, text, Optional.empty(), Optional.of(target));
    }
  }

  /** What the tab shown says of itself, left to right; nothing when no tab is shown. */
  public static List<Fact> facts(Studio s) {
    var out = new ArrayList<Fact>();
    switch (s.editors().current().orElse(null)) {
      case null -> {}
      case Tab.Doc d -> {
        var o = s.inUse().options();
        boolean position = o.bool("status_bar.cursor_position_button");
        var selected = position ? selection(d, o.text("line_indicator_format")) : "";
        if (!selected.isEmpty()) {
          out.add(Fact.of("selection", selected));
        }
        if (position) {
          out.add(new Fact("caret", caret(d), Optional.of(new GoLineMessage.Show())));
        }
        if (o.bool("status_bar.active_language_button")) {
          out.add(Fact.of("language", d.language().name()));
        }
        if (encoding(o.text("status_bar.active_encoding_button"), d.charset())) {
          out.add(
              new Fact(
                  "encoding",
                  Encodings.shortLabel(d.charset()),
                  Optional.of(
                      new EncodingMessage.Show(
                          d.dirty() ? EncodingPicker.Mode.SAVE : EncodingPicker.Mode.REOPEN))));
        }
        if (!d.eol().equals("\n") || o.bool("status_bar.line_endings_button")) {
          out.add(Fact.of("ends", ends(d.eol())));
        }
        out.add(Fact.menu("indent", d.indent().label(), new ContextMenu.IndentPick(d.file())));
      }
      case Tab.Picture p -> {
        var image = p.image();
        out.add(Fact.of("pixels", image.width() + " × " + image.height() + " pixels"));
        out.add(Fact.of("format", image.format().label()));
        out.add(Fact.of("size", PictureRules.size(p.size())));
      }
      case Tab.Other o -> {}
      case Tab.Results r -> {}
      case Tab.Term term -> {}
    }
    return List.copyOf(out);
  }

  /** The caret as {@code line:column}, from 1. */
  public static String caret(Tab.Doc d) {
    return d.caret().line() + ":" + d.caret().column();
  }

  /**
   * {@link #selection(Tab.Doc)}, or as {@code line_indicator_format} {@code short} says: "3, 120"
   * and "120".
   */
  public static String selection(Tab.Doc d, String format) {
    var full = selection(d);
    if (full.isEmpty() || !format.equals("short")) {
      return full;
    }
    return full.replace(" lines", "").replace(" chars", "").replace(" char", "");
  }

  /**
   * "3 lines, 120 chars" for a selection over lines, "120 chars" within one, {@code ""} for a bare
   * caret. A selection that ends at a line's start does not count that line.
   */
  public static String selection(Tab.Doc d) {
    var c = d.caret();
    if (c.selected() == 0) {
      return "";
    }
    var text = d.text();
    int start = Math.clamp(c.start(), 0, text.length());
    int end = Math.clamp(c.end(), start, text.length());
    int last = end > start && text.charAt(end - 1) == '\n' ? end - 1 : end;
    int lines = text.lineOf(last) - text.lineOf(start) + 1;
    var chars = c.selected() + (c.selected() == 1 ? " char" : " chars");
    return lines > 1 ? lines + " lines, " + chars : chars;
  }

  /**
   * Whether the bar names {@code charset}, as {@code status_bar.active_encoding_button} ({@code
   * how}) says: always, never, or when it is not UTF-8.
   */
  static boolean encoding(String how, String charset) {
    return switch (how) {
      case "always" -> true;
      case "never" -> false;
      default -> !charset.equalsIgnoreCase("UTF-8");
    };
  }

  /** How the bar names a line break: {@code LF}, {@code CRLF} or {@code CR}. */
  public static String ends(String eol) {
    return switch (eol) {
      case "\r\n" -> "CRLF";
      case "\r" -> "CR";
      default -> "LF";
    };
  }
}
