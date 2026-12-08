package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lotus.agent.Diff;
import lotus.git.Git;
import lotus.pad.diff.Ribbons;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The review's pure parts: the request its notes make, how a note is kept, and the paths a commit
 * takes.
 */
class ReviewLawsTest {

  @Provide
  Arbitrary<String> source() {
    return Arbitraries.of("alpha", "beta", "gamma", "delta")
        .list()
        .ofMaxSize(12)
        .map(lines -> String.join("\n", lines));
  }

  @Property
  void splitPreservesEachSideAndAlignsContext(
      @ForAll("source") String before, @ForAll("source") String after) {
    var lines = Diff.lines(before, after);
    var rows = Review.split(lines);
    assertThat(rows.stream().flatMap(row -> row.before().stream()))
        .containsExactlyElementsOf(
            lines.stream().filter(l -> l.kind() != Diff.Kind.ADDED).toList());
    assertThat(rows.stream().flatMap(row -> row.after().stream()))
        .containsExactlyElementsOf(
            lines.stream().filter(l -> l.kind() != Diff.Kind.REMOVED).toList());
    for (var row : rows) {
      assertThat(row.before().isPresent() || row.after().isPresent()).isTrue();
      assertThat(row.before().filter(l -> l.kind() == Diff.Kind.SAME))
          .isEqualTo(row.after().filter(l -> l.kind() == Diff.Kind.SAME));
    }
  }

  @Example
  void replacementsPairBeforeAnUnevenRunLeavesABlank() {
    var lines = Diff.lines("old one\nold two\ncontext", "new one\ncontext");
    var rows = Review.split(lines);
    assertThat(rows).hasSize(3);
    assertThat(rows.getFirst().before().map(Diff.Line::text)).contains("old one");
    assertThat(rows.getFirst().after().map(Diff.Line::text)).contains("new one");
    assertThat(rows.get(1).before().map(Diff.Line::text)).contains("old two");
    assertThat(rows.get(1).after()).isEmpty();
  }

  @Provide
  Arbitrary<Review.Note> note() {
    var path = Arbitraries.of("A.java", "src/B.java", "src/c/D.kt", "README.md");
    var line = Arbitraries.integers().between(1, 400);
    var quote = Arbitraries.strings().withCharRange(' ', '~').ofMaxLength(30);
    var text = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(20);
    return Combinators.combine(path, line, Arbitraries.of(true, false), quote, text)
        .as(Review.Note::new);
  }

  @Provide
  Arbitrary<List<Review.Note>> notes() {
    return note()
        .list()
        .ofMinSize(1)
        .ofMaxSize(8)
        .map(l -> {
          var kept = List.<Review.Note>of();
          for (var n : l) {
            kept = Review.saved(kept, n);
          }
          return kept;
        });
  }

  /** Law: the request names every note's place and says its comment, in the notes' order. */
  @Property
  void theRequestHasEveryNoteInOrder(@ForAll("notes") List<Review.Note> notes) {
    var request = Review.request(notes);
    int from = 0;
    for (var n : notes.stream().sorted(Review.Note.ORDER).toList()) {
      var block =
          "\n" + Review.place(n) + "\n> " + n.quote().strip() + "\n" + n.text().strip() + "\n";
      int at = request.indexOf(block, from);
      assertThat(at).as("%s after %d in %s", n, from, request).isGreaterThanOrEqualTo(from);
      from = at + block.length() - 1;
    }
  }

  /**
   * Law: saving a note keeps one note per line, in order, the saved one among them and every other
   * line's.
   */
  @Property
  void savingKeepsOneNotePerLine(
      @ForAll("notes") List<Review.Note> notes, @ForAll("note") Review.Note note) {
    var saved = Review.saved(notes, note);
    assertThat(saved).contains(note);
    assertThat(saved).isSortedAccordingTo(Review.Note.ORDER);
    for (int i = 0; i < saved.size(); i++) {
      for (int j = i + 1; j < saved.size(); j++) {
        assertThat(saved.get(i).sameLine(saved.get(j))).isFalse();
      }
    }
    assertThat(saved).containsAll(notes.stream().filter(n -> !n.sameLine(note)).toList());
  }

  @Provide
  Arbitrary<List<String>> files() {
    return Arbitraries.of(
            "a.txt",
            "src/A.java",
            "src/b/B.java",
            "new/x.txt",
            "new/y/z.txt",
            "../out.txt",
            "docs/r.md")
        .set()
        .ofMaxSize(6)
        .map(s -> List.copyOf(s));
  }

  /**
   * Law: each path a commit takes is one of the session's and one git lists (itself, or its
   * untracked folder).
   */
  @Property
  void aCommitTakesOnlyPathsBothTheSessionAndGitKnow(
      @ForAll("files") List<String> changed,
      @ForAll("files") List<String> listed,
      @ForAll boolean inSub) {
    var top = Path.of("/repo");
    var folder = inSub ? top.resolve("app") : top; // a session may work in a folder under the top
    var entries = new ArrayList<Git.Entry>();
    for (var l : listed) {
      if (!l.startsWith("..")) {
        entries.add(l.startsWith("new/") ? new Git.Untracked("new/") : new Git.Untracked(l));
      }
    }
    var status = new Git.Status(new Git.Head("", "main", "", 0, 0), entries);
    var paths = Review.paths(folder, top, changed, status);
    var known =
        changed.stream()
            .map(c -> top.relativize(folder.resolve(c).normalize()).toString())
            .toList();
    var listedPaths = entries.stream().map(Git.Entry::path).toList();
    for (var p : paths) {
      assertThat(known).contains(p);
      assertThat(
              listedPaths.stream().anyMatch(l -> l.equals(p) || l.endsWith("/") && p.startsWith(l)))
          .isTrue();
      assertThat(p).doesNotStartWith("..");
    }
    assertThat(paths).doesNotHaveDuplicates().isSorted();
  }

  @Example
  void aCommitOfASessionInASubfolderNamesItsFilesFromTheTop() {
    var status =
        new Git.Status(
            new Git.Head("", "topic", "", 0, 0),
            List.of(
                new Git.Changed("app/A.java", Git.Change.UNMODIFIED, Git.Change.MODIFIED),
                new Git.Untracked("app/gen/"),
                new Git.Changed("other.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED)));
    assertThat(
            Review.paths(
                Path.of("/repo/app"),
                Path.of("/repo"),
                List.of("A.java", "gen/x.txt", "Gone.java"),
                status))
        .containsExactly("app/A.java", "app/gen/x.txt");
  }

  @Example
  void theModelsMessageLosesItsFenceAndQuotes() {
    assertThat(Review.message("```\nFix the greeting\n\nIt said old.\n```"))
        .isEqualTo("Fix the greeting\n\nIt said old.");
    assertThat(Review.message("```text\nFix it\n```\n")).isEqualTo("Fix it");
    assertThat(Review.message("\"Fix it\"")).isEqualTo("Fix it");
    assertThat(Review.message("  Fix it  ")).isEqualTo("Fix it");
  }

  @Example
  void aPullRequestNeedsABranchOfItsOwn() {
    assertThat(Review.noPullRequest("")).isPresent();
    for (var main : Set.of("main", "master", "Main")) {
      assertThat(Review.noPullRequest(main)).isPresent();
    }
    assertThat(Review.noPullRequest("lotus/greeting")).isEmpty();
  }

  @Example
  void oneNoteIsAskedForAsOne() {
    var request =
        Review.request(List.of(new Review.Note("A.java", 3, false, "  int x;", "Name it")));
    assertThat(request)
        .isEqualTo(
            "A review comment on your changes; please address it:\n\n"
                + "A.java:3\n"
                + "> int x;\n"
                + "Name it\n");
  }

  @Property
  void aCommentCutsASplitHunkUnderItsLineOrItsRunAndCutsNoBand(
      @ForAll("source") String before,
      @ForAll("source") String after,
      @ForAll @IntRange(min = 0, max = 100) int pick) {
    var lines = Diff.lines(before, after);
    Assume.that(!lines.isEmpty());
    int i = pick % lines.size();
    var note = Review.Note.line("A.java", lines.get(i));
    int cut = Review.cut(lines, "A.java", note);
    assertThat(cut).isGreaterThan(i).isLessThanOrEqualTo(lines.size());
    if (lines.get(i).kind() == Diff.Kind.SAME) {
      assertThat(cut).isEqualTo(i + 1);
    } else {
      assertThat(lines.subList(i, cut)).allMatch(l -> l.kind() != Diff.Kind.SAME);
      assertThat(cut == lines.size() || lines.get(cut).kind() == Diff.Kind.SAME).isTrue();
    }
    var parts = new ArrayList<>(Ribbons.blocks(lines.subList(0, cut)));
    parts.addAll(Ribbons.blocks(lines.subList(cut, lines.size())));
    assertThat(parts.stream().map(b -> List.of(b.leftCount(), b.rightCount())))
        .containsExactlyElementsOf(
            Ribbons.blocks(lines).stream()
                .map(b -> List.of(b.leftCount(), b.rightCount()))
                .toList());
  }
}
