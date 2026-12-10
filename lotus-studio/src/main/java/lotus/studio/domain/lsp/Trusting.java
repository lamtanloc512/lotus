package lotus.studio.domain.lsp;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The question asked when a project's {@code servers.json} names programs to run ({@link Trust}):
 * the files asked about, one question each, and the texts the user answered Not now to in this run,
 * which are not asked about again. Value type; its changes are pure.
 *
 * <p>Laws ({@code TrustingLawsTest}): a file is asked about once, its newest text in its place; a
 * text answered Not now is never asked again; answering takes exactly the files answered away.
 *
 * @param asked the questions shown, one per file, in the order they came
 * @param declined the texts left untrusted in this run
 */
public record Trusting(List<Trust.Question> asked, Set<Trust.Source> declined) {

  /** Nothing asked. */
  public static final Trusting NONE = new Trusting(List.of(), Set.of());

  public Trusting {
    asked = List.copyOf(asked);
    declined = Set.copyOf(declined);
  }

  /** Whether the question shows. */
  public boolean open() {
    return !asked.isEmpty();
  }

  /**
   * Asking {@code q} as well, in place of an earlier question about its file; nothing when its text
   * was answered Not now.
   */
  public Trusting ask(Trust.Question q) {
    if (declined.contains(q.source())) {
      return this;
    }
    var out = new ArrayList<Trust.Question>();
    boolean placed = false;
    for (var a : asked) {
      if (a.source().file().equals(q.source().file())) {
        if (!placed) {
          out.add(q);
          placed = true;
        }
      } else {
        out.add(a);
      }
    }
    if (!placed) {
      out.add(q);
    }
    return new Trusting(out, declined);
  }

  /** No longer asking about the files of {@code answered}. */
  public Trusting answered(List<Trust.Question> answered) {
    var left = new ArrayList<>(asked);
    left.removeIf(
        q -> answered.stream().anyMatch(x -> x.source().file().equals(q.source().file())));
    return new Trusting(left, declined);
  }

  /** The texts of {@code questions} left untrusted, and no longer asked about. */
  public Trusting decline(List<Trust.Question> questions) {
    var no = new HashSet<>(declined);
    questions.forEach(q -> no.add(q.source()));
    return new Trusting(asked, no).answered(questions);
  }
}
