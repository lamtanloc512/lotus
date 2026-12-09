package lotus.studio.domain.theme;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lotus.kit.Look;

/**
 * Select Color Theme while it is open, with what was worn when it opened, so Escape can put it
 * back. Value type.
 *
 * @param typed the field's text
 * @param selected the chosen row among those that match
 * @param theme the theme in the settings when it opened
 * @param imported the look read from a file when it opened
 * @param shelf the theme files found, empty until listed
 */
public record Picker(
    String typed, int selected, ThemeChoice theme, Optional<Look> imported, Shelf shelf) {

  public Picker {
    Objects.requireNonNull(typed, "typed");
    Objects.requireNonNull(theme, "theme");
    Objects.requireNonNull(imported, "imported");
    Objects.requireNonNull(shelf, "shelf");
  }

  public Picker typed(String t, int s) {
    return new Picker(t, s, theme, imported, shelf);
  }

  public Picker selected(int s) {
    return new Picker(typed, s, theme, imported, shelf);
  }

  public Picker shelf(Shelf s, int selected) {
    return new Picker(typed, selected, theme, imported, s);
  }

  /**
   * One theme listed. Value type.
   *
   * @param look the look it gives, when known without the system's appearance: empty for Follow
   *     system and for a file not read yet
   */
  public record Item(ThemeChoice choice, String name, String about, Optional<Look> look) {
    public Item {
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

  /**
   * Every theme offered: Follow system, the bundled looks, the theme files found, then the file
   * worn when it opened if it was not found.
   */
  public List<Item> items() {
    var out = new ArrayList<Item>();
    out.add(
        new Item(
            ThemeChoice.AUTO, "Follow system", "Light Modern or Dark Modern", Optional.empty()));
    for (var look : Look.bundled()) {
      out.add(new Item(new ThemeChoice.Bundled(look.id()), look.name(), "", Optional.of(look)));
    }
    for (var offer : shelf.themes()) {
      out.add(
          new Item(
              offer.choice(),
              offer.look().name(),
              String.valueOf(offer.choice().file().getFileName()),
              Optional.of(offer.look())));
    }
    if (theme instanceof ThemeChoice.Imported(var file)
        && shelf.themes().stream().noneMatch(o -> o.choice().equals(theme))) {
      out.add(
          new Item(
              theme,
              imported.map(Look::name).orElse(String.valueOf(file.getFileName())),
              "Imported from " + file,
              imported));
    }
    return List.copyOf(out);
  }

  /** The rows that match what was typed: names that match first, then lines about them. */
  public List<Item> rows() {
    var all = items().stream().filter(i -> i.matches(typed)).toList();
    var q = typed.strip().toLowerCase(Locale.ROOT);
    var named = all.stream().filter(i -> i.name().toLowerCase(Locale.ROOT).contains(q)).toList();
    var rest = all.stream().filter(i -> !named.contains(i)).toList();
    return Stream.concat(named.stream(), rest.stream()).toList();
  }

  /** The index among {@code rows} of {@code worn}, or 0. */
  public static int indexOf(List<Item> rows, ThemeChoice worn) {
    for (int i = 0; i < rows.size(); i++) {
      if (rows.get(i).choice().equals(worn)) {
        return i;
      }
    }
    return 0;
  }
}
