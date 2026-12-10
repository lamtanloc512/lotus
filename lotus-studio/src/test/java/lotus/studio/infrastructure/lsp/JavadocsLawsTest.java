package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

class JavadocsLawsTest {

  private static final String LINK = "jdt://contents/java.base/java.lang/String.java?=x";

  /** What jdtls answers for {@code String.isBlank()}, its links shortened. */
  private static final String IS_BLANK =
      """
      ```java
      boolean java.lang.String.isBlank()
      ```

      Returns .`true}if the string is `[empty}or contains
      only](%1$s#1600)[white space}codepoints,
      otherwise](%1$s#11710)`false`

      * **Returns:**
        *\s
      * **Since:**
        * 11
      * **See Also:**
        * [Character.isWhitespace(int)](%1$s#11710)

      Source: *[Java 25 (module: java.base)](%1$s#12)*\
      """
          .formatted(LINK);

  private static final String STRING_SOURCE =
      """
      public final class String {

          /**
           * {@return {@code true} if the string is {@linkplain #isEmpty empty} or contains
           * only {@linkplain Character#isWhitespace(int) white space} codepoints,
           * otherwise {@code false}}
           *
           * @see Character#isWhitespace(int)
           *
           * @since 11
           */
          public boolean isBlank() {
              return indexOfNonWhitespace() == length();
          }
      }
      """;

  @Test
  void isBlanksHoverIsWrittenAgainFromItsComment() {
    assertThat(Javadocs.garbled(IS_BLANK)).isTrue();
    var source = Javadocs.source(IS_BLANK).orElseThrow();
    assertThat(source.uri()).isEqualTo(LINK);
    assertThat(source.line()).isEqualTo(12);

    var mended = Javadocs.mend(IS_BLANK, STRING_SOURCE, source.line()).orElseThrow();

    assertThat(mended)
        .startsWith("```java\nboolean java.lang.String.isBlank()\n```\n")
        .contains(
            "Returns `true` if the string is empty or contains only white space codepoints,"
                + " otherwise `false`.")
        .contains(
            "* **Returns:**\n  * `true` if the string is empty or contains only white space"
                + " codepoints, otherwise `false`\n")
        .contains("* **Since:**\n  * 11")
        .contains("[Character.isWhitespace(int)](" + LINK + "#11710)")
        .endsWith("Source: *[Java 25 (module: java.base)](" + LINK + "#12)*")
        .doesNotContain("}");
  }

  @Test
  void aHoverThatIsWholeIsLeftAlone() {
    var whole =
        """
        ```java
        int java.lang.Object.hashCode()
        ```

        Returns a hash code value for this object.

        * **Returns:**
          * a hash code value for this object

        Source: *[Java 25](%s#106)*\
        """
            .formatted(LINK);
    assertThat(Javadocs.garbled(whole)).isFalse();
    assertThat(Javadocs.mend(whole, STRING_SOURCE, 106)).isEmpty();
  }

  @Test
  void theCommentIsFoundPastAnnotations() {
    var source =
        """
        class A {
          /**
           * Says <b>hi</b> &amp; more.
           * <pre>{@code
           *   if (a < b) {}
           * }</pre>
           * @param x the x
           */
          @Override
          @Deprecated(since = "9")
          void hi(int x) {}
        }
        """;
    var comment = Javadocs.comment(source, 11).orElseThrow();
    assertThat(comment).startsWith("Says <b>hi</b>").endsWith("@param x the x");
    assertThat(Javadocs.markdown(Javadocs.description(comment)))
        .isEqualTo("Says **hi** & more.\n\n```java\n  if (a < b) {}\n\n```");
    assertThat(Javadocs.comment("class A {\n  void hi() {}\n}\n", 2)).isEmpty();
  }

  @Test
  void onlyADocCommentRightAboveTheDeclarationIsItsDoc() {
    var source =
        """
        class A {
          /** The first one. */
          void first() {}

          /* not a doc comment */
          @Override
          public String toString() { return ""; }

          int x; /* trailing */
          void second() {}

          /*
           * A block comment.
           */
          void third() {}
        }
        """;
    assertThat(Javadocs.comment(source, 3))
        .hasValueSatisfying(c -> assertThat(c).contains("The first one."));
    assertThat(Javadocs.comment(source, 7)).isEmpty();
    assertThat(Javadocs.comment(source, 10)).isEmpty();
    assertThat(Javadocs.comment(source, 15)).isEmpty();
  }

  @Property
  void aLessThanSignInProseIsNoTag(@ForAll("plain") String a, @ForAll("plain") String b) {
    var text = a + " a < b and b > c, 1<2 " + b;
    assertThat(Javadocs.markdown(text)).isEqualTo(text.strip().replaceAll("\\s+", " "));
  }

  @Property
  void plainTextComesBackWithItsSpacesCollapsed(@ForAll("plain") String text) {
    assertThat(Javadocs.markdown(text)).isEqualTo(text.strip().replaceAll("\\s+", " "));
  }

  @Property
  void noTagIsLeftOnceItsBracesBalance(@ForAll("tagged") String text) {
    assertThat(Javadocs.markdown(text)).doesNotContain("{@");
  }

  @Property
  void codeComesBackVerbatim(@ForAll("words") String code) {
    assertThat(Javadocs.markdown("see {@code " + code + "} here"))
        .isEqualTo("see `" + code + "` here");
  }

  @Property
  void aHoverWithNoEmptyReturnsIsNeverTouched(@ForAll("plain") String text) {
    var hover = "```java\nvoid a()\n```\n\n" + text + "\n\n* **Returns:**\n  * x\n";
    assertThat(Javadocs.mend(hover, STRING_SOURCE, 12)).isEmpty();
  }

  @Provide
  Arbitrary<String> plain() {
    return Arbitraries.strings()
        .withChars("abcxyz019 .,;:!?()[]-_\n\t")
        .ofMaxLength(60)
        .filter(s -> !s.contains("{") && !s.contains("<") && !s.contains("&"));
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings().withChars("abcxyz019.()[]<>&_").ofMinLength(1).ofMaxLength(20);
  }

  /**
   * Text with tags inside tags; {@code code} and {@code literal} only as leaves, since what they
   * hold is shown as written, tags and all, and a link's reference a plain name.
   */
  @Provide
  Arbitrary<String> tagged() {
    var name = Arbitraries.of("link", "linkplain", "return", "summary");
    var refs = Arbitraries.strings().withChars("abcxyz#.").ofMinLength(1).ofMaxLength(12);
    Arbitrary<String> leaf =
        Arbitraries.oneOf(
            words(),
            Combinators.combine(Arbitraries.of("code", "literal"), words())
                .as((n, w) -> "{@" + n + " " + w + "}"));
    return Arbitraries.recursive(
        () -> leaf,
        inner ->
            Combinators.combine(name, refs, inner, words())
                .as((n, ref, body, tail) ->
                    n.startsWith("link")
                        ? "{@" + n + " " + ref + " " + body + "} " + tail
                        : "{@" + n + " " + body + "} " + tail),
        3);
  }
}
