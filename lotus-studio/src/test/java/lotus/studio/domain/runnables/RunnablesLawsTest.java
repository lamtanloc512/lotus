package lotus.studio.domain.runnables;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What a file can run, found in its text, and the commands that run it. */
class RunnablesLawsTest {

  /** A Java test class: methods, some annotated as tests (by one of the annotations), some not. */
  record Clazz(String name, List<String> methods, List<Boolean> tests, List<String> annotations) {
    String text() {
      var out = new StringBuilder("package app.core;\n\nimport org.junit.jupiter.api.Test;\n\n");
      out.append("/** Says \"class Fake\" in a comment { */\nclass ").append(name).append(" {\n");
      for (int i = 0; i < methods.size(); i++) {
        out.append("\n    // a note with a { brace\n");
        if (tests.get(i)) {
          out.append("    @").append(annotations.get(i)).append('\n');
        }
        out.append("    void ")
            .append(methods.get(i))
            .append("() {\n        var s = \"}\";\n    }\n");
      }
      return out.append("}\n").toString();
    }
  }

  @Provide
  Arbitrary<Clazz> classes() {
    var names = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(2).ofMaxLength(8);
    var methods =
        names
            .map(n -> "m" + n)
            .filter(m -> !m.equals("main"))
            .list()
            .ofMinSize(1)
            .ofMaxSize(8)
            .uniqueElements();
    return methods.flatMap(ms ->
        Combinators.combine(
                names.map(n -> Character.toUpperCase(n.charAt(0)) + n.substring(1) + "Test"),
                Arbitraries.of(true, false).list().ofSize(ms.size()),
                Arbitraries.of("Test", "Example", "Property", "ParameterizedTest")
                    .list()
                    .ofSize(ms.size()))
            .as((n, t, a) -> new Clazz(n, ms, t, a)));
  }

  @Property
  void aJavaClassesTestsAreItsAnnotatedMethodsInOrderWithTheClassAsASuite(
      @ForAll("classes") Clazz c) {
    var found = Runnables.find("Java", c.text());
    var expected = new ArrayList<String>();
    for (int i = 0; i < c.methods().size(); i++) {
      if (c.tests().get(i)) {
        expected.add(c.methods().get(i));
      }
    }
    assertThat(
            found.stream()
                .filter(r -> r.kind() == Runnables.Kind.TEST)
                .map(Runnables.Runnable::name))
        .containsExactlyElementsOf(expected);
    var suites = found.stream().filter(r -> r.kind() == Runnables.Kind.SUITE).toList();
    assertThat(suites).hasSize(expected.isEmpty() ? 0 : 1);
    assertThat(found)
        .allSatisfy(r -> {
          assertThat(r.pkg()).isEqualTo("app.core");
          assertThat(r.owner()).isEqualTo(c.name());
        });
  }

  @Property
  void everyRunnablesLineHoldsItsName(@ForAll("classes") Clazz c) {
    var lines = c.text().split("\n", -1);
    assertThat(Runnables.find("Java", c.text()))
        .allSatisfy(r -> assertThat(lines[r.line()]).contains(r.name()));
  }

  @Property
  void aMavenTestCommandNamesTheClassAndMethodQuoted(@ForAll("classes") Clazz c) {
    var root = Path.of("/work/repo");
    var file = root.resolve("core/src/test/java/app/core/" + c.name() + ".java");
    var p =
        new Runnables.Project(root, Runnables.Build.MAVEN, root, root.resolve("core"), true, "");
    for (var r : Runnables.find("Java", c.text())) {
      var plan = Runnables.plan("Java", file, r, p).orElseThrow();
      assertThat(plan.folder()).isEqualTo(root);
      assertThat(plan.line())
          .startsWith("./mvnw -q -pl core -am test ")
          .contains(
              "-Dtest=" + c.name() + (r.kind() == Runnables.Kind.TEST ? "#" + r.name() : " "));
    }
  }

  @Example
  void aVoidMainInATestClassIsAMainNotATest() {
    var text =
        """
        package app.core;

        class AaTest {
            @Test
            void mab() {}

            void main() {}
        }
        """;
    assertThat(Runnables.find("Java", text))
        .extracting(Runnables.Runnable::kind)
        .containsExactly(Runnables.Kind.SUITE, Runnables.Kind.TEST, Runnables.Kind.MAIN);
  }

  @Example
  void javaMainsStaticOrNotAndAMavenRunUsesExec() {
    var text =
        """
        package app;

        public class Hello {
            public static void main(String[] args) {
            }
        }
        """;
    var found = Runnables.find("Java", text);
    assertThat(found)
        .singleElement()
        .satisfies(r -> {
          assertThat(r.kind()).isEqualTo(Runnables.Kind.MAIN);
          assertThat(r.line()).isEqualTo(3);
        });
    assertThat(Runnables.find("Java", "void main() {\n    IO.println(\"hi\");\n}\n"))
        .extracting(Runnables.Runnable::kind)
        .containsExactly(Runnables.Kind.MAIN);
    var root = Path.of("/r");
    var maven = new Runnables.Project(root, Runnables.Build.MAVEN, root, root, false, "");
    assertThat(
            Runnables.plan(
                    "Java", root.resolve("src/main/java/app/Hello.java"), found.getFirst(), maven)
                .orElseThrow()
                .line())
        .isEqualTo("mvn -q compile && mvn -q exec:java -Dexec.mainClass=app.Hello");
    var none = new Runnables.Project(root, Runnables.Build.NONE, root, root, false, "");
    assertThat(
            Runnables.plan("Java", root.resolve("Hello.java"), found.getFirst(), none)
                .orElseThrow()
                .line())
        .isEqualTo("java Hello.java");
    var test = new Runnables.Runnable(0, Runnables.Kind.TEST, "works", "HelloTest", "app");
    assertThat(Runnables.plan("Java", root.resolve("HelloTest.java"), test, none)).isEmpty();
  }

  @Example
  void gradleRunsATestByItsFullName() {
    var root = Path.of("/g");
    var p =
        new Runnables.Project(root, Runnables.Build.GRADLE, root, root.resolve("app"), true, "");
    var test = new Runnables.Runnable(4, Runnables.Kind.TEST, "adds", "MathTest", "calc");
    assertThat(
            Runnables.plan("Java", root.resolve("app/src/test/java/calc/MathTest.java"), test, p)
                .orElseThrow()
                .line())
        .isEqualTo("./gradlew :app:test --tests calc.MathTest.adds");
  }

  @Example
  void otherLanguagesFindTheirEntryPointsAndTests() {
    assertThat(
            Runnables.find(
                "Python",
                """
                import unittest

                class TestMath(unittest.TestCase):
                    def test_adds(self):
                        pass

                def test_free():
                    pass

                if __name__ == "__main__":
                    main()
                """))
        .extracting(r -> r.kind() + " " + r.name() + " " + r.owner())
        .containsExactly(
            "SUITE TestMath TestMath", "TEST test_adds TestMath", "TEST test_free ", "MAIN main ");
    assertThat(
            Runnables.find(
                "Go", "package main\n\nfunc main() {\n}\n\nfunc TestAdd(t *testing.T) {\n}\n"))
        .extracting(Runnables.Runnable::name)
        .containsExactly("main", "TestAdd");
    assertThat(Runnables.find("Go", "package lib\n\nfunc main() {\n}\n")).isEmpty();
    assertThat(
            Runnables.find(
                "Rust",
                "fn main() {}\n\n#[test]\nfn adds() {}\n\n#[tokio::test]\nasync fn waits() {}\n"))
        .extracting(Runnables.Runnable::name)
        .containsExactly("main", "adds", "waits");
    assertThat(
            Runnables.find(
                "TypeScript", "describe('math', () => {\n  it(\"adds up\", () => {});\n});\n"))
        .extracting(r -> r.kind() + " " + r.name())
        .containsExactly("SUITE math", "TEST adds up");
    assertThat(
            Runnables.find(
                "Kotlin",
                "package k\n\n"
                    + "fun main() {\n"
                    + "}\n\n"
                    + "class T {\n"
                    + "    @Test\n"
                    + "    fun `adds two`() {}\n"
                    + "}\n"))
        .extracting(Runnables.Runnable::name)
        .containsExactly("main", "T", "adds two");
    assertThat(Runnables.find("Markdown", "fn main() {}")).isEmpty();
  }

  @Example
  void otherLanguagesPlans() {
    var root = Path.of("/p");
    var plain = new Runnables.Project(root, Runnables.Build.NONE, root, root, false, "");
    var inClass = new Runnables.Runnable(3, Runnables.Kind.TEST, "test_adds", "TestMath", "");
    assertThat(
            Runnables.plan("Python", root.resolve("tests/test_math.py"), inClass, plain)
                .orElseThrow()
                .line())
        .isEqualTo("python3 -m pytest tests/test_math.py::TestMath::test_adds");
    var go = new Runnables.Project(root, Runnables.Build.GO, root, root, false, "");
    var goTest = new Runnables.Runnable(5, Runnables.Kind.TEST, "TestAdd", "", "calc");
    assertThat(
            Runnables.plan("Go", root.resolve("calc/add_test.go"), goTest, go).orElseThrow().line())
        .isEqualTo("go test -run '^TestAdd$' ./calc");
    var cargo = new Runnables.Project(root, Runnables.Build.CARGO, root, root, false, "");
    var main = new Runnables.Runnable(0, Runnables.Kind.MAIN, "main", "", "");
    assertThat(
            Runnables.plan("Rust", root.resolve("src/bin/tool.rs"), main, cargo)
                .orElseThrow()
                .line())
        .isEqualTo("cargo run --bin tool");
    var node =
        new Runnables.Project(
            root,
            Runnables.Build.NODE,
            root,
            root,
            false,
            "{\"devDependencies\":{\"vitest\":\"1\"}}");
    var jsTest = new Runnables.Runnable(1, Runnables.Kind.TEST, "adds up", "", "");
    assertThat(
            Runnables.plan("TypeScript", root.resolve("src/math.test.ts"), jsTest, node)
                .orElseThrow()
                .line())
        .isEqualTo("npx vitest run src/math.test.ts -t 'adds up'");
  }
}
