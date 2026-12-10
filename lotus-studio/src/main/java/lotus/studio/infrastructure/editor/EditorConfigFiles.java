package lotus.studio.infrastructure.editor;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.ReadEditorConfig;
import lotus.studio.domain.save.EditorConfig;

/**
 * Reads the {@code .editorconfig} files that apply to a file: in its folder and each one above,
 * nearest first, until one is a root or the file system ends; a file it cannot read is left out.
 * Performs {@link ReadEditorConfig}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class EditorConfigFiles implements Performer<ReadEditorConfig> {

  @Override
  public Class<ReadEditorConfig> performs() {
    return ReadEditorConfig.class;
  }

  @Override
  public Map<String, String> perform(ReadEditorConfig request) {
    return lookup(request.file());
  }

  /** The properties for {@code file} from the {@code .editorconfig} files over it. */
  static Map<String, String> lookup(Path file) {
    var configs = new ArrayList<Map.Entry<Path, EditorConfig>>();
    var abs = file.toAbsolutePath().normalize();
    for (var dir = abs.getParent(); dir != null; dir = dir.getParent()) {
      var f = dir.resolve(".editorconfig");
      if (Files.isRegularFile(f)) {
        try {
          var c = EditorConfig.parse(Files.readString(f));
          configs.add(Map.entry(dir, c));
          if (c.root()) {
            break;
          }
        } catch (IOException | UncheckedIOException e) {
          continue;
        }
      }
    }
    return EditorConfig.resolve(abs, configs);
  }
}
