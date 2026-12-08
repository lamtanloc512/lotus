package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Role;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.pad.commands.Command;
import lotus.pad.commands.CommandRegistry;
import lotus.pad.commands.Keymap;

/**
 * The command palette (⇧⌘P, Ctrl+Shift+P): a layer over either view with a text field and, under
 * it, every command of the registry that can run now. ↑ ↓ choose a row, Enter or a click runs it
 * through the same message its key sends and closes the layer; Escape closes it and changes
 * nothing. The registry's third consumer, after the key bindings and the menu bar. State, update
 * and view are pure.
 *
 * <p>Commands that press a key for the focused text field (Undo, Copy) are not listed: a pressed
 * key can only be delivered by the runtime to the focused node, and the palette's own field has the
 * focus until the layer is gone.
 *
 * <p>Laws: the listed commands are exactly the registry's {@link Command.Send} commands enabled in
 * the state, without the palette itself, each once; typed text never adds a command; with an empty
 * field the commands run before come first, most recent first, at most {@link #RECENT}, then the
 * rest in registry order.
 */
final class Palette {

  private Palette() {}

  /** The palette's own command, which it never lists. */
  static final Command.Id ID = Command.Id.of("view.command-palette");

  /** How many recently run commands an empty field puts first. */
  static final int RECENT = 5;

  /** How wide the layer's card is. */
  static final float WIDTH = 600;

  /**
   * The palette while it is open. Value type.
   *
   * @param typed the field's text
   * @param selected the chosen row of the list
   */
  record Bar(String typed, int selected) {
    Bar {
      Objects.requireNonNull(typed, "typed");
    }
  }

  /**
   * The palette's state: the open layer, if any, and the commands run from it in this run of the
   * app, the most recent first, without repeats. Value type.
   *
   * @param bar the layer, while it is open
   * @param recent the commands run, most recent first
   * @param themes the colour theme picker, while it is open ({@link ThemePicker})
   * @param title the title bar's project or branch picker, while it is open ({@link TitlePickers})
   */
  record State(
      Optional<Bar> bar,
      List<Command.Id> recent,
      Optional<ThemePicker.Open> themes,
      Optional<TitlePickers.Open> title) {
    State {
      Objects.requireNonNull(bar, "bar");
      recent = List.copyOf(recent);
      Objects.requireNonNull(themes, "themes");
      Objects.requireNonNull(title, "title");
    }

    /** Closed, nothing run yet. */
    static final State CLOSED =
        new State(Optional.empty(), List.of(), Optional.empty(), Optional.empty());

    /** Open on an empty field, the first row chosen. */
    State open() {
      return new State(Optional.of(new Bar("", 0)), recent, themes, title);
    }

    State closed() {
      return new State(Optional.empty(), recent, themes, title);
    }

    State with(Bar b) {
      return new State(Optional.of(b), recent, themes, title);
    }

    /** With the theme picker {@code t} open, or closed. */
    State themes(Optional<ThemePicker.Open> t) {
      return new State(bar, recent, t, title);
    }

    /** With the title bar's picker {@code t} open, or closed. */
    State title(Optional<TitlePickers.Open> t) {
      return new State(bar, recent, themes, t);
    }

    /** Closed, with {@code id} the most recent command run: at most {@link #RECENT} are kept. */
    State ran(Command.Id id) {
      var list = new ArrayList<Command.Id>();
      list.add(id);
      recent.stream().filter(r -> !r.equals(id)).limit(RECENT - 1).forEach(list::add);
      return new State(Optional.empty(), list, themes, title);
    }
  }

  /** Messages of the palette. */
  sealed interface Msg extends Pad.Msg permits Show, Typed, Move, Pick, Confirm, Close {}

  /** Open the palette (⇧⌘P). */
  record Show() implements Msg {}

  /** The field's text changed. */
  record Typed(String text) implements Msg {}

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements Msg {}

  /**
   * Run the command {@code id}, the row that was clicked (not its index: the rows may have changed
   * since).
   */
  record Pick(Command.Id id) implements Msg {
    public Pick {
      Objects.requireNonNull(id, "id");
    }
  }

  /** Run the chosen row (Enter). */
  record Confirm() implements Msg {}

  /** Close the palette and change nothing (Escape, a click outside). */
  record Close() implements Msg {}

  // ---- what is listed ----------------------------------------------------------------------

  /**
   * The commands the palette lists for {@code typed}: the {@link Command.Send} commands of {@code
   * registry} that give a message in {@code state}, except the palette itself. Empty text lists
   * first the {@code recent} ones that still qualify (in that order, at most {@link #RECENT}), then
   * the rest in registry order. Other text keeps what {@link CommandRegistry#palette} ranks for it:
   * titles that start with it, then contain it, then the rest, and the category counts, so {@code
   * find reg} finds Find: Regular Expression.
   */
  static <S, M> List<Command<S, M>> listed(
      CommandRegistry<S, M> registry, S state, List<Command.Id> recent, String typed) {
    if (!typed.isBlank()) {
      return registry.palette(typed).stream().filter(c -> runs(c, state)).toList();
    }
    var all = registry.commands().stream().filter(c -> runs(c, state)).toList();
    var first = new ArrayList<Command<S, M>>();
    for (var id : recent) {
      all.stream()
          .filter(c -> c.id().equals(id))
          .findFirst()
          .filter(c -> !first.contains(c))
          .ifPresent(first::add);
    }
    var head = first.stream().limit(RECENT).toList();
    var out = new ArrayList<>(head);
    all.stream().filter(c -> !head.contains(c)).forEach(out::add);
    return List.copyOf(out);
  }

  private static <S, M> boolean runs(Command<S, M> command, S state) {
    return command.action() instanceof Command.Send<S, M>
        && !command.id().equals(ID)
        && command.enabled(state);
  }

  /** The rows the open palette shows now. */
  static List<Command<Pad.Model, Pad.Msg>> rows(Pad.Model m) {
    var p = m.code().palette();
    return listed(PadCommands.REGISTRY, m, recent(m), p.bar().map(Bar::typed).orElse(""));
  }

  /**
   * The commands run lately, as the list puts them first: none with {@code
   * command_palette.use_command_history} off.
   */
  static List<Command.Id> recent(Pad.Model m) {
    return Workbench.on(m, "command_palette.use_command_history")
        ? m.code().palette().recent()
        : List.of();
  }

  /**
   * The keys of {@code command}'s first one-stroke binding in {@code keymap}, as {@code platform}
   * writes them.
   */
  static Optional<String> keys(Keymap keymap, Command.Id command, Platform platform) {
    return keymap.shownAnywhere(command).map(k -> k.label(platform));
  }

  // ---- update ------------------------------------------------------------------------------

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var p = m.code().palette();
    var open = p.bar();
    return switch (msg) {
      case Show() -> Next.of(open.isPresent() ? m : with(m, p.open()));
      case Typed(var raw) -> {
        var text = raw.replace("\n", "").replace("\r", "");
        yield Next.of(
            open.filter(b -> !b.typed().equals(text))
                .map(_ -> with(m, p.with(new Bar(text, 0))))
                .orElse(m));
      }
      case Move(var delta) -> {
        int n = rows(m).size();
        yield Next.of(
            open.isEmpty() || n == 0
                ? m
                : with(
                    m,
                    p.with(
                        new Bar(
                            open.get().typed(), Math.floorMod(open.get().selected() + delta, n)))));
      }
      case Pick(var id) -> open.isPresent() ? run(m, id, env) : Next.of(m);
      case Confirm() -> {
        var rows = open.isPresent() ? rows(m) : List.<Command<Pad.Model, Pad.Msg>>of();
        yield open.isPresent() && open.get().selected() < rows.size()
            ? run(m, rows.get(open.get().selected()).id(), env)
            : Next.of(m);
      }
      case Close() -> Next.of(with(m, p.closed()));
    };
  }

  private static Pad.Model with(Pad.Model m, State s) {
    return m.code(m.code().palette(s));
  }

  /**
   * Closes the palette and does what the key of {@code id} would: the command's message for the
   * state is sent through the editor's own update. A command that no longer has a message (the
   * state moved on) changes nothing.
   */
  private static Next<Pad.Model, Pad.Msg> run(Pad.Model m, Command.Id id, Pad.Env env) {
    var closed = with(m, m.code().palette().ran(id));
    return PadCommands.REGISTRY
        .find(id)
        .flatMap(c -> c.message(closed))
        .map(message -> Panes.step(closed, message, env))
        .orElse(Next.of(m));
  }

  // ---- view --------------------------------------------------------------------------------

  /** The layer over the window while the palette is open. */
  static Optional<Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k) {
    var open = m.code().palette().bar();
    if (open.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var bar = open.get();
    var rows = rows(m);
    var field =
        Picking.field(
            k,
            bar.typed(),
            "Type a command…",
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
            "palette-text");
    var platform = Platform.current();
    var recent = bar.typed().isBlank() ? recent(m) : List.<Command.Id>of();
    Node<Pad.Msg> body =
        rows.isEmpty()
            ? k.muted("No command matches")
            : Picking.list(
                k,
                rows.size(),
                bar.selected(),
                (i, chosen) ->
                    row(
                        rows.get(i),
                        chosen,
                        recent.contains(rows.get(i).id()),
                        platform,
                        m.keymap(),
                        k));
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
        ui.stack(scrim, placed).access(Access.of(Role.DIALOG).label("Command palette")));
  }

  private static Node<Pad.Msg> row(
      Command<Pad.Model, Pad.Msg> c,
      boolean chosen,
      boolean recent,
      Platform platform,
      Keymap keymap,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(
        ui.row(k.text(c.category(), Type.XS).color(t.mutedForeground()).maxLines(1))
            .width(t.space(14))
            .key("category"));
    parts.add(k.text(c.title(), Type.SM).color(t.foreground()).maxLines(1).grow(1).key("title"));
    if (recent) {
      parts.add(
          k.text("recently used", Type.XS).color(t.mutedForeground()).maxLines(1).key("recent"));
    }
    keys(keymap, c.id(), platform).ifPresent(label -> parts.add(k.kbd(label).key("keys")));
    return k.item(Kit.Size.DEFAULT, chosen, new ArrayList<Node<Pad.Msg>>(parts))
        .onPress(new Pick(c.id()));
  }
}
