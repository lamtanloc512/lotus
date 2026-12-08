package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.Session;
import lotus.api.Indent;
import lotus.api.Syntax;
import lotus.git.Git;
import lotus.kit.Spinners;
import lotus.pad.syntax.Languages;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

/** The pure parts behind the Version Control, AI and Agent pages' settings, and their laws. */
class GitAiSettingsLawsTest {

  // ---- inline blame
  // ---------------------------------------------------------------------------------

  /** Law: the gap is at least the padding, and the blame starts at the least column or after it. */
  @Property
  void theBlameKeepsItsPaddingAndReachesItsColumn(
      @ForAll @IntRange(max = 300) int width,
      @ForAll @IntRange(min = 1, max = 40) int padding,
      @ForAll @IntRange(max = 240) int least) {
    int gap = Blame.gap(width, padding, least);
    assertThat(gap).isGreaterThanOrEqualTo(padding);
    assertThat(width + gap).isGreaterThanOrEqualTo(least);
    assertThat(gap == padding || width + gap == least).as("no more than either asks").isTrue();
  }

  /**
   * Law: a line without tabs takes a column a character; a tab ends on a stop of the indent's
   * width.
   */
  @Property
  void columnsCountTabsToTheirStop(
      @ForAll("line") String line, @ForAll @IntRange(min = 1, max = 8) int unit) {
    var indent = Indent.spaces(unit);
    int cols = Blame.columns(line, indent);
    if (line.indexOf('\t') < 0) {
      assertThat(cols).isEqualTo(line.length());
    } else {
      assertThat(Blame.columns(line.substring(0, line.lastIndexOf('\t') + 1), indent) % unit)
          .isZero();
    }
    assertThat(Blame.columns(line + "x", indent)).isEqualTo(cols + 1);
  }

  @Provide
  Arbitrary<String> line() {
    return Arbitraries.strings().withChars("ab \t").ofMaxLength(30);
  }

  /**
   * Law: time ago is "just now" under a minute, else the largest whole unit that fits, never more
   * than the time.
   */
  @Property
  void timeAgoIsTheLargestWholeUnit(@ForAll @LongRange(max = 400_000_000L) long seconds) {
    var now = Instant.ofEpochSecond(4_000_000_000L);
    var ago = Blame.ago(now.minusSeconds(seconds), now);
    if (seconds < 60) {
      assertThat(ago).isEqualTo("just now");
      return;
    }
    var m = Pattern.compile("(\\d+) (year|month|week|day|hour|minute)s? ago").matcher(ago);
    assertThat(m.matches()).as(ago).isTrue();
    long n = Long.parseLong(m.group(1));
    long unit =
        switch (m.group(2)) {
          case "year" -> 365L * 86_400;
          case "month" -> 30L * 86_400;
          case "week" -> 7L * 86_400;
          case "day" -> 86_400;
          case "hour" -> 3_600;
          default -> 60;
        };
    assertThat(n).isEqualTo(seconds / unit).isPositive();
    assertThat(ago.endsWith("s ago")).isEqualTo(n != 1);
  }

  @Example
  void aTimeInTheFutureIsJustNow() {
    var now = Instant.ofEpochSecond(1_000);
    assertThat(Blame.ago(now.plusSeconds(500), now)).isEqualTo("just now");
  }

  @Provide
  Arbitrary<Git.Commit> commit() {
    var name = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(12);
    var time = Arbitraries.longs().between(0, 4_000_000_000L).map(Instant::ofEpochSecond);
    var summary = Arbitraries.strings().withCharRange(' ', '~').ofMaxLength(90);
    return Combinators.combine(name, time, summary)
        .as((n, t, s) -> new Git.Commit("a".repeat(40), n, "a@b.c", t, s));
  }

  /**
   * Law: with the summary the label is the one blame always showed; without it, the author and the
   * date alone.
   */
  @Property
  void theSummaryIsAllTheSettingTakesAway(@ForAll("commit") Git.Commit c) {
    assertThat(Blame.label(c, true, Optional.empty())).isEqualTo(Blame.label(c));
    assertThat(Blame.label(c, false, Optional.empty()))
        .isEqualTo(c.author() + ", " + FileGit.date(c.time()));
    var now = c.time().plusSeconds(3 * 86_400);
    assertThat(Blame.label(c, false, Optional.of(now))).isEqualTo(c.author() + ", 3 days ago");
  }

  // ---- edit prediction
  // ---------------------------------------------------------------------------------

  private static final Syntax JAVA = Languages.of("A.java").syntax(true);

  @Provide
  Arbitrary<String> code() {
    return Arbitraries.strings().withChars("abc (){};=+ ").ofMaxLength(20);
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings().withChars("abc '\"/*\\ ").ofMaxLength(20);
  }

  /**
   * Law: code is code; after a line comment's token anything is a comment; after an open quote, a
   * string.
   */
  @Property
  void theScopeOfALineEnd(
      @ForAll("code") String code, @ForAll("words") String rest, @ForAll("code") String inside) {
    assertThat(Predict.scope(code, code.length(), JAVA)).isEqualTo(Predict.Scope.CODE);
    var commented = code + "// " + rest;
    assertThat(Predict.scope(commented, commented.length(), JAVA)).isEqualTo(Predict.Scope.COMMENT);
    var open = code + "\"" + inside;
    assertThat(Predict.scope(open, open.length(), JAVA)).isEqualTo(Predict.Scope.STRING);
    var closed = open + "\"";
    assertThat(Predict.scope(closed, closed.length(), JAVA)).isEqualTo(Predict.Scope.CODE);
    var earlier = commented + "\n" + code;
    assertThat(Predict.scope(earlier, earlier.length(), JAVA))
        .as("only the caret's line counts")
        .isEqualTo(Predict.Scope.CODE);
  }

  @Example
  void aCommentTokenInAStringIsNoComment() {
    var text = "String url = \"http://x\"; int a";
    assertThat(Predict.scope(text, text.length(), JAVA)).isEqualTo(Predict.Scope.CODE);
    var escaped = "s = \"a \\\" b";
    assertThat(Predict.scope(escaped, escaped.length(), JAVA)).isEqualTo(Predict.Scope.STRING);
    var css = Syntax.of("{}", "\"'").comment(new Syntax.Comment.Block("/*", "*/"));
    var block = "a { color: red; /* note";
    assertThat(Predict.scope(block, block.length(), css)).isEqualTo(Predict.Scope.COMMENT);
    var shut = "a { /* one */ color";
    assertThat(Predict.scope(shut, shut.length(), css)).isEqualTo(Predict.Scope.CODE);
  }

  @Example
  void secretsAreLeftAloneByDefault() {
    var root = Path.of("/work/app");
    for (var secret :
        List.of(
            ".env",
            ".env.local",
            "config/.env.production",
            "keys/server.pem",
            "a/b/id.key",
            "certs/site.crt",
            ".dev.vars",
            "deploy/secrets.yml")) {
      assertThat(Predict.matches(GitAiSettings.SECRETS, root, root.resolve(secret)))
          .as(secret)
          .isTrue();
    }
    for (var plain : List.of("src/Main.java", "README.md", "environment.ts", "keys.txt")) {
      assertThat(Predict.matches(GitAiSettings.SECRETS, root, root.resolve(plain)))
          .as(plain)
          .isFalse();
    }
    assertThat(Predict.matches("[broken, *.md", root, root.resolve("README.md")))
        .as("a bad glob is skipped")
        .isTrue();
  }

  /** Law: a file whose extension a {@code **}{@code /*.ext} glob names matches it at any depth. */
  @Property
  void aGlobByExtensionMatchesAtAnyDepth(
      @ForAll("names") List<String> folders, @ForAll("names") List<String> name) {
    var root = Path.of("/r");
    var file = root;
    for (var f : folders) {
      file = file.resolve(f);
    }
    file = file.resolve(String.join("", name) + "x.secret");
    assertThat(Predict.matches("**/*.secret", root, file)).isTrue();
    assertThat(Predict.matches("**/*.other", root, file)).isFalse();
  }

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(6)
        .list()
        .ofMaxSize(4);
  }

  @Example
  void theSettingsDecideWherePredictionsAreAsked() {
    var root = Path.of("/work/app");
    var file = root.resolve("A.java");
    var none = Options.NONE;
    assertThat(Predict.allowed(none, root, file, "int a = // x", 12)).isTrue();
    assertThat(Predict.allowed(none, root, root.resolve(".env"), "KEY=", 4)).isFalse();
    var scoped = none.with(GitAiSettings.PREDICT_SCOPES, "comment");
    assertThat(Predict.allowed(scoped, root, file, "int a = // x", 12)).isFalse();
    assertThat(Predict.allowed(scoped, root, file, "s = \"x", 6)).isTrue();
    var strings = none.with(GitAiSettings.PREDICT_SCOPES, "string, comment");
    assertThat(Predict.allowed(strings, root, file, "s = \"x", 6)).isFalse();
    assertThat(Predict.allowed(strings, root, file, "int a", 5)).isTrue();
    var anywhere = none.with(GitAiSettings.PREDICT_GLOBS, "");
    assertThat(Predict.allowed(anywhere, root, root.resolve(".env"), "KEY=", 4)).isTrue();
  }

  // ---- the conversation
  // --------------------------------------------------------------------------------

  @Provide
  Arbitrary<Session.Tool> tool() {
    var names =
        Arbitraries.of(
            "execute",
            "read_file",
            "edit_file",
            "multi_edit",
            "write_file",
            "grep_files",
            "web_fetch",
            "custom");
    var states = Arbitraries.of(Session.ToolState.values());
    return Combinators.combine(names, states)
        .as((n, s) -> new Session.Tool("c", n, "{}", "", s, ""));
  }

  @Provide
  Arbitrary<Chat.Shows> shows() {
    return Combinators.combine(
            Arbitraries.of(true, false),
            Arbitraries.of(true, false),
            Arbitraries.of(GitAiSettings.Thinking.values()))
        .as(Chat.Shows::new);
  }

  /**
   * Law: the settings only open more: what is open by default stays open; the defaults open nothing
   * more; a call still running, waiting or failed is never opened by them.
   */
  @Property
  void theSettingsOnlyOpenFinishedCalls(
      @ForAll("shows") Chat.Shows shows,
      @ForAll("tool") Session.Tool tool,
      @ForAll boolean byDefault) {
    assertThat(shows.tool(tool, true)).isTrue();
    assertThat(Chat.Shows.DEFAULT.tool(tool, byDefault)).isEqualTo(byDefault);
    if (tool.state() != Session.ToolState.DONE) {
      assertThat(shows.tool(tool, byDefault)).isEqualTo(byDefault);
    }
    assertThat(shows.group(List.of(tool), byDefault))
        .isEqualTo(byDefault || shows.tool(tool, false));
  }

  /** Law: thinking open "while new" follows the default; open and closed ignore it. */
  @Property
  void thinkingFollowsItsSetting(@ForAll("shows") Chat.Shows shows, @ForAll boolean newest) {
    assertThat(shows.thought(newest))
        .isEqualTo(
            switch (shows.thinking()) {
              case AUTO -> newest;
              case EXPANDED -> true;
              case COLLAPSED -> false;
            });
  }

  @Example
  void finishedEditsAndCommandsOpenByTheirOwnSwitch() {
    var edit = new Session.Tool("c", "edit_file", "{}", "a", Session.ToolState.DONE, "ok");
    var command = new Session.Tool("c", "execute", "{}", "", Session.ToolState.DONE, "ok");
    var read = new Session.Tool("c", "read_file", "{}", "a", Session.ToolState.DONE, "ok");
    var edits = new Chat.Shows(true, false, GitAiSettings.Thinking.AUTO);
    assertThat(edits.tool(edit, false)).isTrue();
    assertThat(edits.tool(command, false)).isFalse();
    assertThat(edits.tool(read, false)).isFalse();
    var commands = new Chat.Shows(false, true, GitAiSettings.Thinking.AUTO);
    assertThat(commands.tool(command, false)).isTrue();
    assertThat(commands.tool(edit, false)).isFalse();
  }

  @Property
  void theWaitingIconIsTheKindNamedOrTheRing(@ForAll Spinners.Kind kind) {
    var s = Session.start("s", Session.Mode.ASK).ask("go");
    assertThat(GitAiSettings.spinner(kind.name().toLowerCase(Locale.ROOT), s)).hasValue(kind);
    assertThat(GitAiSettings.spinner(GitAiSettings.RING, s)).isEmpty();
    assertThat(GitAiSettings.spinner("no such icon", s)).isEmpty();
  }

  @Property
  void aRandomWaitingIconHoldsThroughATurn(
      @ForAll @IntRange(min = 0, max = 30) int steps,
      @ForAll @IntRange(min = 1, max = 5) int turns) {
    var s = Session.start("session-" + steps + "-" + turns, Session.Mode.ASK);
    for (int i = 0; i < turns; i++) {
      s = s.ask("request " + i);
    }
    var first = GitAiSettings.spinner(GitAiSettings.RANDOM, s);
    assertThat(first).isPresent();
    var items = new ArrayList<>(s.items());
    for (int i = 0; i < steps; i++) {
      items.add(new Session.Reply("b" + i, "word"));
      var later =
          new Session(
              s.id(),
              s.title(),
              items,
              s.phase(),
              s.reply(),
              s.changes(),
              s.mode(),
              s.usage(),
              s.backend());
      assertThat(GitAiSettings.spinner(GitAiSettings.RANDOM, later)).isEqualTo(first);
    }
  }

  @Example
  void randomWaitingIconsChangeBetweenTurnsAndSessions() {
    var seen = new HashSet<Spinners.Kind>();
    for (int i = 0; i < 60; i++) {
      var s = Session.start("session-" + i, Session.Mode.ASK).ask("one").ask("two");
      GitAiSettings.spinner(GitAiSettings.RANDOM, s).ifPresent(seen::add);
    }
    assertThat(seen).hasSizeGreaterThan(4);
    assertThat(Options.NONE.text(GitAiSettings.SPINNER)).isEqualTo(GitAiSettings.SPINNER_DEFAULT);
  }

  @Example
  void theSandboxSettingsReachTheAgent() {
    var fresh = GitAiSettings.agent(Prefs.DEFAULT).sandbox();
    assertThat(fresh.on()).isTrue();
    assertThat(fresh.network()).isTrue();
    assertThat(fresh.folders()).isEmpty();
    var o =
        Prefs.DEFAULT
            .options()
            .with(GitAiSettings.SANDBOX_NETWORK, "false")
            .with(GitAiSettings.SANDBOX_FOLDERS, " ~/.local/bin, /opt/work ,, ");
    var set = GitAiSettings.agent(Prefs.DEFAULT.options(o)).sandbox();
    assertThat(set.network()).isFalse();
    assertThat(set.folders()).containsExactly("~/.local/bin", "/opt/work");
  }
}
