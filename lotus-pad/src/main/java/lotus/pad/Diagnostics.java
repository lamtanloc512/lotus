package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Fault;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Report;
import lotus.core.Watchdog;
import lotus.kit.Kit;

/**
 * What Lotuspad says when something fails where nothing should, and the palette's way to the log: a
 * fault the runtime survived is an error toast with "Copy details"; Open Log shows the log file and
 * Copy Diagnostics puts where the time went and the newest log lines on the clipboard.
 *
 * <p>Pure: the effects are commands through {@link Pad.Env#shell()}.
 */
final class Diagnostics {

  private Diagnostics() {}

  /** Where this machine's packaged app writes its log. */
  static Path log() {
    return log(Platform.current(), System.getenv(), Path.of(System.getProperty("user.home")));
  }

  /**
   * Where the packaged app's standard error goes: macOS {@code ~/Library/Logs/Lotuspad.log} (the
   * launcher in {@code packaging/macos/build-app.sh}), Windows {@code
   * %LOCALAPPDATA%\Lotuspad\lotuspad.log} (the app itself, {@link LogFile}), else {@code
   * $XDG_STATE_HOME/lotuspad/lotuspad.log} (the launcher {@code AppRun}). A variable that is unset
   * or blank falls back to its default under {@code home}. Pure.
   */
  static Path log(Platform platform, Map<String, String> env, Path home) {
    return switch (platform) {
      case MAC -> home.resolve("Library").resolve("Logs").resolve("Lotuspad.log");
      case WINDOWS ->
          folder(env, "LOCALAPPDATA", home.resolve("AppData").resolve("Local"))
              .resolve("Lotuspad")
              .resolve("lotuspad.log");
      case LINUX ->
          folder(env, "XDG_STATE_HOME", home.resolve(".local").resolve("state"))
              .resolve("lotuspad")
              .resolve("lotuspad.log");
    };
  }

  private static Path folder(Map<String, String> env, String name, Path otherwise) {
    var value = env.get(name);
    return value == null || value.isBlank() ? otherwise : Path.of(value);
  }

  sealed interface Msg extends Pad.Msg permits Faulted, OpenLog, CopyAll, Done {}

  /** The runtime survived {@code fault}. */
  record Faulted(Fault fault) implements Msg {}

  /** Show the log file. */
  record OpenLog() implements Msg {}

  /** Put the diagnostics on the clipboard. */
  record CopyAll() implements Msg {}

  /** A command ended; {@code outcome} says how. */
  record Done(String what, Result<Boolean> outcome) implements Msg {}

  static boolean background(Msg msg) {
    return msg instanceof Done || msg instanceof Faulted;
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Faulted(var fault) ->
          Toasts.show(
              m,
              Kit.Tone.ERROR,
              "Something went wrong",
              fault.summary() + ". Lotuspad kept going; the details are in the log.",
              Optional.of(
                  new Toasts.Action(
                      "Copy details", new Menus.Copy(fault.summary() + "\n" + fault.trace()))));
      case OpenLog() ->
          Next.of(
              m,
              Cmd.perform(
                  () -> {
                    var file = log();
                    if (!Files.isRegularFile(file)) {
                      throw new IOException(
                          "there is no log at "
                              + file
                              + "; run from a terminal, Lotuspad writes it to standard error");
                    }
                    env.shell().open(file);
                    return true;
                  },
                  r -> new Done("Open the log", r)));
      case CopyAll() ->
          Next.of(
              m,
              Cmd.perform(
                  () -> {
                    env.shell().copy(text());
                    return true;
                  },
                  r -> new Done("Copy diagnostics", r)));
      case Done(var what, var outcome) ->
          outcome.fold(
              ok ->
                  what.startsWith("Copy")
                      ? Toasts.show(
                          m,
                          Kit.Tone.SUCCESS,
                          "Diagnostics copied",
                          "Where the time went and the newest log lines are on the clipboard.")
                      : Next.of(m),
              err ->
                  Toasts.show(
                      m, Kit.Tone.ERROR, "Could not " + what.toLowerCase(Locale.ROOT), err));
    };
  }

  /**
   * The diagnostics: the runtime, where the UI thread's time went, the newest log lines. Reads the
   * clock.
   */
  static String text() {
    var out =
        new StringBuilder("Lotuspad diagnostics, ")
            .append(LocalDateTime.now().withNano(0))
            .append("\nJava ")
            .append(Runtime.version())
            .append(" on ")
            .append(System.getProperty("os.name"))
            .append(' ')
            .append(System.getProperty("os.version"))
            .append(' ')
            .append(System.getProperty("os.arch"))
            .append("\nMemory: ")
            .append(used())
            .append(" MB used of ")
            .append(Runtime.getRuntime().maxMemory() >> 20)
            .append(" MB\nLog: ")
            .append(log())
            .append("\n\nWhere the UI thread's time went:\n")
            .append(Watchdog.summaryOfCurrent())
            .append("\nNewest log lines:\n");
    var lines = Report.recent();
    for (var line : lines.subList(Math.max(0, lines.size() - 100), lines.size())) {
      out.append(line).append('\n');
    }
    return out.toString();
  }

  private static long used() {
    var rt = Runtime.getRuntime();
    return (rt.totalMemory() - rt.freeMemory()) >> 20;
  }
}
