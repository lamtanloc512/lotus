package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Result;

/**
 * The user's key map (task 2.5): {@code ~/.lotuspad/keymap}, laid over the defaults as {@code
 * PadCommands.KEYS.then(user)}. Value type, kept in the model.
 *
 * <p>The file is text, one rule per line, in sections by context:
 *
 * <pre>
 * # a comment
 * [app]
 * mod-shift-p = view.command-palette
 * mod-k mod-f = code.format-selection
 * mod-b = -
 * </pre>
 *
 * Lines before the first section are in {@code app}. A rule binds keys (strokes separated by
 * spaces) to a command id; {@code -} unbinds them. {@link #parse} reads it purely, never throwing
 * (law: {@code parse(render(k))} is {@code k}); {@link #problems} names what reads but cannot work:
 * unknown commands, conflicts, rebound keys a text field types. A key map with problems still
 * applies; a file that does not read leaves the defaults alone.
 *
 * @param file where the file is, empty when there is none to edit (in tests)
 * @param keys the user's rules, empty when there are none or the file does not read
 * @param problems what is wrong with the file, one line each, empty when nothing is
 * @param waiting the strokes of a key sequence typed so far, which the window waits for the rest
 *     of; empty when none
 */
record UserKeys(
    Optional<Path> file, Keymap keys, List<String> problems, List<lotus.api.Keystroke> waiting) {

  UserKeys {
    problems = List.copyOf(problems);
    waiting = List.copyOf(waiting);
  }

  UserKeys(Optional<Path> file, Keymap keys, List<String> problems) {
    this(file, keys, problems, List.of());
  }

  /** No file and no rules: the defaults alone. */
  static final UserKeys NONE = new UserKeys(Optional.empty(), Keymap.empty(), List.of());

  /** These keys with {@code typed} waiting for the rest of a sequence. */
  UserKeys waiting(List<lotus.api.Keystroke> typed) {
    return new UserKeys(file, keys, problems, typed);
  }

  /**
   * What the status bar says while a sequence waits, such as {@code ⌘K …}; empty when none does.
   */
  Optional<String> waitingLabel(Platform platform) {
    return waiting.isEmpty()
        ? Optional.empty()
        : Optional.of(
            waiting.stream()
                    .map(k -> k.label(platform))
                    .collect(java.util.stream.Collectors.joining(" "))
                + " …");
  }

  /** The user's own file, in their home folder. */
  static Path home() {
    return Path.of(System.getProperty("user.home"), ".lotuspad", "keymap");
  }

  /** {@code file} as the user knows it: under {@code ~} when it is in their home folder. */
  static String shown(Path file) {
    var home = Path.of(System.getProperty("user.home"));
    return file.startsWith(home)
        ? "~/" + home.relativize(file).toString().replace('\\', '/')
        : file.toString();
  }

  /** What a new key map file says: how it is written, with every rule commented out. */
  static final String TEMPLATE =
      """
      # Lotuspad's key map: your keys over the defaults. Saving this file applies it.
      # One rule a line: keys = command, where keys are strokes separated by spaces (mod is Command on
      # macOS and Ctrl elsewhere; ctrl, alt, shift, cmd; two strokes make a sequence) and command is an id from the command palette's
      # list (Show Commands). "= -" takes a default key away. Rules before any [context] are in [app].
      #
      # [app]
      # mod-shift-p = view.command-palette
      # mod-k mod-f = code.format-selection
      # mod-b = -
      """;

  // ---- in Lotuspad
  // --------------------------------------------------------------------------------------------

  sealed interface Msg extends Pad.Msg permits Edit, ShowDefaults, Ready, Waiting {}

  /**
   * The strokes of a key sequence the window now waits for the rest of; none when it stopped
   * waiting.
   */
  record Waiting(List<lotus.api.Keystroke> typed) implements Msg {
    public Waiting {
      typed = List.copyOf(typed);
    }
  }

  /** Open the key map file, writing the template first when there is none. */
  record Edit() implements Msg {}

  /** Open Lotuspad's own key bindings, written out again to read. */
  record ShowDefaults() implements Msg {}

  /** The key map file is there to open, or could not be made. */
  record Ready(Result<java.nio.file.Path> file) implements Msg {}

  static boolean background(Msg msg) {
    return msg instanceof Ready || msg instanceof Waiting;
  }

  static lotus.api.Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Waiting(var typed) -> lotus.api.Next.of(m.keys(m.keys().waiting(typed)));
      case Edit() ->
          m.keys()
              .file()
              .<lotus.api.Next<Pad.Model, Pad.Msg>>map(f ->
                  lotus.api.Next.of(
                      m,
                      lotus.api.Cmd.<java.nio.file.Path, Pad.Msg>perform(
                          () -> {
                            if (!java.nio.file.Files.exists(f)) {
                              java.nio.file.Files.createDirectories(f.getParent());
                              java.nio.file.Files.writeString(f, TEMPLATE);
                            }
                            return f;
                          },
                          Ready::new)))
              .orElseGet(() ->
                  Toasts.show(
                      m,
                      lotus.kit.Kit.Tone.WARNING,
                      "No key map file here",
                      "This Lotuspad was started without one."));
      case ShowDefaults() -> {
        var file = home().resolveSibling("default-keymap");
        var text =
            "# Lotuspad's default key bindings, for reading: copy a line into your key map file"
                + " (Settings \u25b8 Keymap) to change it.\n"
                + "# This file is written again each time it is opened.\n"
                + render(PadCommands.KEYS);
        yield lotus.api.Next.of(
            m,
            lotus.api.Cmd.<java.nio.file.Path, Pad.Msg>perform(
                () -> {
                  java.nio.file.Files.createDirectories(file.getParent());
                  lotus.agent.AtomicFile.writeString(file, text);
                  return file;
                },
                Ready::new));
      }
      case Ready(var file) ->
          file.fold(
              f ->
                  Pad.update(
                      m.harness(m.harness().dialog(Optional.empty())), new Pad.Open(f, true), env),
              err ->
                  Toasts.show(m, lotus.kit.Kit.Tone.ERROR, "Could not make the key map file", err));
    };
  }

  /**
   * After a save of {@code file} with {@code text}: when it is the key map file, its rules apply
   * from now on and a notification says how it went. The menu bar shows the new keys after a
   * restart.
   */
  static lotus.api.Next<Pad.Model, Pad.Msg> saved(Pad.Model m, Path file, CharSequence text) {
    if (m.keys()
        .file()
        .filter(f -> f.toAbsolutePath().normalize().equals(file.toAbsolutePath().normalize()))
        .isEmpty()) {
      return lotus.api.Next.of(m);
    }
    var read = read(m.keys().file(), text.toString(), Platform.current());
    var next = m.keys(read);
    int rules = read.keys().rules().size();
    return read.problems().isEmpty()
        ? Toasts.show(
            next,
            lotus.kit.Kit.Tone.SUCCESS,
            "Key map applied",
            rules == 1 ? "1 rule over the " + "defaults." : rules + " rules over the defaults.")
        : Toasts.show(
            next,
            lotus.kit.Kit.Tone.WARNING,
            read.problems().size() == 1
                ? "1 problem in the key map"
                : read.problems().size() + " problems in the key map",
            String.join("\n", read.problems()));
  }

  /** The keys read from {@code text} in {@code file}, with their problems on {@code platform}. */
  static UserKeys read(Optional<Path> file, String text, Platform platform) {
    return parse(text)
        .fold(
            keys -> new UserKeys(file, keys, problems(keys, platform)),
            err -> new UserKeys(file, Keymap.empty(), List.of(err.split("\n"))));
  }

  /** The user's keys and the defaults laid under them, as {@link #merged} last worked them out. */
  private record Merged(Keymap keys, Keymap merged) {}

  /** The last merge: the user's keys change only when their file does, and every frame asks. */
  private static volatile Merged last = new Merged(null, null);

  /** The defaults with these keys laid over them; the same instance while the keys are. */
  Keymap merged() {
    var held = last;
    if (held.keys() != keys) {
      held = new Merged(keys, PadCommands.KEYS.then(keys));
      last = held;
    }
    return held.merged();
  }

  /** What reads but cannot work in {@code user}, laid over the defaults, on {@code platform}. */
  static List<String> problems(Keymap user, Platform platform) {
    if (user.rules().isEmpty()) {
      return List.of();
    }
    var before =
        new java.util.HashSet<>(
            PadCommands.REGISTRY.problems(PadCommands.KEYS, PadCommands.MENU_BAR, platform));
    return PadCommands.REGISTRY
        .problems(PadCommands.KEYS.then(user), PadCommands.MENU_BAR, platform)
        .stream()
        .filter(p -> !before.contains(p))
        .toList(); // only what the user's rules cause
  }

  /** The rules {@code text} writes, or every line it cannot read, numbered. Pure; never throws. */
  static Result<Keymap> parse(String text) {
    var rules = new ArrayList<Keymap.Rule>();
    var errors = new ArrayList<String>();
    var context = Keymap.Context.APP;
    var lines = text.split("\r\n|\r|\n", -1);
    for (int i = 0; i < lines.length; i++) {
      var line = lines[i].strip();
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }
      try {
        if (line.startsWith("[") && line.endsWith("]")) {
          context = new Keymap.Context(line.substring(1, line.length() - 1).strip());
          continue;
        }
        int eq = line.lastIndexOf('=');
        if (eq <= 0) {
          throw new IllegalArgumentException(
              "write keys = command, or keys = - to take a key away");
        }
        var keys = Keymap.Keys.parse(line.substring(0, eq).strip());
        var command = line.substring(eq + 1).strip();
        rules.add(
            command.equals("-")
                ? new Keymap.Unbind(context, keys)
                : new Keymap.Bind(context, keys, Command.Id.of(command)));
      } catch (IllegalArgumentException e) {
        errors.add("line " + (i + 1) + ": " + e.getMessage());
      }
    }
    if (errors.isEmpty()) {
      try {
        return Result.ok(Keymap.of(rules));
      } catch (IllegalArgumentException e) { // the same keys twice in one context
        errors.add(e.getMessage());
      }
    }
    return Result.err(String.join("\n", errors));
  }

  /** {@code keys} as the file writes them: a section each time the context changes. Pure. */
  static String render(Keymap keys) {
    var out = new StringBuilder();
    Keymap.Context context = null;
    for (var r : keys.rules()) {
      if (!r.context().equals(context)) {
        context = r.context();
        out.append('[').append(context.name()).append("]\n");
      }
      out.append(r.keys())
          .append(" = ")
          .append(
              switch (r) {
                case Keymap.Bind b -> b.command().value();
                case Keymap.Unbind _ -> "-";
              })
          .append('\n');
    }
    return out.toString();
  }
}
