package lotus.studio.domain.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.agent.claude.ProjectSettings;
import lotus.agent.codex.ProjectConfig;
import lotus.studio.domain.lsp.Trust;

/**
 * A project's own files that Claude Code or Codex, run by Lotus Studio, would load and that run
 * something (hooks, helpers, MCP servers, the tools allowed without asking), under the {@link
 * Trust} record: they load only while every one of them is trusted as it is; until then only the
 * user's own settings load, and the files are asked about. Pure: texts in, questions out.
 *
 * <p>Laws ({@code ProjectFilesLawsTest}): a folder whose files run nothing asks nothing; a file
 * trusted as it is asks nothing; a file whose text changed since it was trusted is asked about
 * again; trusting what is asked leaves nothing to ask.
 */
public final class ProjectFiles {

  private ProjectFiles() {}

  /**
   * What to ask before Claude Code loads {@code texts}, {@code root}'s project files ({@link
   * ProjectSettings#TRUSTED}) by their path there, under {@code trust}.
   */
  public static List<Trust.Question> claude(Path root, Map<String, String> texts, Trust trust) {
    var out = new ArrayList<Trust.Question>();
    ProjectSettings.runs(texts)
        .forEach((name, runs) ->
            ask(
                root,
                name,
                texts.get(name),
                trust,
                runs.stream().map(r -> program(r.where(), r.what())).toList(),
                out));
    return List.copyOf(out);
  }

  /**
   * What to ask before Codex loads {@code texts}, {@code root}'s Codex files ({@link
   * ProjectConfig#FOLDER}) by their path there, under {@code trust}.
   */
  public static List<Trust.Question> codex(Path root, Map<String, String> texts, Trust trust) {
    var out = new ArrayList<Trust.Question>();
    ProjectConfig.runs(texts)
        .forEach((name, runs) ->
            ask(
                root,
                name,
                texts.get(name),
                trust,
                runs.stream().map(r -> program(r.where(), r.what())).toList(),
                out));
    return List.copyOf(out);
  }

  /** Whether {@code file} is one of the agents' project files rather than the editor's. */
  public static boolean agents(Path file) {
    var f = file.toAbsolutePath().normalize().toString().replace('\\', '/');
    return ProjectSettings.TRUSTED.stream().anyMatch(n -> f.endsWith("/" + n))
        || f.contains("/" + ProjectConfig.FOLDER + "/");
  }

  private static Trust.Program program(String where, String what) {
    return new Trust.Program(where, what);
  }

  private static void ask(
      Path root,
      String name,
      String text,
      Trust trust,
      List<Trust.Program> programs,
      List<Trust.Question> out) {
    var source = Trust.Source.of(root.resolve(name), text);
    if (!programs.isEmpty() && !trust.trusts(source)) {
      out.add(new Trust.Question(source, programs));
    }
  }
}
