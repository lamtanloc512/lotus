package lotus.pad.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.codex.ProjectConfig;
import lotus.pad.lsp.Trust;
import lotus.pad.lsp.TrustFile;

/**
 * A project's own Codex folder ({@link ProjectConfig#FOLDER}) under the {@link Trust} record: Codex
 * run by Lotuspad loads it only while every file of it that would load or run something is trusted
 * as it is; until then Codex is told the folder is untrusted, so it loads only the user's own
 * settings and records no trust of its own, and the files are asked about ({@code Trusting}).
 *
 * <p>Laws: a folder whose files run nothing is trusted; a file trusted as it is asks nothing; a
 * file whose text changed since it was trusted is asked about again; {@link #trusted} holds exactly
 * when {@link #questions} is empty.
 */
public final class CodexTrust {

  private CodexTrust() {}

  /**
   * What to ask about {@code texts}, each file of {@code root}'s Codex folder by its path there,
   * under {@code trust}.
   */
  static List<Trust.Question> questions(Path root, Map<String, String> texts, Trust trust) {
    var out = new ArrayList<Trust.Question>();
    ProjectConfig.runs(texts)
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

  /** Whether Codex may load {@code texts}, {@code root}'s Codex files, under {@code trust}. */
  static boolean trusted(Path root, Map<String, String> texts, Trust trust) {
    return questions(root, texts, trust).isEmpty();
  }

  /**
   * {@code root}'s Codex files that exist and can be read, by their path there: the settings, the
   * hooks, then the rules by name. Reads the disk.
   */
  static Map<String, String> read(Path root) {
    var out = new LinkedHashMap<String, String>();
    for (var name : List.of(ProjectConfig.CONFIG, ProjectConfig.HOOKS)) {
      text(root.resolve(name)).ifPresent(s -> out.put(name, s));
    }
    try (var rules = Files.list(root.resolve(ProjectConfig.RULES))) {
      rules
          .map(f -> ProjectConfig.RULES + "/" + f.getFileName())
          .filter(ProjectConfig::read)
          .sorted()
          .forEach(name -> text(root.resolve(name)).ifPresent(s -> out.put(name, s)));
    } catch (IOException | RuntimeException none) {
      return out;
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
  static boolean trusted(Path root, Path home) {
    return asked(root, home).isEmpty();
  }
}
