package lotus.studio.infrastructure.search;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Objects;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.WriteFile;
import lotus.studio.application.search.ReplaceInFiles;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.domain.search.ProjectSearch;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.Search;
import lotus.studio.infrastructure.editor.FileWriter;

/**
 * Performs {@link ReplaceInFiles}: each file read as it is now, in the charset its bytes say, its
 * matches replaced, and written back as the editor saves a file ({@link FileWriter}: its own
 * charset and line break, through a file moved over it). A file that is no longer text, is too big,
 * or cannot be written is named in the answer and the others are still changed.
 *
 * <p>Engine (OOP shell): reads and writes the disk; holds nothing.
 */
@Singleton
public final class FileReplacer implements Performer<ReplaceInFiles> {

  private final FileWriter writer;

  @Inject
  public FileReplacer(FileWriter writer) {
    this.writer = Objects.requireNonNull(writer, "writer");
  }

  @Override
  public Class<ReplaceInFiles> performs() {
    return ReplaceInFiles.class;
  }

  @Override
  public ProjectSearchMessage.ReplaceSummary perform(ReplaceInFiles request) {
    int files = 0;
    int matches = 0;
    var failed = new ArrayList<String>();
    for (var file : request.files()) {
      try {
        int n = replace(file, request.find(), request.with());
        if (n > 0) {
          files++;
          matches += n;
        }
      } catch (IOException e) {
        failed.add(name(file) + " (" + e.getMessage() + ")");
      }
    }
    return new ProjectSearchMessage.ReplaceSummary(files, matches, failed);
  }

  private int replace(Path file, Search.Find find, String with) throws IOException {
    if (Files.size(file) > ProjectSearch.MAX_BYTES) {
      throw new IOException("too large");
    }
    if (!(Encodings.decode(Files.readAllBytes(file))
        instanceof Contents.Text(var text, var eol, var charset))) {
      throw new IOException("not text");
    }
    var done = Search.replaceAll(text.toString(), find, with);
    if (done instanceof Result.Err<Search.Replaced>(var why)) {
      throw new IOException(why);
    }
    var r = ((Result.Ok<Search.Replaced>) done).value();
    if (r.count() > 0) {
      writer.perform(new WriteFile(file, Rope.of(r.text()), eol, charset));
    }
    return r.count();
  }

  private static String name(Path file) {
    var name = file.getFileName();
    return name == null ? file.toString() : name.toString();
  }
}
