package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The conversation's view state, the clip of long output and where links lead. */
class ChatLawsTest {

  @Property
  void flippingTwiceGivesTheSameChat(@ForAll("keys") String key, @ForAll("keys") String other) {
    var chat = Chat.EMPTY.flip(other);
    assertThat(chat.flip(key).flip(key)).isEqualTo(chat);
    assertThat(chat.unclip(key).unclip(key)).isEqualTo(chat);
  }

  @Property
  void aFlipTurnsAPartFromItsDefault(@ForAll("keys") String key, @ForAll boolean byDefault) {
    assertThat(Chat.EMPTY.open(key, byDefault)).isEqualTo(byDefault);
    assertThat(Chat.EMPTY.flip(key).open(key, byDefault)).isEqualTo(!byDefault);
  }

  @Property
  void foldingTwiceOpensTheSectionAgain(@ForAll Chat.Section section) {
    assertThat(Chat.EMPTY.fold(section).folded()).containsExactly(section);
    assertThat(Chat.EMPTY.fold(section).fold(section)).isEqualTo(Chat.EMPTY);
  }

  @Property
  void theDividerStaysInItsRange(@ForAll float at) {
    var split = Chat.EMPTY.split(at).split();
    assertThat(split).isBetween(Chat.SPLIT_MIN, Chat.SPLIT_MAX);
  }

  /**
   * A card the user never touched is open while its tool works or failed, and closed once it ends
   * well.
   */
  @Property
  void anUntouchedCardFollowsItsTool(@ForAll Session.ToolState state) {
    var tool = new Session.Tool("c", "execute", "{}", "", state, "");
    assertThat(Chat.EMPTY.open(Chat.card("s", "c"), Chat.openByDefault(tool)))
        .isEqualTo(state != Session.ToolState.DONE && state != Session.ToolState.DENIED);
  }

  @Property
  void shortTextIsNotClipped(
      @ForAll @IntRange(min = 1, max = HarnessView.CLIP) int n, @ForAll boolean tail) {
    var text = lines(n);
    assertThat(HarnessView.clip(text, false, tail)).isEqualTo(text);
  }

  @Property
  void longTextKeepsItsHeadOrItsTailAndSaysHowMuchIsLeft(
      @ForAll @IntRange(min = HarnessView.CLIP + 1, max = 300) int n, @ForAll boolean tail) {
    var clipped = HarnessView.clip(lines(n), false, tail).lines().toList();
    assertThat(clipped).hasSize(HarnessView.CLIP + 1);
    int hidden = n - HarnessView.CLIP;
    if (tail) {
      assertThat(clipped.getFirst()).contains(hidden + " more line");
      assertThat(clipped.getLast()).isEqualTo("line " + n);
    } else {
      assertThat(clipped.getFirst()).isEqualTo("line 1");
      assertThat(clipped.getLast()).contains(hidden + " more line");
    }
    assertThat(HarnessView.clip(lines(n), true, tail)).isEqualTo(lines(n));
  }

  @Property
  void anAddressWithASchemeIsKept(@ForAll("words") String host, @ForAll("words") String page) {
    var url = "https://" + host + ".example/" + page;
    assertThat(Harness.chatLink(Path.of("/work"), url)).isEqualTo(url);
  }

  @Property
  void aPathOpensInTheSessionsFolderAtItsLine(
      @ForAll("words") String dir,
      @ForAll("words") String name,
      @ForAll @IntRange(min = 1, max = 9999) int line,
      @ForAll boolean hash) {
    var root = Path.of("/work/project");
    var link =
        Harness.chatLink(root, dir + "/" + name + ".java" + (hash ? "#L" + line : ":" + line));
    assertThat(link).isEqualTo(root.resolve(dir).resolve(name + ".java").toUri() + "#L" + line);
  }

  @Property
  void aRangeOpensAtItsFirstLine(
      @ForAll("words") String name,
      @ForAll @IntRange(min = 1, max = 9999) int line,
      @ForAll @IntRange(min = 1, max = 99) int more,
      @ForAll boolean hash) {
    var root = Path.of("/work/project");
    var range = hash ? "#L" + line + "-L" + (line + more) : ":" + line + "-" + (line + more);
    assertThat(Harness.chatLink(root, name + ".java" + range))
        .isEqualTo(root.resolve(name + ".java").toUri() + "#L" + line);
  }

  @Property
  void aBareNameWithALineOrARangeReadsAsAPath(
      @ForAll("words") String name,
      @ForAll @IntRange(min = 1, max = 9999) int line,
      @ForAll @IntRange(min = 0, max = 99) int more,
      @ForAll boolean hash) {
    var at = hash ? "#L" + line : ":" + line;
    var range = more == 0 ? "" : hash ? "-L" + (line + more) : "-" + (line + more);
    assertThat(Harness.pathLike(name + ".java" + at + range)).isTrue();
  }

  @Property
  void aPercentEncodedPathLeadsWhereThePathDoes(
      @ForAll("words") String dir, @ForAll("words") String name) {
    var root = Path.of("/work/project");
    var written = dir + " " + name + "é.md";
    var encoded = URLEncoder.encode(written, StandardCharsets.UTF_8).replace("+", "%20");
    assertThat(Harness.chatLink(root, encoded)).isEqualTo(Harness.chatLink(root, written));
  }

  @Property
  void aFileAddressWithALineOpensTheFileAtThatLine(
      @ForAll("words") String name,
      @ForAll @IntRange(min = 1, max = 9999) int line,
      @ForAll boolean range) {
    var file = Path.of("/work/project").resolve(name + ".java");
    var link =
        Harness.chatLink(
            Path.of("/x"), file.toUri() + ":" + line + (range ? "-" + (line + 1) : ""));
    assertThat(link).isEqualTo(file.toUri() + "#L" + line);
    assertThat(Harness.filePlace(link)).contains(Map.entry(file, line - 1));
  }

  @Property
  void aLinkInAWorktreeIsLookedForInTheProjectToo(
      @ForAll("words") String dir, @ForAll("words") String name) {
    var project = Path.of("/work/project");
    var worktree = Path.of("/work/project-wt");
    var file = worktree.resolve(dir).resolve(name);
    assertThat(Harness.places(file, worktree, project))
        .containsExactly(file, project.resolve(dir).resolve(name));
    assertThat(Harness.places(file, project, project)).containsExactly(file);
    assertThat(Harness.places(Path.of("/etc/hosts"), worktree, project))
        .containsExactly(Path.of("/etc/hosts"));
  }

  private static String lines(int n) {
    var out = new StringBuilder();
    for (int i = 1; i <= n; i++) {
      out.append(i > 1 ? "\n" : "").append("line ").append(i);
    }
    return out.toString();
  }

  @Provide
  Arbitrary<String> keys() {
    return Arbitraries.strings().alpha().numeric().withChars(':').ofMinLength(1).ofMaxLength(12);
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(10);
  }
}
