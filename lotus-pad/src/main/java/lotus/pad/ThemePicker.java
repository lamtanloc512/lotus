package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Role;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.kit.Motion;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.pad.commands.Command;
import lotus.pad.look.ThemeChoice;

/**
 * Select Color Theme (⌘K ⌘T, Ctrl+K Ctrl+T): a picker over the window of every theme there is to
 * wear: Follow system, the bundled looks, the themes of installed extensions (read off the UI
 * thread when it opens) and the imported file in use. The chosen row is worn at once, so ↑ ↓ and
 * typing preview it on the whole window without saving; Enter or a click keeps it and saves the
 * settings; Escape or a click outside puts back what was worn before. State, update and view are
 * pure.
 *
 * <p>Laws: opening and then closing leaves the settings, the imported look and the syntax colours
 * as they were, however the rows moved in between; nothing is saved before Enter or a click; after
 * Enter the theme in the settings is the chosen row's.
 */
final class ThemePicker {

  private ThemePicker() {}

  /** The picker's command. */
  static final Command.Id ID = Command.Id.of("view.theme-selector");

  /** How wide the layer's card is. */
  static final float WIDTH = 520;

  /**
   * The picker while it is open, with what was worn when it opened, so Escape can put it back.
   * Value type.
   *
   * @param typed the field's text
   * @param selected the chosen row of those that match
   * @param theme the theme in the settings when it opened
   * @param appearance the appearance in the settings when it opened
   * @param imported the look read from disk when it opened
   * @param syntax the syntax colours from a tab when it opened
   * @param shelf the installed extensions' themes, empty until read
   */
  record Open(
      String typed,
      int selected,
      ThemeChoice theme,
      Prefs.Appearance appearance,
      Optional<Look> imported,
      Optional<SyntaxTheme> syntax,
      Settings.Shelf shelf) {
    Open {
      Objects.requireNonNull(typed, "typed");
      Objects.requireNonNull(theme, "theme");
      Objects.requireNonNull(appearance, "appearance");
      Objects.requireNonNull(imported, "imported");
      Objects.requireNonNull(syntax, "syntax");
      Objects.requireNonNull(shelf, "shelf");
    }

    Open typed(String t, int s) {
      return new Open(t, s, theme, appearance, imported, syntax, shelf);
    }

    Open selected(int s) {
      return new Open(typed, s, theme, appearance, imported, syntax, shelf);
    }

    Open shelf(Settings.Shelf s, int selected) {
      return new Open(typed, selected, theme, appearance, imported, syntax, s);
    }
  }

  /**
   * One theme the picker lists. Value type.
   *
   * @param choice what the settings keep for it
   * @param name its name for people
   * @param about a line about it, or empty
   * @param look the look it gives, when it is known without the system's appearance: empty for
   *     Follow system, and for a theme on disk not read yet
   */
  record Item(ThemeChoice choice, String name, String about, Optional<Look> look) {
    Item {
      Objects.requireNonNull(choice, "choice");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(about, "about");
      Objects.requireNonNull(look, "look");
    }

    boolean matches(String typed) {
      var q = typed.strip().toLowerCase(Locale.ROOT);
      return q.isEmpty()
          || name.toLowerCase(Locale.ROOT).contains(q)
          || about.toLowerCase(Locale.ROOT).contains(q);
    }
  }

  /** Messages of the picker. */
  sealed interface Msg extends Pad.Msg permits Show, Shelved, Typed, Move, Pick, Confirm, Close {}

  /** Open the picker on the theme worn now. */
  record Show() implements Msg {}

  /** The installed extensions' themes, read. */
  record Shelved(Result<Settings.Shelf> shelf) implements Msg {}

  /** The field's text changed: the first matching row is chosen and worn. */
  record Typed(String text) implements Msg {}

  /** Move the chosen row by {@code delta}, wrapping round, and wear it. */
  record Move(int delta) implements Msg {}

  /** Keep the theme {@code choice}, the row that was clicked. */
  record Pick(ThemeChoice choice) implements Msg {
    public Pick {
      Objects.requireNonNull(choice, "choice");
    }
  }

  /** Keep the chosen row (Enter). */
  record Confirm() implements Msg {}

  /** Put back what was worn and close (Escape, a click outside). */
  record Close() implements Msg {}

  // ---- what is listed ----------------------------------------------------------------------

  /**
   * Every theme {@code o} offers, in the order Settings lists them: Follow system, the bundled
   * looks, the installed extensions' themes, then the theme worn when it opened if it is none of
   * these (a file, or an extension's theme not read yet).
   */
  static List<Item> items(Open o) {
    var out = new ArrayList<Item>();
    out.add(
        new Item(
            ThemeChoice.AUTO, "Follow system", "Light Modern or Dark Modern", Optional.empty()));
    for (var look : Look.bundled()) {
      out.add(new Item(new ThemeChoice.Bundled(look.id()), look.name(), "", Optional.of(look)));
    }
    for (var offer : o.shelf().themes()) {
      var c = offer.choice();
      out.add(
          new Item(
              c,
              c.label(),
              offer.extension().equals(c.label()) ? "" : offer.extension(),
              Optional.of(offer.look())));
    }
    switch (o.theme()) {
      case ThemeChoice.Installed c when o.shelf().offer(c).isEmpty() ->
          out.add(new Item(c, c.label(), o.imported().isPresent() ? "" : "Reading…", o.imported()));
      case ThemeChoice.Imported(var file) ->
          out.add(
              new Item(
                  o.theme(),
                  o.imported().map(Look::name).orElse(String.valueOf(file.getFileName())),
                  "Imported from " + file,
                  o.imported()));
      default -> {}
    }
    return List.copyOf(out);
  }

  /**
   * The rows that match what was typed: those whose name matches first, then those whose line about
   * them does.
   */
  static List<Item> rows(Open o) {
    var all = items(o).stream().filter(i -> i.matches(o.typed())).toList();
    var q = o.typed().strip().toLowerCase(Locale.ROOT);
    var named = all.stream().filter(i -> i.name().toLowerCase(Locale.ROOT).contains(q)).toList();
    var rest = all.stream().filter(i -> !named.contains(i)).toList();
    return Stream.concat(named.stream(), rest.stream()).toList();
  }

  /** The index among {@code rows} of the theme {@code worn} picks, or 0. */
  static int indexOf(List<Item> rows, ThemeChoice worn) {
    for (int i = 0; i < rows.size(); i++) {
      if (rows.get(i).choice().equals(worn)) {
        return i;
      }
    }
    return 0;
  }

  // ---- update ------------------------------------------------------------------------------

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var open = m.code().palette().themes();
    return switch (msg) {
      case Show() -> {
        if (open.isPresent()) {
          yield Next.of(m);
        }
        var p = m.prefs();
        var o =
            new Open(
                "", 0, p.theme(), p.appearance(), m.imported(), m.syntax(), Settings.Shelf.EMPTY);
        var store = env.extensions();
        yield Next.of(
            with(m, Optional.of(o.selected(indexOf(rows(o), p.selectedTheme())))),
            Cmd.perform(() -> Settings.Shelf.of(store), Shelved::new));
      }
      case Shelved(var read) ->
          Next.of(
              open.map(o ->
                      read.fold(
                          shelf -> {
                            var worn =
                                rows(o).isEmpty()
                                    ? m.prefs().selectedTheme()
                                    : rows(o).get(o.selected()).choice();
                            var next = o.shelf(shelf, 0);
                            return with(m, Optional.of(next.selected(indexOf(rows(next), worn))));
                          },
                          e -> m))
                  .orElse(m));
      case Typed(var raw) -> {
        var text = raw.replace("\n", "").replace("\r", "");
        yield Next.of(
            open.filter(o -> !o.typed().equals(text))
                .map(o -> wear(m, o.typed(text, 0)))
                .orElse(m));
      }
      case Move(var delta) ->
          Next.of(
              open.map(
                      o -> {
                        int n = rows(o).size();
                        return n == 0
                            ? m
                            : wear(m, o.selected(Math.floorMod(o.selected() + delta, n)));
                      })
                  .orElse(m));
      case Pick(var choice) ->
          open.flatMap(o ->
                  items(o).stream()
                      .filter(i -> i.choice().equals(choice))
                      .findFirst()
                      .map(i -> keep(m, o, i, env)))
              .orElseGet(() -> Next.of(m));
      case Confirm() ->
          open.flatMap(
                  o -> {
                    var rows = rows(o);
                    return o.selected() < rows.size()
                        ? Optional.of(keep(m, o, rows.get(o.selected()), env))
                        : Optional.empty();
                  })
              .orElseGet(() -> Next.of(with(m, Optional.empty())));
      case Close() -> Next.of(open.map(o -> with(restored(m, o), Optional.empty())).orElse(m));
    };
  }

  /**
   * {@code m} with {@code o} open and its chosen row worn, or what was worn before when nothing
   * matches.
   */
  private static Pad.Model wear(Pad.Model m, Open o) {
    var rows = rows(o);
    var shown = rows.isEmpty() ? restored(m, o) : worn(m, o, rows.get(o.selected()));
    return with(shown, Optional.of(o));
  }

  /**
   * {@code m} wearing {@code item}, saved nowhere: its theme in the settings, the appearance the
   * system's for Follow system and the one from before otherwise, its look as the one read from
   * disk when it has one, and no syntax colours from a tab, so the theme's own show.
   */
  static Pad.Model worn(Pad.Model m, Open o, Item item) {
    var appearance =
        item.choice() instanceof ThemeChoice.Auto ? Prefs.Appearance.SYSTEM : o.appearance();
    return m.prefs(m.prefs().appearance(appearance).theme(item.choice()))
        .imported(item.look().or(o::imported))
        .syntax(Optional.empty());
  }

  /** {@code m} wearing what it wore when {@code o} opened. */
  static Pad.Model restored(Pad.Model m, Open o) {
    return m.prefs(m.prefs().appearance(o.appearance()).theme(o.theme()))
        .imported(o.imported())
        .syntax(o.syntax());
  }

  /**
   * Wears {@code item}, closes, and saves the settings; a theme on disk not read yet is read now.
   */
  private static Next<Pad.Model, Pad.Msg> keep(Pad.Model m, Open o, Item item, Pad.Env env) {
    var shown = with(worn(m, o, item), Optional.empty());
    var saved = Settings.keep(shown, shown.prefs(), env, false);
    return item.look().isPresent()
            || item.choice() instanceof ThemeChoice.Auto
            || item.choice() instanceof ThemeChoice.Bundled
        ? saved
        : Next.of(saved.state(), saved.cmd().combine(Settings.loadTheme(shown.prefs(), env)));
  }

  private static Pad.Model with(Pad.Model m, Optional<Open> o) {
    return m.code(m.code().palette(m.code().palette().themes(o)));
  }

  // ---- view --------------------------------------------------------------------------------

  /**
   * The layer over the window while the picker is open; Follow system's row shows {@code system}'s
   * Modern.
   */
  static Optional<Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k, Theme system) {
    var open = m.code().palette().themes();
    if (open.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var o = open.get();
    var rows = rows(o);
    var field =
        Picking.field(
            k,
            o.typed(),
            "Select a colour theme…",
            Typed::new,
            Map.<String, Pad.Msg>of(
                "up",
                new Move(-1),
                "down",
                new Move(1),
                "enter",
                new Confirm(),
                "escape",
                new Close()),
            "theme-picker-text");
    var auto = Look.modern(system.darkMode());
    Node<Pad.Msg> body =
        rows.isEmpty()
            ? k.muted("No theme matches")
            : Picking.list(
                k,
                rows.size(),
                o.selected(),
                (i, chosen) -> {
                  var item = rows.get(i);
                  return SettingsView.themeRow(
                      k,
                      item.look().orElse(auto),
                      item.name(),
                      item.about(),
                      chosen,
                      new Pick(item.choice()));
                });
    var card =
        ui.column(field, body)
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
    var scrim = ui.row().onPress(new Close()).role(Role.NONE);
    return Optional.of(
        ui.stack(scrim, placed).access(Access.of(Role.DIALOG).label("Select color theme")));
  }
}
