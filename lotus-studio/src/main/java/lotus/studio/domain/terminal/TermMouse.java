package lotus.studio.domain.terminal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Cells;
import lotus.api.Modifier;
import lotus.api.Platform;
import lotus.core.vt.Mode;
import lotus.core.vt.TermCells;
import lotus.core.vt.TermKeys;

/**
 * The mouse in a terminal tab as the settings say: the program's when it asked for it (Shift keeps
 * it the panel's), else selecting and scrolling; ⌘-click on a link opens it, and a selection is
 * copied as the button comes up when {@code copyOnSelect}. Value type; {@link #apply} is pure.
 *
 * <p>Laws ({@code TermMouseLawsTest}): a press with one click selects nothing but its own cell; a
 * drag never moves where the selection started; with {@code copyOnSelect} off nothing is copied;
 * the wheel moves the view by {@code scroll} lines a notch, what is left kept for the next one.
 *
 * @param scroll lines a notch of the wheel moves ({@code terminal.scroll_multiplier})
 * @param alternate the wheel on the alternate screen sends arrow keys even when the program did not
 *     ask for it ({@code terminal.alternate_scroll})
 * @param copyOnSelect a selection goes to the clipboard as the button comes up ({@code
 *     terminal.copy_on_select})
 * @param links ⌘-click opens a link even when the program has the mouse ({@code
 *     terminal.open_links_in_mouse_mode})
 */
public record TermMouse(float scroll, boolean alternate, boolean copyOnSelect, boolean links) {

  /** The settings' defaults. */
  public static final TermMouse DEFAULT = new TermMouse(1, true, false, true);

  /**
   * What the mouse does in a tab.
   *
   * @param tab the tab after the mouse
   * @param send what its program reads, or nothing
   * @param copy what goes to the clipboard, or nothing
   * @param open the link to open ({@link #target}), or nothing
   */
  public record Moused(
      TermTab tab, Optional<String> send, Optional<String> copy, Optional<String> open) {

    static Moused of(TermTab tab, Optional<String> send) {
      return new Moused(tab, send, Optional.empty(), Optional.empty());
    }
  }

  /** {@code mouse} on {@code tab} on {@code platform}, whose ⌘ (Ctrl elsewhere) follows a link. */
  public Moused apply(TermTab tab, Cells.Mouse mouse, Platform platform) {
    var command = platform == Platform.MAC ? Modifier.META : Modifier.CONTROL;
    var screen = tab.term().screen();
    var modes = screen.modes();
    boolean wanted = TermKeys.mouseWanted(modes);
    if ((links || !wanted)
        && mouse instanceof Cells.Mouse.Press p
        && p.clicks() == 1
        && p.modifiers().contains(command)) {
      var at = new TermCells.Spot(TermCells.absolute(screen, tab.scroll(), p.row()), p.column());
      var link = TermCells.linkAt(screen, at);
      if (link.isPresent()) {
        var here = folder(screen.cwd()).or(tab::folder);
        return new Moused(
            tab,
            Optional.empty(),
            Optional.empty(),
            Optional.of(here.map(h -> target(h, link.get())).orElse(link.get())));
      }
    }
    if (mouse instanceof Cells.Mouse.Wheel w) {
      float total = tab.wheel() + w.lines() * scroll;
      int lines = (int) total;
      float rest = total - lines;
      var scrolling = modes;
      if (alternate) {
        var more = EnumSet.of(Mode.ALTERNATE_SCROLL);
        more.addAll(modes);
        scrolling = more;
      }
      var report =
          wanted
              ? TermKeys.mouse(w, modes, lines)
              : TermKeys.wheelAsKeys(scrolling, screen.altScreen(), lines);
      if (wanted || report.isPresent()) {
        return Moused.of(tab.scrolled(tab.scroll(), rest), report);
      }
      return Moused.of(tab.scrolled(tab.scroll() - lines, rest), Optional.empty());
    }
    boolean shift = mouse instanceof Cells.Mouse.Press p && p.modifiers().contains(Modifier.SHIFT);
    if (wanted && !shift && tab.scroll() == 0) {
      return Moused.of(tab, TermKeys.mouse(mouse, modes, 0));
    }
    var at =
        new TermCells.Spot(TermCells.absolute(screen, tab.scroll(), mouse.row()), mouse.column());
    return switch (mouse) {
      case Cells.Mouse.Press p -> {
        var sel =
            switch (p.clicks()) {
              case 2 -> TermCells.word(screen, at);
              case 3 -> TermCells.row(screen, at);
              default -> new TermCells.Selection(at, at);
            };
        yield Moused.of(tab.selection(Optional.of(sel)), Optional.empty());
      }
      case Cells.Mouse.Drag _ -> {
        var from = tab.selection().map(TermCells.Selection::from).orElse(at);
        var to = at.compareTo(from) >= 0 ? new TermCells.Spot(at.row(), at.column() + 1) : at;
        yield Moused.of(
            tab.selection(Optional.of(new TermCells.Selection(from, to))), Optional.empty());
      }
      case Cells.Mouse.Release _ -> {
        var picked = tab.selection().filter(x -> !x.empty());
        yield copyOnSelect && picked.isPresent()
            ? new Moused(
                tab,
                Optional.empty(),
                Optional.of(TermCells.text(screen, picked.get())),
                Optional.empty())
            : Moused.of(tab, Optional.empty());
      }
      case Cells.Mouse.Wheel _ -> Moused.of(tab, Optional.empty());
    };
  }

  private static final Pattern FILE_AT = Pattern.compile("^(.+?)(?::(\\d+)(?::\\d+)?)?$");

  /**
   * Where a link in a terminal goes: an address as it is, a file reference ({@code
   * src/A.java:12:5}) as the file's address under {@code here} (the terminal's folder) with {@code
   * #L12}.
   */
  public static String target(Path here, String link) {
    if (link.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
      return link;
    }
    var m = FILE_AT.matcher(link);
    if (!m.matches()) {
      return link;
    }
    try {
      var file = here.resolve(m.group(1)).toAbsolutePath().normalize();
      return file.toUri() + (m.group(2) == null ? "" : "#L" + m.group(2));
    } catch (InvalidPathException e) {
      return link;
    }
  }

  /**
   * The folder a program last said it is in (OSC 7, {@code file://host/path}, percent-encoded), as
   * a path; a malformed or foreign address gives none.
   */
  public static Optional<Path> folder(String cwd) {
    if (!cwd.startsWith("file://")) {
      return Optional.empty();
    }
    int slash = cwd.indexOf('/', "file://".length());
    if (slash < 0) {
      return Optional.empty();
    }
    try {
      return decoded(cwd.substring(slash)).map(Path::of);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** {@code s} with its {@code %XX} escapes read as UTF-8 bytes; none when an escape is broken. */
  static Optional<String> decoded(String s) {
    var bytes = new ByteArrayOutputStream(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c != '%') {
        bytes.writeBytes(String.valueOf(c).getBytes(StandardCharsets.UTF_8));
        continue;
      }
      if (i + 2 >= s.length()) {
        return Optional.empty();
      }
      int hi = Character.digit(s.charAt(i + 1), 16);
      int lo = Character.digit(s.charAt(i + 2), 16);
      if (hi < 0 || lo < 0) {
        return Optional.empty();
      }
      bytes.write(hi * 16 + lo);
      i += 2;
    }
    return Optional.of(bytes.toString(StandardCharsets.UTF_8));
  }
}
