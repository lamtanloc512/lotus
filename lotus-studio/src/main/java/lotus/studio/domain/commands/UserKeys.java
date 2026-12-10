package lotus.studio.domain.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Result;

/**
 * The user's key map: the {@code keymap} file in Lotus Studio's folder, laid over the defaults as
 * {@code StudioCommands.keys(platform).then(keys)}. Value type.
 *
 * <p>The file is text, one rule per line, in sections by context:
 *
 * <pre>
 * # a comment
 * [app]
 * mod-shift-p = view.command-palette
 * mod-k mod-s = file.save
 * mod-w = -
 * </pre>
 *
 * Lines before the first section are in {@code app}. A rule binds keys (strokes separated by
 * spaces) to a command id; {@code -} unbinds them. {@link #parse} reads it purely, never throwing
 * (law: {@code parse(render(k))} is {@code k}); {@link #problems} names what reads but cannot work:
 * unknown commands and conflicts. A key map with problems still applies; a file that does not read
 * leaves the defaults alone.
 *
 * @param file where the file is, empty when none was read
 * @param keys the user's rules, empty when there are none or the file does not read
 * @param problems what is wrong with the file, one line each, empty when nothing is
 */
public record UserKeys(Optional<Path> file, Keymap keys, List<String> problems) {

  /** No file and no rules: the defaults alone. */
  public static final UserKeys NONE = new UserKeys(Optional.empty(), Keymap.empty(), List.of());

  public UserKeys {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(keys, "keys");
    problems = List.copyOf(problems);
  }

  /** The keys read from {@code text} in {@code file}, with their problems on {@code platform}. */
  public static UserKeys read(Optional<Path> file, String text, Platform platform) {
    return parse(text)
        .fold(
            keys -> new UserKeys(file, keys, problems(keys, platform)),
            err -> new UserKeys(file, Keymap.empty(), List.of(err.split("\n"))));
  }

  /** What reads but cannot work in {@code user}, laid over the defaults, on {@code platform}. */
  public static List<String> problems(Keymap user, Platform platform) {
    if (user.rules().isEmpty()) {
      return List.of();
    }
    var defaults = StudioCommands.keys(platform);
    var before = new HashSet<>(StudioCommands.REGISTRY.problems(defaults, platform));
    return StudioCommands.REGISTRY.problems(defaults.then(user), platform).stream()
        .filter(p -> !before.contains(p))
        .toList();
  }

  /** The rules {@code text} writes, or every line it cannot read, numbered. Pure; never throws. */
  public static Result<Keymap> parse(String text) {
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
      } catch (IllegalArgumentException e) {
        errors.add(e.getMessage());
      }
    }
    return Result.err(String.join("\n", errors));
  }

  /** What a new key map file holds: how to write one, and a few rules to copy. */
  public static final String TEMPLATE =
      """
      # Lotus Studio's key map: your keys over the defaults. Saving this file applies it.
      # One rule a line: keys = command, where keys are strokes separated by spaces (mod is Command on
      # macOS and Ctrl elsewhere; ctrl, alt, shift, cmd; two strokes make a sequence) and command is an id from the command palette's
      # list (Show Commands). "= -" takes a default key away. Rules before any [context] are in [app].
      #
      # [app]
      # mod-shift-p = view.command-palette
      # mod-k mod-f = code.format-selection
      # mod-b = -
      """;

  /**
   * The default key bindings on {@code platform} as a file to read: a header saying how to change
   * one, then every rule ({@link #render}).
   */
  public static String defaults(Platform platform) {
    return "# Lotus Studio's default key bindings, for reading: copy a line into your key map file"
        + " (Settings \u25b8 Keymap) to change it.\n"
        + "# This file is written again each time it is opened.\n"
        + render(StudioCommands.keys(platform));
  }

  /** {@code keys} as the file writes them: a section each time the context changes. Pure. */
  public static String render(Keymap keys) {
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
                case Keymap.Unbind u -> "-";
              })
          .append('\n');
    }
    return out.toString();
  }
}
