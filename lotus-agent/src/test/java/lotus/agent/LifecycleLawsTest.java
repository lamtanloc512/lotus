package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Claude Code's hooks read back as written, combine as a monoid in which a deny wins, map tool
 * inputs both ways, and match tool names as Claude Code does.
 */
class LifecycleLawsTest {

  @Provide
  Arbitrary<List<Lifecycle.Command>> commands() {
    var matcher =
        Arbitraries.of("", "Bash", "Edit|Write", "mcp__db__.*", "^Notebook", "Read, Glob");
    var command = Arbitraries.strings().ofMinLength(1).ofMaxLength(20).filter(s -> !s.isBlank());
    return Combinators.combine(
            Arbitraries.of(Lifecycle.Event.class),
            matcher,
            command,
            Arbitraries.integers().between(0, 900))
        .as(Lifecycle.Command::new)
        .list()
        .ofMaxSize(6);
  }

  @Property(tries = 300)
  void theHooksReadBackAsWrittenGroupedByEvent(
      @ForAll("commands") List<Lifecycle.Command> commands) {
    var read = Lifecycle.parse(Lifecycle.render(commands));
    assertThat(read.problems()).isEmpty();
    var grouped = new ArrayList<>(commands);
    grouped.sort(Comparator.comparing(Lifecycle.Command::event));
    assertThat(read.commands()).isEqualTo(grouped);
  }

  @Property(tries = 200)
  void puttingTwiceIsPuttingOnce(
      @ForAll("commands") List<Lifecycle.Command> commands,
      @ForAll("commands") List<Lifecycle.Command> more) {
    var text = Lifecycle.render(commands);
    for (var c : more) {
      text = Lifecycle.put(text, c).orElseThrow();
    }
    var once = text;
    for (var c : more) {
      text = Lifecycle.put(text, c).orElseThrow();
    }
    assertThat(text).isEqualTo(once);
    assertThat(Lifecycle.parse(text).commands()).containsAll(commands).containsAll(more);
  }

  @Property(tries = 200)
  void anEditDropsOnlyWhatItPicksAndKeepsOtherHooks(
      @ForAll("commands") List<Lifecycle.Command> commands) {
    var prompt = "{\"type\": \"prompt\", \"prompt\": \"check it\"}";
    var text =
        "{\"model\": \"x\", \"hooks\": {\"Stop\": [{\"hooks\": ["
            + prompt
            + "]}], \"Notification\": [{\"hooks\": [{\"type\": \"command\", \"command\": \"say\"}]}]}}";
    for (var c : commands) {
      text = Lifecycle.put(text, c).orElseThrow();
    }
    var edited =
        Lifecycle.edit(text, c -> c.event() == Lifecycle.Event.PRE_TOOL_USE, List.of())
            .orElseThrow();
    var left = Lifecycle.parse(edited).commands();
    assertThat(left)
        .containsExactlyInAnyOrderElementsOf(
            commands.stream()
                .filter(c -> c.event() != Lifecycle.Event.PRE_TOOL_USE)
                .distinct()
                .toList());
    assertThat(edited).contains("\"prompt\"", "check it", "Notification", "\"model\"");
  }

  @Provide
  Arbitrary<Lifecycle.Reply> replies() {
    var lines = Arbitraries.strings().alpha().ofMaxLength(4).list().ofMaxSize(2);
    var text = Arbitraries.of("", "a", "b");
    return Combinators.combine(
            Arbitraries.of(Lifecycle.Decision.class),
            lines,
            lines,
            lines,
            Arbitraries.of(true, false),
            text,
            text)
        .as(Lifecycle.Reply::new);
  }

  @Provide
  Arbitrary<List<Lifecycle.Reply>> replyLists() {
    return replies().list().ofMaxSize(5);
  }

  @Property(tries = 500)
  void combiningIsAssociative(
      @ForAll("replies") Lifecycle.Reply a,
      @ForAll("replies") Lifecycle.Reply b,
      @ForAll("replies") Lifecycle.Reply c) {
    assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
  }

  @Property(tries = 300)
  void emptyIsTheIdentity(@ForAll("replies") Lifecycle.Reply a) {
    assertThat(Lifecycle.Reply.EMPTY.combine(a)).isEqualTo(a);
    assertThat(a.combine(Lifecycle.Reply.EMPTY)).isEqualTo(a);
  }

  @Property(tries = 300)
  void aDenyAnywhereIsTheDecision(@ForAll("replyLists") List<Lifecycle.Reply> replies) {
    boolean denied = replies.stream().anyMatch(r -> r.decision() == Lifecycle.Decision.DENY);
    assertThat(Lifecycle.Reply.of(replies).decision() == Lifecycle.Decision.DENY).isEqualTo(denied);
  }

  @Provide
  Arbitrary<String> relative() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(5)
        .list()
        .ofMinSize(1)
        .ofMaxSize(3)
        .map(parts -> String.join("/", parts));
  }

  @Property(tries = 300)
  void lotusInputUndoesToolInput(
      @ForAll("relative") String path,
      @ForAll("tools") String tool,
      @ForAll("relative") String text) {
    var root = Path.of("/work/project");
    var input = new LinkedHashMap<String, Object>();
    input.put("path", path);
    input.put("old_string", text);
    input.put("command", text);
    input.put("timeout", 30);
    var claude = Lifecycle.toolInput(tool, input, root);
    assertThat(Lifecycle.lotusInput(tool, claude, root)).isEqualTo(input);
  }

  @Provide
  Arbitrary<String> tools() {
    return Arbitraries.of(
        "execute",
        "start_background",
        "execute_outside_sandbox",
        "read_file",
        "write_file",
        "edit_file",
        "multi_edit",
        "notebook_edit",
        "list_files",
        "grep_files",
        "web_fetch",
        "web_search",
        "mcp_tool");
  }

  @Property(tries = 300)
  void aListOfNamesMatchesExactlyItsNames(
      @ForAll("names") List<String> names, @ForAll("name") String name) {
    var matcher = String.join("|", names);
    assertThat(Lifecycle.matches(matcher, name)).isEqualTo(names.isEmpty() || names.contains(name));
  }

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.of("Bash", "Edit", "Write", "Read", "mcp__db__query").list().ofMaxSize(3);
  }

  @Provide
  Arbitrary<String> name() {
    return Arbitraries.of("Bash", "Edit", "Write", "Read", "MultiEdit", "mcp__db__query", "Bas");
  }

  @Example
  void claudeCodesNamesAndPaths() {
    var root = Path.of("/work/p");
    assertThat(Lifecycle.toolName("execute", n -> Optional.empty())).isEqualTo("Bash");
    assertThat(Lifecycle.toolName("multi_edit", n -> Optional.empty())).isEqualTo("MultiEdit");
    assertThat(Lifecycle.toolName("query", n -> Optional.of("db"))).isEqualTo("mcp__db__query");
    assertThat(Lifecycle.toolInput("edit_file", Map.of("path", "src/A.java"), root))
        .containsEntry("file_path", root.resolve("src/A.java").toString());
    assertThat(Lifecycle.toolInput("execute", Map.of("command", "ls", "timeout", 5), root))
        .containsEntry("command", "ls")
        .containsEntry("timeout", 5000L);
    assertThat(Lifecycle.toolInput("execute_outside_sandbox", Map.of("command", "ls"), root))
        .containsEntry("dangerouslyDisableSandbox", true);
    assertThat(Lifecycle.toolName("web_search", n -> Optional.empty())).isEqualTo("WebSearch");
    assertThat(Lifecycle.toolInput("web_search", Map.of("query", "jqwik"), root))
        .isEqualTo(Map.of("query", "jqwik"));
    assertThat(Lifecycle.toolName("notebook_edit", n -> Optional.empty()))
        .isEqualTo("NotebookEdit");
    assertThat(
            Lifecycle.toolInput(
                "notebook_edit",
                Map.of(
                    "path",
                    "nb/a.ipynb",
                    "cell_id",
                    "c1",
                    "new_source",
                    "x = 1",
                    "cell_type",
                    "code",
                    "edit_mode",
                    "replace"),
                root))
        .isEqualTo(
            Map.of(
                "notebook_path",
                root.resolve("nb/a.ipynb").toString(),
                "cell_id",
                "c1",
                "new_source",
                "x = 1",
                "cell_type",
                "code",
                "edit_mode",
                "replace"));
    assertThat(Lifecycle.matches("mcp__db__.*", "mcp__db__query")).isTrue();
    assertThat(Lifecycle.matches("mcp__db", "mcp__db__query")).isFalse();
    assertThat(Lifecycle.matches("^Notebook", "NotebookEdit")).isTrue();
    assertThat(Lifecycle.matches("Edit, Write", "Write")).isTrue();
    assertThat(Lifecycle.matches("*", "anything")).isTrue();
  }

  @Example
  void exitCodesAndJsonDecideAsInClaudeCode() {
    var pre = Lifecycle.Event.PRE_TOOL_USE;
    var blocked = Lifecycle.reply(pre, "PreToolUse:Bash", "./no-rm", 2, "", "no rm here\n", "");
    assertThat(blocked.decision()).isEqualTo(Lifecycle.Decision.DENY);
    assertThat(blocked.reason("")).isEqualTo("PreToolUse:Bash hook error: [./no-rm]: no rm here");

    var json =
        """
        {"hookSpecificOutput": {"hookEventName": "PreToolUse", "permissionDecision": "ask",
          "permissionDecisionReason": "touches prod", "additionalContext": "prod is live",
          "updatedInput": {"command": "ls -la"}}, "systemMessage": "careful"}
        """;
    var asked = Lifecycle.reply(pre, "PreToolUse:Bash", "./c", 0, json, "", "");
    assertThat(asked.decision()).isEqualTo(Lifecycle.Decision.ASK);
    assertThat(asked.reasons()).containsExactly("touches prod");
    assertThat(asked.context()).containsExactly("prod is live");
    assertThat(asked.shown()).containsExactly("careful");
    assertThat(Json.object(asked.input()).flatMap(o -> o.text("command"))).contains("ls -la");

    var other = Lifecycle.reply(pre, "PreToolUse:Bash", "./c", 1, "", "oops\nmore", "");
    assertThat(other.decision()).isEqualTo(Lifecycle.Decision.NONE);
    assertThat(other.shown()).containsExactly("PreToolUse:Bash hook error: [./c]: oops");

    var prompt = Lifecycle.Event.USER_PROMPT_SUBMIT;
    assertThat(Lifecycle.reply(prompt, "UserPromptSubmit", "./ctx", 0, "branch main\n", "", ""))
        .extracting(Lifecycle.Reply::context)
        .isEqualTo(List.of("branch main"));
    assertThat(
            Lifecycle.reply(
                    prompt,
                    "UserPromptSubmit",
                    "./ctx",
                    0,
                    "{\"decision\": \"block\", \"reason\": \"no secrets\"}",
                    "",
                    "")
                .decision())
        .isEqualTo(Lifecycle.Decision.DENY);

    var post = Lifecycle.Event.POST_TOOL_USE;
    var feedback = Lifecycle.reply(post, "PostToolUse:Edit", "./lint", 2, "", "line 3", "");
    assertThat(feedback.decision()).isEqualTo(Lifecycle.Decision.NONE);
    assertThat(feedback.context())
        .containsExactly("PostToolUse:Edit hook feedback: [./lint]: line 3");

    var slow = Lifecycle.reply(pre, "PreToolUse:Bash", "./slow", -1, "", "", "did not end");
    assertThat(slow.decision()).isEqualTo(Lifecycle.Decision.NONE);
    assertThat(slow.shown()).containsExactly("PreToolUse:Bash hook error: [./slow]: did not end");

    assertThat(
            Lifecycle.parse("{\"hooks\": {\"PreToolUse\": [{\"hooks\": [{\"type\": \"http\"}]}]}}")
                .problems())
        .containsExactly("hooks.PreToolUse: a \"http\" hook is not run by Lotuspad");
  }
}
