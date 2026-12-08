package lotus.pad.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.pad.files.JavaKinds.Kind;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link JavaKinds#of}: what a Java or Kotlin file's head declares. */
class JavaKindsLawsTest {

  /** A declaration of a kind in a language, with the words before its name. */
  record Decl(Kind kind, boolean kotlin, String words) {
    String render(String name) {
      return words + " " + name + (kind == Kind.RECORD ? "(int a)" : "") + " {\n}\n";
    }

    String file(String name) {
      return name + (kotlin ? ".kt" : ".java");
    }
  }

  private static final List<Decl> DECLS =
      List.of(
          new Decl(Kind.CLASS, false, "public final class"),
          new Decl(Kind.CLASS, false, "class"),
          new Decl(Kind.ABSTRACT_CLASS, false, "public abstract class"),
          new Decl(Kind.ABSTRACT_CLASS, false, "abstract sealed class"),
          new Decl(Kind.INTERFACE, false, "public sealed interface"),
          new Decl(Kind.INTERFACE, false, "interface"),
          new Decl(Kind.RECORD, false, "public record"),
          new Decl(Kind.ENUM, false, "enum"),
          new Decl(Kind.ANNOTATION, false, "public @interface"),
          new Decl(Kind.CLASS, true, "data class"),
          new Decl(Kind.CLASS, true, "class"),
          new Decl(Kind.ABSTRACT_CLASS, true, "abstract class"),
          new Decl(Kind.INTERFACE, true, "fun interface"),
          new Decl(Kind.ENUM, true, "enum class"),
          new Decl(Kind.ANNOTATION, true, "annotation class"),
          new Decl(Kind.OBJECT, true, "object"));

  private static final List<String> NOISE =
      List.of(
          "package a.b;\n",
          "import java.util.List;\n",
          "// class Hidden\n",
          "/* interface Hidden { } */\n",
          "/** A record Doc(int a) of enum Things. */\n",
          "@SuppressWarnings(\"class Hidden\")\n",
          "@RunWith(Other.class)\n",
          "@Ann(value = 'c', text = \"\"\"\n  interface Hidden\n  \"\"\")\n");

  @Provide
  Arbitrary<Decl> decls() {
    return Arbitraries.of(DECLS);
  }

  @Provide
  Arbitrary<String> names() {
    return Combinators.combine(
            Arbitraries.chars().range('A', 'Z'), Arbitraries.strings().alpha().ofMaxLength(10))
        .as((c, s) -> c + s);
  }

  @Provide
  Arbitrary<String> noise() {
    return Arbitraries.of(NOISE).list().ofMaxSize(6).map(l -> String.join("", l));
  }

  @Property
  void aDeclarationAfterAnyNoiseIsReadAsItsKind(
      @ForAll("decls") Decl d, @ForAll("names") String name, @ForAll("noise") String noise) {
    assertThat(JavaKinds.of(d.file(name), noise + d.render(name))).contains(d.kind());
  }

  @Property
  void aDeclarationInACommentOrAStringIsNeverRead(
      @ForAll("decls") Decl d, @ForAll("names") String name, @ForAll("noise") String noise) {
    var hidden =
        "/* " + d.render(name) + " */\n// " + d.words() + " " + name + "\n\"" + d.words() + "\"";
    assertThat(JavaKinds.of(d.file(name), noise + hidden)).isEmpty();
  }

  @Property
  void theDeclarationNamedAsTheFileWins(
      @ForAll("decls") Decl d,
      @ForAll("decls") Decl other,
      @ForAll("names") String name,
      @ForAll("names") String otherName) {
    var o =
        new Decl(other.kind(), d.kotlin(), other.kotlin() == d.kotlin() ? other.words() : "class");
    var text = o.render(otherName + "X") + d.render(name);
    assertThat(JavaKinds.of(d.file(name), text)).contains(d.kind());
  }

  @Property
  void onlyTheHeadIsRead(@ForAll("decls") Decl d, @ForAll("names") String name) {
    var far = " ".repeat(JavaKinds.HEAD) + d.render(name);
    assertThat(JavaKinds.of(d.file(name), far)).isEmpty();
  }

  @Property
  void anyTextGivesAnAnswer(@ForAll String text, @ForAll("names") String name) {
    assertThat(JavaKinds.of(name + ".java", text)).isNotNull();
    assertThat(JavaKinds.of(name + ".kt", text)).isNotNull();
  }

  @Property
  void aFileThatIsNotJavaOrKotlinHasNoKind(@ForAll("decls") Decl d, @ForAll("names") String name) {
    assertThat(JavaKinds.of(name + ".txt", d.render(name))).isEmpty();
  }
}
