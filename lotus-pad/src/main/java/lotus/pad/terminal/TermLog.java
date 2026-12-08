package lotus.pad.terminal;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/**
 * What passes through the terminals, written down to be played back: the program's output, what is
 * sent to it, what an input method composes and each resize, one line per event ({@code <ms>
 * <terminal> out|in|compose|size <data>}, bytes in base64), in {@code
 * ~/Library/Logs/lotuspad-terminals.log} (the home's {@code .lotuspad} elsewhere). On only with
 * {@code -Dlotus.termLog=true}; a failing write turns it off. Engine (OOP): thread-safe, any
 * thread.
 */
public final class TermLog {

  private static final boolean ON = Boolean.getBoolean("lotus.termLog");
  private static final long START = System.nanoTime();
  private static Writer out; // under TermLog.class
  private static boolean failed; // under TermLog.class

  private TermLog() {}

  /** The program of terminal {@code id} wrote {@code bytes}. */
  public static void output(Object id, byte[] bytes, int off, int len) {
    if (ON) {
      line(
          id, "out", Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes, off, off + len)));
    }
  }

  /** {@code bytes} were sent to the program of terminal {@code id}. */
  public static void input(Object id, byte[] bytes) {
    if (ON) {
      line(id, "in", Base64.getEncoder().encodeToString(bytes));
    }
  }

  /** An input method composes {@code text} in terminal {@code id} (empty: it ended). */
  public static void compose(Object id, String text) {
    if (ON) {
      line(
          id, "compose", Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
    }
  }

  /** Terminal {@code id} was resized to {@code columns} by {@code rows}. */
  public static void size(Object id, int columns, int rows) {
    if (ON) {
      line(id, "size", columns + "x" + rows);
    }
  }

  private static synchronized void line(Object id, String kind, String data) {
    if (failed) {
      return;
    }
    try {
      if (out == null) {
        var mac = Path.of(System.getProperty("user.home"), "Library", "Logs");
        var dir =
            Files.isDirectory(mac) ? mac : Path.of(System.getProperty("user.home"), ".lotuspad");
        Files.createDirectories(dir);
        out =
            Files.newBufferedWriter(
                dir.resolve("lotuspad-terminals.log"),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
      }
      out.write(
          String.format(
              Locale.ROOT,
              "%d %s %s %s%n",
              (System.nanoTime() - START) / 1_000_000,
              id,
              kind,
              data));
      out.flush();
    } catch (IOException e) {
      failed = true;
      System.err.println("lotuspad: the terminal log stopped: " + e.getMessage());
    }
  }
}
