package lotus.studio.infrastructure.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.claude.ProjectSettings;
import lotus.agent.codex.ProjectConfig;
import lotus.studio.domain.agent.ProjectFiles;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.infrastructure.lsp.TrustFile;

/**
 * {@link ProjectFiles} for a folder as it is on disk, under the record in Lotus Studio's folder
 * ({@code trusted.json}, the one a project's {@code servers.json} is trusted in). Engine: reads the
 * disk on each call, so a file trusted or changed since is seen at once; call it off the UI thread.
 */
final class ProjectTrust {

  private final Path home;

  /** The record kept in {@code home}. */
  ProjectTrust(Path home) {
    this.home = home;
  }

  /** What to ask before Claude Code loads {@code root}'s project files. */
  List<Trust.Question> claude(Path root) {
    var texts = new LinkedHashMap<String, String>();
    for (var name : ProjectSettings.TRUSTED) {
      text(root.resolve(name)).ifPresent(s -> texts.put(name, s));
    }
    return ProjectFiles.claude(root, texts, TrustFile.read(home));
  }

  /** What to ask before Codex loads {@code root}'s Codex folder. */
  List<Trust.Question> codex(Path root) {
    return ProjectFiles.codex(root, codexTexts(root), TrustFile.read(home));
  }

  private static Map<String, String> codexTexts(Path root) {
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
      return Files.isRegularFile(file) && Files.size(file) < 4_000_000
          ? Optional.of(Files.readString(file))
          : Optional.empty();
    } catch (IOException | RuntimeException unreadable) {
      return Optional.empty();
    }
  }
}
