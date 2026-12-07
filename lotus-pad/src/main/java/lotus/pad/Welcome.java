package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Image;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;

/**
 * The window with no folder open ({@link Model#welcome}): the app's name and icon, Open Folder, the
 * projects kept in the settings as recent folders, and the way to the agent's sign-in in Settings.
 * Nothing indexes, follows, runs git or starts a language server or the agent until a folder is
 * chosen; then the folder opens as a launch opens it ({@link Lotuspad#opened}). The view is pure;
 * {@link #open} only describes the work.
 */
final class Welcome {

  private Welcome() {}

  /** The most recent folders the screen lists. */
  static final int RECENT = 8;

  /** The commands whose keys work on the welcome screen: those that need no folder. */
  static final Set<String> COMMANDS =
      Set.of(
          "file.open-folder",
          "app.settings",
          "app.select-theme",
          "app.keymap-page",
          "app.language-servers",
          "app.copy-diagnostics",
          "app.quit");

  private static final Optional<Image> ICON = icon();

  private static Optional<Image> icon() {
    try (var in = Welcome.class.getResourceAsStream("/lotus/pad/lotuspad.png")) {
      return in == null ? Optional.empty() : Image.of(in.readAllBytes());
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  /**
   * {@code m}, which shows the welcome screen, opened on {@code dir}: what a launch on {@code dir}
   * starts, and the folder remembered for the next launch.
   */
  static Next<Model, Msg> open(Model m, Path dir, Pad.Env env) {
    var next = Lotuspad.opened(m.rooted(dir), dir, env, false);
    var remember = env.remember();
    return Next.of(
        next.state(),
        next.cmd()
            .combine(
                Cmd.perform(
                    () -> {
                      remember.accept(dir);
                      return dir;
                    },
                    r -> new Pad.Remembered())));
  }

  /**
   * The folders the screen offers, in the order the settings keep them: the projects that still
   * existed at launch, the home folder left out (the model's root while no folder is open), at most
   * {@link #RECENT}.
   */
  static List<Path> recent(Model m) {
    var out = new ArrayList<Path>();
    for (var p : m.projects().roots()) {
      if (!p.equals(m.root()) && out.size() < RECENT) {
        out.add(p);
      }
    }
    return List.copyOf(out);
  }

  /** {@code box} with the keys of {@link #COMMANDS} bound on it, as the user's key map has them. */
  static Node.Box<Msg> keys(Node.Box<Msg> box, Model m) {
    for (var b : m.keymap().bindings()) {
      if (b.context() == Keymap.Context.APP && COMMANDS.contains(b.command().value())) {
        var message = PadCommands.REGISTRY.find(b.command()).flatMap(c -> c.message(m));
        if (message.isPresent()) {
          box = box.onKey(b.keys().toString(), message.get());
        }
      }
    }
    return box.onChord(UserKeys.Waiting::new);
  }

  /**
   * The page: a title bar to drag the window by (room for the window buttons with {@code chrome}
   * MAC, room for the caption buttons, a layer over the page, with {@code chrome} WINDOWS), and the
   * content panel holding the welcome in its middle, with the terminal panel under it when a
   * terminal runs (a sign-in started from Settings).
   */
  static Node.Box<Msg> page(
      Model m, Kit<Msg> k, PadView.Chrome chrome, Optional<Node<Msg>> terminal) {
    var ui = k.ui();
    var t = k.theme();
    var bar =
        ui.row(
                ui.row()
                    .width(
                        chrome == PadView.Chrome.MAC
                            ? lotus.desktop.WindowOptions.Titlebar.INSET
                            : 0),
                ui.spacer(),
                chrome == PadView.Chrome.WINDOWS ? PadView.captionRoom(ui) : ui.row())
            .height(lotus.desktop.WindowOptions.Titlebar.HEIGHT)
            .dragWindow();
    var middle =
        ui.column(ui.spacer(), ui.row(ui.spacer(), welcome(m, k), ui.spacer()), ui.spacer())
            .grow(1)
            .scrollY();
    var content =
        ui.column(middle, terminal.orElse(ui.column()))
            .grow(1)
            .radius(t.radiusXl())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowXs())
            .clip();
    return ui.column(
            bar,
            ui.row(content.grow(1))
                .grow(1)
                .padding(Insets.of(0, t.space(2), t.space(2), t.space(2))))
        .background(PadView.shell(t));
  }

  private static Node.Box<Msg> welcome(Model m, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var platform = lotus.api.Platform.current();
    var parts = new ArrayList<Node.Keyed<Msg>>();
    ICON.ifPresent(
        image -> parts.add(ui.picture(image).width(t.space(18)).height(t.space(18)).key("icon")));
    parts.add(
        ui.column(
                k.heading("Lotuspad", Type.XXL),
                k.muted(
                    "Open a folder to start: the editor, the agent, git and the language servers"
                        + " work inside it."))
            .gap(t.space(1))
            .key("title"));
    var open =
        ui.row(
            k.button("Open Folder…", new Pad.OpenFolder(), Kit.Variant.PRIMARY, Kit.Size.DEFAULT));
    var shortcut = PadCommands.keyLabel("file.open-folder", m.keymap(), platform);
    parts.add(
        shortcut.isPresent()
            ? ui.row(open, k.kbd(shortcut.get())).gap(t.space(3)).align(Align.CENTER).key("open")
            : open.key("open"));
    var recent = recent(m);
    if (!recent.isEmpty()) {
      var rows = new ArrayList<Node.Keyed<Msg>>();
      for (var folder : recent) {
        rows.add(folderRow(m, folder, k).key(folder.toString()));
      }
      parts.add(
          ui.column(
                  ui.row(
                          k.text("Recent", Type.XS)
                              .fontWeight(FontWeight.MEDIUM)
                              .color(t.mutedForeground()))
                      .padding(Insets.symmetric(0, k.metrics(Kit.Size.DEFAULT).padding())),
                  ui.column(rows).gap(t.space(0.5f)))
              .gap(t.space(1))
              .key("recent"));
    }
    parts.add(
        ui.column(
                k.separator(),
                ui.row(
                        k.icon(Icons.SPARKLES, 14),
                        k.muted(
                                "Sign in to Claude Code, Codex or a model service to use the"
                                    + " agent.")
                            .grow(1),
                        k.button(
                            "AI Settings",
                            new Settings.Show(Settings.Section.MODEL),
                            Kit.Variant.GHOST,
                            Kit.Size.SM))
                    .gap(t.space(2))
                    .align(Align.CENTER))
            .gap(t.space(4))
            .key("agent"));
    return ui.column(parts)
        .gap(t.space(6))
        .width(t.space(135))
        .shrinkTo(t.space(80))
        .padding(Insets.symmetric(t.space(8), t.space(4)));
  }

  /** A recent folder: its icon, its name and where it is; a press opens it. */
  private static Node.Box<Msg> folderRow(Model m, Path folder, Kit<Msg> k) {
    var t = k.theme();
    var name = folder.getFileName() == null ? folder.toString() : folder.getFileName().toString();
    var where = folder.getParent() == null ? "" : shown(m.root(), folder.getParent());
    return k.item(
            Kit.Size.DEFAULT,
            false,
            List.of(
                PadView.folderGlyph(k, name, false, 16),
                k.text(name, Type.SM).noWrap(),
                k.text(where, Type.XS).color(t.mutedForeground()).keepEnd().grow(1)))
        .onPress(new Projects.Open(folder))
        .label("Open " + name);
  }

  /** {@code path} as the user reads it: under {@code home} with a tilde. */
  static String shown(Path home, Path path) {
    return path.startsWith(home) && !path.equals(home)
        ? "~/" + home.relativize(path).toString().replace('\\', '/')
        : path.equals(home) ? "~" : path.toString();
  }
}
