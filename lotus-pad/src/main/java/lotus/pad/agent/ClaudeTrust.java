package lotus.pad.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.claude.ProjectSettings;
import lotus.pad.lsp.Trust;
import lotus.pad.lsp.TrustFile;

/**
 * A project's own files that run something ({@link ProjectSettings#TRUSTED}: Claude Code's, and
 * Lotuspad's hooks and servers) under the {@link Trust} record: Claude Code run by Lotuspad, and
 * Lotuspad's own agent, load them only while every one of them that would run or allow something is
 * trusted as it is; until then only the user's own settings load, and the files are asked about
 * ({@code Trusting}).
 *
 * <p>Laws: a folder whose files run nothing is trusted; a file trusted as it is asks nothing; a
 * file whose text changed since it was trusted is asked about again; {@link #trusted} holds exactly
 * when {@link #questions} is empty.
 */
public final class ClaudeTrust {

  private ClaudeTrust() {}

  /**
   * What to ask about {@code texts} (each project file of {@code root} by its path there) under
   * {@code trust}.
   */
  public static List<Trust.Question> questions(Path root, Map<String, String> texts, Trust trust) {
    var out = new ArrayList<Trust.Question>();
    ProjectSettings.runs(texts)
        .forEach((name, runs) -> {
          var source = Trust.Source.of(root.resolve(name), texts.get(name));
          if (!trust.trusts(source)) {
            out.add(
                new Trust.Question(
                    source,
                    runs.stream().map(r -> new Trust.Program(r.where(), r.what())).toList()));
          }
        });
    return List.copyOf(out);
  }

  /**
   * Whether Claude Code may load {@code texts}, {@code root}'s project files, under {@code trust}.
   */
  public static boolean trusted(Path root, Map<String, String> texts, Trust trust) {
    return questions(root, texts, trust).isEmpty();
  }

  /**
   * {@code root}'s project files that exist and can be read, by their path there. Reads the disk.
   */
  static Map<String, String> read(Path root) {
    var out = new LinkedHashMap<String, String>();
    for (var name : ProjectSettings.TRUSTED) {
      text(root.resolve(name)).ifPresent(s -> out.put(name, s));
    }
    return out;
  }

  private static Optional<String> text(Path file) {
    try {
      return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
    } catch (IOException | RuntimeException unreadable) {
      return Optional.empty();
    }
  }

  /**
   * {@link #questions} for {@code root} as it is on disk, under the record in {@code home}. Reads
   * the disk.
   */
  public static List<Trust.Question> asked(Path root, Path home) {
    return questions(root, read(root), TrustFile.read(home));
  }

  /**
   * {@link #trusted} for {@code root} as it is on disk, under the record in {@code home}. Reads the
   * disk.
   */
  public static boolean trusted(Path root, Path home) {
    return asked(root, home).isEmpty();
  }
}
