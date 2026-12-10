package lotus.studio.domain.tasks;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The task runner's laws: package.json's script names read back in order from any JSON around
 * them; a quoted word reads back as itself in a POSIX shell; matching narrows as the query grows
 * and the empty query keeps every task; finding is stable; makefile targets leave out what is not a
 * target.
 */
class TaskRulesTest {

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings()
        .withChars("abcdefghijklmnopqrstuvwxyz:-_ \"\\é")
        .ofMinLength(1)
        .ofMaxLength(10)
        .list()
        .uniqueElements()
        .ofMaxSize(8);
  }

  private static String json(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  @Property
  void scriptNamesReadBackInOrder(@ForAll("names") List<String> names) {
    var scripts = new ArrayList<String>();
    for (var n : names) {
      scripts.add(json(n) + ": " + json("run " + n));
    }
    var pkg =
        "{\n  \"name\": \"x\", \"version\": \"1.0.0\",\n  \"tags\": [1, true, null, {\"a\": []}],\n"
            + "  \"scripts\": {"
            + String.join(",\n    ", scripts)
            + "},\n  \"devDependencies\": {\"vite\": \"^5\"}\n}";
    assertThat(PackageScripts.names(pkg)).isEqualTo(names);
  }

  @Example
  void textThatIsNotAnObjectGivesNoScripts() {
    assertThat(PackageScripts.names("")).isEmpty();
    assertThat(PackageScripts.names("{\"scripts\": {\"a\": \"b\"")).isEmpty();
    assertThat(PackageScripts.names("[1, 2]")).isEmpty();
    assertThat(PackageScripts.names("{\"scripts\": 3}")).isEmpty();
  }

  /** What a POSIX shell reads one word as: quotes removed, a backslash outside them kept next. */
  private static String unquoted(String word) {
    var out = new StringBuilder();
    boolean quoted = false;
    for (int i = 0; i < word.length(); i++) {
      char c = word.charAt(i);
      if (c == '\'') {
        quoted = !quoted;
      } else if (c == '\\' && !quoted) {
        out.append(word.charAt(++i));
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  @Property
  void aQuotedWordReadsBackAsItself(@ForAll String s) {
    var q = TaskRules.quote(s);
    assertThat(unquoted(q)).isEqualTo(s);
    if (!s.isEmpty() && s.matches("[A-Za-z0-9_./:=@%+,-]+")) {
      assertThat(q).isEqualTo(s);
    }
  }

  @Provide
  Arbitrary<List<Task>> tasks() {
    var word = Arbitraries.strings().withCharRange('a', 'f').ofMinLength(1).ofMaxLength(5);
    return word.map(w -> new Task("npm: " + w, "package.json", "npm run " + w, false))
        .list()
        .ofMaxSize(12);
  }

  @Property
  void matchingNarrowsAsTheQueryGrows(
      @ForAll("tasks") List<Task> tasks, @ForAll("query") String query, @ForAll char more) {
    var shorter = TaskRules.matching(tasks, query);
    var longer = TaskRules.matching(tasks, query + more);
    assertThat(shorter).containsAll(longer);
    assertThat(TaskRules.matching(tasks, "")).isEqualTo(tasks);
  }

  @Provide
  Arbitrary<String> query() {
    return Arbitraries.strings().withChars("abcdef ").ofMaxLength(4);
  }

  @Example
  void tasksAreFoundInAStableOrder() {
    var files =
        Map.of(
            "package.json", "{\"scripts\": {\"build\": \"vite\", \"test\": \"vitest\"}}",
            "pnpm-lock.yaml", "",
            "pom.xml", "",
            "mvnw", "",
            "Makefile", "all: app\n\techo hi\n.PHONY: all\n%.o: %.c\nX := 1\napp lib: x\n",
            "go.mod", "");
    var found = TaskRules.find(files);
    assertThat(found).isEqualTo(TaskRules.find(Map.copyOf(files)));
    assertThat(found.stream().map(Task::name).toList())
        .containsExactly(
            "pnpm: build",
            "pnpm: test",
            "mvn: verify",
            "mvn: test",
            "mvn: package",
            "mvn: install",
            "mvn: clean",
            "make: all",
            "make: app",
            "make: lib",
            "go: build",
            "go: test",
            "go: vet");
    assertThat(found.get(2).line()).isEqualTo("./mvnw verify");
    assertThat(TaskRules.tests(found).orElseThrow().name()).isEqualTo("pnpm: test");
  }

  @Property
  void makefileTargetsAreDistinctAndPlain(@ForAll("makefiles") String makefile) {
    var targets = TaskRules.targets(makefile);
    assertThat(new LinkedHashSet<>(targets)).hasSameSizeAs(targets);
    for (var t : targets) {
      assertThat(t).doesNotStartWith(".").doesNotContain("%", "$", "(", " ");
    }
  }

  @Provide
  Arbitrary<String> makefiles() {
    return Arbitraries.of(
            "all: a", ".PHONY: all", "%.o: %.c", "X := 1", "$(OUT): b", "\techo hi", "a b: c")
        .list()
        .ofMaxSize(10)
        .map(lines -> String.join("\n", lines));
  }
}
