package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.McpStatus;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Item;
import lotus.agent.setup.Origin;
import lotus.api.Insets;
import lotus.api.Platform;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Claude Code's MCP sign-ins as Lotuspad keeps them (ADR 0104): what waits, what a sign-in changes,
 * and the session's card. With {@code LOTUS_SHOTS} set to a folder, the card is drawn there.
 */
class McpSignInsTest {

  static final Path ROOT = Path.of("/work");

  @Provide
  Arbitrary<List<McpStatus>> servers() {
    var one =
        Combinators.combine(
                Arbitraries.of("linear", "figma", "plugin:stripe:stripe", "icm", "claude.ai Gmail"),
                Arbitraries.of(McpStatus.State.class),
                Arbitraries.of("", "refused"))
            .as(McpStatus::new);
    return one.list().ofMaxSize(5).uniqueElements(McpStatus::server);
  }

  @Provide
  Arbitrary<McpStatus> status() {
    return Combinators.combine(
            Arbitraries.of("linear", "figma", "icm"),
            Arbitraries.of(McpStatus.State.class),
            Arbitraries.of("", "refused"))
        .as(McpStatus::new);
  }

  /** Law: what waits in a folder is what Claude Code last said waits there, in its order. */
  @Property
  void whatWaitsIsWhatWasSeen(
      @ForAll("servers") List<McpStatus> before, @ForAll("servers") List<McpStatus> now) {
    var s = McpSignIns.EMPTY.seen(ROOT, before).seen(ROOT, now);
    assertThat(s.waiting(ROOT)).isEqualTo(now.stream().filter(McpStatus::needsSignIn).toList());
    assertThat(s.knows(ROOT)).isTrue();
  }

  static final Path OTHER = Path.of("/elsewhere");

  /**
   * Law: a sign-in's outcome laid on twice is laid on once; it changes how its server stands in its
   * own folder, and no other folder.
   */
  @Property
  void anOutcomeIsIdempotentAndStaysInItsFolder(
      @ForAll("servers") List<McpStatus> servers,
      @ForAll("servers") List<McpStatus> elsewhere,
      @ForAll("status") McpStatus now) {
    var s = McpSignIns.EMPTY.seen(ROOT, servers).seen(OTHER, elsewhere);
    assertThat(s.stands(ROOT, now).stands(ROOT, now)).isEqualTo(s.stands(ROOT, now));
    assertThat(s.stands(ROOT, now).known().get(ROOT))
        .allMatch(x -> !x.server().equals(now.server()) || x.equals(now));
    assertThat(s.stands(ROOT, now).known().get(OTHER)).isEqualTo(elsewhere);
    assertThat(McpSignIns.EMPTY.stands(ROOT, now).knows(ROOT)).isFalse();
  }

  /**
   * Law: a sign-in that ends is neither busy nor cancelled, in its folder alone; cancelling one
   * that does not run changes nothing.
   */
  @Property
  void aSignInThatEndsIsNoLongerBusy(@ForAll("status") McpStatus now) {
    var here = new McpSignIns.At(ROOT, now.server());
    var there = new McpSignIns.At(OTHER, now.server());
    var s = McpSignIns.EMPTY.busy(here, true).busy(there, true).cancel(here);
    assertThat(s.cancelled()).containsExactly(here);
    var ended = s.busy(here, false);
    assertThat(ended.busy()).containsExactly(there);
    assertThat(ended.cancelled()).isEmpty();
    assertThat(ended.cancel(here)).isEqualTo(ended);
  }

  /** Law: what Claude Code says leaves a check that runs running. */
  @Property
  void aSightingLeavesTheCheck(@ForAll("servers") List<McpStatus> servers) {
    assertThat(McpSignIns.EMPTY.checking(ROOT, true).seen(ROOT, servers).checking())
        .containsExactly(ROOT);
  }

  /**
   * Law: a card the user closed stays closed while the same servers wait, and comes back when they
   * change.
   */
  @Property
  void aClosedCardStaysClosedUntilWhatWaitsChanges(
      @ForAll("servers") List<McpStatus> servers, @ForAll("servers") List<McpStatus> next) {
    var closed = McpSignIns.EMPTY.seen(ROOT, servers).dismiss(ROOT);
    assertThat(closed.seen(ROOT, servers).dismissed()).contains(ROOT);
    var waitsBefore = closed.waiting(ROOT);
    var after = closed.seen(ROOT, next);
    assertThat(after.dismissed().contains(ROOT)).isEqualTo(waitsBefore.equals(after.waiting(ROOT)));
  }

  static final Effective.Payload NONE = new Effective.Payload.File(Path.of("/none"));

  @Example
  void aPluginsServerIsFoundUnderClaudeCodesName() {
    var servers =
        List.of(
            new McpStatus("plugin:stripe:stripe", McpStatus.State.NEEDS_AUTH, ""),
            new McpStatus("linear", McpStatus.State.CONNECTED, ""));
    var own = new Effective.Entry(Item.mcp("linear"), Origin.CLAUDE_CODE, "", NONE);
    var plugins = new Effective.Entry(Item.mcp("stripe"), Origin.PLUGIN, "stripe@official", NONE);
    assertThat(McpSignIns.of(servers, own)).contains(servers.get(1));
    assertThat(McpSignIns.of(servers, plugins)).contains(servers.getFirst());
    assertThat(McpSignIns.shown("plugin:stripe:stripe")).isEqualTo("stripe");
    assertThat(McpSignIns.shown("claude.ai Gmail")).isEqualTo("claude.ai Gmail");
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.oneOf(
        Arbitraries.of(
            "linear",
            "claude.ai Gmail",
            "plugin:figma:figma",
            "me@host/x",
            "it's",
            "a \"b\" c",
            "x&y",
            "a\\",
            "x\n./pwn.sh",
            "a\"&calc&\"",
            "%PATH%",
            "a^b!c",
            "-x",
            "--help",
            ""),
        Arbitraries.strings()
            .withChars("ab09 .:-_@/'\"&()^;!$`*?<>|\\%\n\r\t\u0001\u001b\u007fé＂")
            .ofMinLength(0)
            .ofMaxLength(12));
  }

  @Provide
  Arbitrary<Optional<Path>> programs() {
    return Arbitraries.of(
        Optional.empty(),
        Optional.of(Path.of("/opt/homebrew/bin/claude")),
        Optional.of(Path.of("/Users/a b/.local/bin/claude")),
        Optional.of(Path.of("C:/Users/A&B (x)/claude.exe")));
  }

  /**
   * Law: a name is plain exactly when it is not empty, does not start with {@code -}, and holds
   * only ASCII letters, digits and {@code -_.:@/} and space: no control character, and none of what
   * cmd acts on.
   */
  @Property
  void aPlainNameHoldsOnlyTheSafeCharacters(@ForAll("names") String server) {
    boolean safe =
        !server.isEmpty()
            && !server.startsWith("-")
            && server
                .chars()
                .allMatch(
                    c -> c < 128 && Character.isLetterOrDigit(c) || "-_.:@/ ".indexOf(c) >= 0);
    assertThat(McpSignIns.plainName(server)).isEqualTo(safe);
    if (McpSignIns.plainName(server)) {
      assertThat(server.chars())
          .noneMatch(c -> Character.isISOControl(c) || "\"%^!&|<>".indexOf(c) >= 0);
    }
  }

  /**
   * Law: a login line is made exactly for a plain name, and then, read back by the shell's rules
   * (on Windows cmd's own, then the C runtime's), it is the program Lotuspad runs, {@code mcp
   * login} and the server's name, with nothing cmd or the shell would act on.
   */
  @Property
  void theLoginLineReadsBackAsItsWords(
      @ForAll("programs") Optional<Path> program, @ForAll("names") String server) {
    var words = List.of(program.map(Path::toString).orElse("claude"), "mcp", "login", server);
    for (var platform : List.of(Platform.MAC, Platform.LINUX)) {
      var made = McpSignIns.loginCommand(program, server, Map.of("SHELL", "/bin/zsh"), platform);
      assertThat(made.isPresent()).isEqualTo(McpSignIns.plainName(server));
      made.ifPresent(c -> {
        assertThat(c.subList(0, 2)).containsExactly("/bin/zsh", "-lc");
        assertThat(posixArgs(c.get(2))).isEqualTo(words);
      });
    }
    var made = McpSignIns.loginCommand(program, server, Map.of(), Platform.WINDOWS);
    assertThat(made.isPresent()).isEqualTo(McpSignIns.plainName(server));
    made.ifPresent(c -> {
      assertThat(c.subList(0, 4)).containsExactly("cmd.exe", "/d", "/s", "/c");
      assertThat(windowsArgs(cmdLine(c.get(4)))).isEqualTo(words);
    });
  }

  @Example
  void theNamesQaFoundAreRefused() {
    for (var platform : List.of(Platform.MAC, Platform.LINUX, Platform.WINDOWS)) {
      for (var name : List.of("x\n./pwn.sh", "a\"&calc&\"", "x\r\ny", "a%PATH%")) {
        assertThat(McpSignIns.loginCommand(Optional.empty(), name, Map.of(), platform))
            .as(platform + " " + name)
            .isEmpty();
      }
    }
    assertThat(McpSignIns.noTerminal("x\n./pwn.sh", true)).isPresent();
    assertThat(McpSignIns.noTerminal("linear", false)).isPresent();
    assertThat(McpSignIns.noTerminal("linear", true)).isEmpty();
  }

  @Example
  void onWindowsTheLineQuotesAPathAndANameWithSpaces() {
    var c =
        McpSignIns.loginCommand(
                Optional.of(Path.of("C:/Program Files/claude/claude.exe")),
                "claude.ai Gmail",
                Map.of(),
                Platform.WINDOWS)
            .orElseThrow();
    assertThat(c.getLast())
        .isEqualTo("\"\"C:/Program Files/claude/claude.exe\" mcp login \"claude.ai Gmail\"\"");
    assertThat(
            McpSignIns.loginCommand(Optional.empty(), "linear", Map.of(), Platform.WINDOWS)
                .orElseThrow()
                .getLast())
        .isEqualTo("\"claude mcp login linear\"");
    assertThat(
            McpSignIns.loginCommand(
                Optional.of(Path.of("C:/Users/50%/claude.exe")),
                "linear",
                Map.of(),
                Platform.WINDOWS))
        .isEmpty();
  }

  /**
   * What cmd, run as {@code cmd /d /s /c arg}, hands on as the command line: {@code arg} without
   * its first and last quote. Fails on anything cmd would act on: {@code %} and {@code !} anywhere
   * (variables), a control character anywhere (a line's end), and {@code & | < > ( ) ^} outside the
   * quotes cmd sees, which it toggles at every {@code "} with no escape.
   */
  static String cmdLine(String arg) {
    assertThat(arg).startsWith("\"").endsWith("\"");
    var line = arg.substring(1, arg.length() - 1);
    boolean quoted = false;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      assertThat("%!".indexOf(c)).as("%s in %s", c, line).isNegative();
      assertThat(Character.isISOControl(c)).as("a control character in %s", line).isFalse();
      if (c == '"') {
        quoted = !quoted;
      } else if (!quoted) {
        assertThat("&|<>()^".indexOf(c)).as("an unquoted %s in %s", c, line).isNegative();
      }
    }
    return line;
  }

  /**
   * {@code line} split as a POSIX shell reads words escaped with backslashes or put in single
   * quotes; nothing the shell acts on, and no control character, stands bare.
   */
  static List<String> posixArgs(String line) {
    var out = new ArrayList<String>();
    var arg = new StringBuilder();
    boolean any = false;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == '\\' && i + 1 < line.length()) {
        arg.append(line.charAt(++i));
        any = true;
      } else if (c == '\'') {
        int close = line.indexOf('\'', i + 1);
        assertThat(close).as("an unclosed quote in %s", line).isPositive();
        arg.append(line, i + 1, close);
        i = close;
        any = true;
      } else if (c == ' ') {
        if (any) {
          out.add(arg.toString());
          arg.setLength(0);
          any = false;
        }
      } else {
        assertThat("'\"\\$`!&*()[]{}<>|;?~#").doesNotContain(String.valueOf(c));
        assertThat(Character.isISOControl(c)).as("a bare control character in %s", line).isFalse();
        arg.append(c);
        any = true;
      }
    }
    if (any) {
      out.add(arg.toString());
    }
    return out;
  }

  /** {@code line} split as the C runtime on Windows reads a command line. */
  static List<String> windowsArgs(String line) {
    var out = new ArrayList<String>();
    int i = 0;
    int n = line.length();
    while (i < n) {
      while (i < n && line.charAt(i) == ' ') {
        i++;
      }
      if (i >= n) {
        break;
      }
      var arg = new StringBuilder();
      boolean quoted = false;
      while (i < n && (quoted || line.charAt(i) != ' ')) {
        int slashes = 0;
        while (i < n && line.charAt(i) == '\\') {
          slashes++;
          i++;
        }
        if (i < n && line.charAt(i) == '"') {
          arg.append("\\".repeat(slashes / 2));
          if (slashes % 2 == 1) {
            arg.append('"');
          } else {
            quoted = !quoted;
          }
          i++;
        } else {
          arg.append("\\".repeat(slashes));
          if (i < n && (quoted || line.charAt(i) != ' ')) {
            arg.append(line.charAt(i));
            i++;
          }
        }
      }
      out.add(arg.toString());
    }
    return out;
  }

  static Session claude(String id) {
    return Session.apply(
        Session.start(id, Session.Mode.ASK), new AgentEvent.Backend(ClaudeCode.NAME, "c-" + id));
  }

  static final List<McpStatus> WAITING =
      List.of(
          new McpStatus("linear", McpStatus.State.NEEDS_AUTH, ""),
          new McpStatus("plugin:figma:figma", McpStatus.State.NEEDS_AUTH, ""),
          new McpStatus("icm", McpStatus.State.CONNECTED, ""),
          new McpStatus("sentry", McpStatus.State.NEEDS_AUTH, ""),
          new McpStatus("notion", McpStatus.State.NEEDS_AUTH, ""));

  @Example
  void theCardShowsForAClaudeCodeSessionWithServersThatWait() {
    Kit<Pad.Msg> k = Kit.of(Theme.light());
    var s = McpSignIns.EMPTY.seen(ROOT, WAITING);
    assertThat(McpSignIns.card(claude("a"), ROOT, s, k)).isPresent();
    assertThat(McpSignIns.card(Session.start("b", Session.Mode.ASK), ROOT, s, k)).isEmpty();
    assertThat(McpSignIns.card(claude("a"), ROOT, s.dismiss(ROOT), k)).isEmpty();
    assertThat(McpSignIns.card(claude("a"), Path.of("/other"), s, k)).isEmpty();
  }

  @Example
  void drawsTheCardWhenAskedTo() throws IOException {
    var dir = System.getenv("LOTUS_SHOTS");
    if (dir == null || dir.isBlank()) {
      return;
    }
    var out = Files.createDirectories(Path.of(dir));
    for (var theme : List.of(Theme.light(), Theme.dark())) {
      Kit<Pad.Msg> k = Kit.of(theme);
      var s =
          McpSignIns.EMPTY
              .seen(ROOT, WAITING)
              .busy(new McpSignIns.At(ROOT, "plugin:figma:figma"), true);
      var card = McpSignIns.card(claude("a"), ROOT, s, k).orElseThrow();
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var view =
            k.ui().column(card).padding(Insets.all(16)).background(theme.background()).width(760);
        var measured = Layout.measure(view, new Size(792, 260), text);
        var options = new RenderOptions(theme.background(), theme.foreground(), 2);
        Files.write(
            out.resolve("mcp-sign-in" + (theme.darkMode() ? "-dark" : "") + ".png"),
            Snapshot.png(measured, text, options));
        var figma = new McpSignIns.At(ROOT, "plugin:figma:figma");
        var rows =
            k.ui()
                .column(
                    SetupView.claude(k, ROOT, McpSignIns.EMPTY).key("unsaid"),
                    SetupView.claude(k, ROOT, McpSignIns.EMPTY.checking(ROOT, true)).key("check"),
                    SetupView.claude(k, ROOT, s).key("busy"),
                    SetupView.claude(k, ROOT, s.cancel(figma)).key("cancelling"))
                .gap(24)
                .padding(Insets.all(16))
                .background(theme.background())
                .width(760);
        Files.write(
            out.resolve("mcp-sign-in-settings" + (theme.darkMode() ? "-dark" : "") + ".png"),
            Snapshot.png(Layout.measure(rows, new Size(792, 420), text), text, options));
      }
    }
  }
}
