package lotus.studio.infrastructure.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.application.quickopen.IndexFolder;
import lotus.studio.application.search.ReplaceInFiles;
import lotus.studio.application.search.Rest;
import lotus.studio.application.search.SearchFiles;
import lotus.studio.domain.Message;
import lotus.studio.domain.search.FileHits;
import lotus.studio.domain.search.ProjectSearch;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.Search;
import lotus.studio.infrastructure.editor.FileWriter;
import lotus.studio.infrastructure.quickopen.FolderIndex;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The project search's performers on a real folder: what Go to File leaves out is never read, open
 * files are read as their tabs hold them, binary and huge files are skipped, the totals are
 * bounded, a newer query stops an older search, and Replace All writes each file in its own charset
 * and line break.
 */
class FileSearcherTest {

  private static final Search.Find FIND = new Search.Find("apple", Search.Options.DEFAULT);

  private Path root;
  private final List<Message> fired = new ArrayList<>();
  private final Generations generations = new Generations();
  private FileSearcher searcher;

  @BeforeEach
  void make() throws IOException {
    root = Files.createTempDirectory("studio-search").toRealPath();
    var index = new FolderIndex();
    searcher =
        new FileSearcher(
            fired::add,
            generations,
            r -> {
              try {
                return index.perform(new IndexFolder(r, 1000));
              } catch (IOException e) {
                throw new IllegalStateException(e);
              }
            });
  }

  @AfterEach
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Path write(String name, String text) throws IOException {
    var p = root.resolve(name);
    Files.createDirectories(p.getParent());
    Files.writeString(p, text);
    return p;
  }

  private List<FileHits> found() {
    return fired.stream().flatMap(m -> ((ProjectSearchMessage.Found) m).files().stream()).toList();
  }

  @Test
  void readsWhatGoToFileListsAndOpenTabsAsEdited() throws IOException {
    var a = write("a.txt", "apple\napple pie\n");
    var open = write("open.txt", "no fruit here\n");
    write("target/out.txt", "apple\n");
    write(".hidden/x.txt", "apple\n");
    write("node_modules/m/index.js", "apple\n");
    Files.write(root.resolve("bin.dat"), new byte[] {'a', 'p', 'p', 'l', 'e', 0, 1, 2});
    var done =
        searcher.perform(
            new SearchFiles(1, root, Optional.empty(), Map.of(open, Rope.of("an apple")), FIND));
    var files = found();
    assertThat(files).extracting(FileHits::file).containsExactlyInAnyOrder(a, open);
    assertThat(files.stream().mapToInt(f -> f.hits().size()).sum()).isEqualTo(3);
    var lines = files.stream().filter(f -> f.file().equals(a)).findFirst().orElseThrow().hits();
    assertThat(lines).extracting(h -> h.line()).containsExactly(1, 2);
    assertThat(done.truncated()).isFalse();
  }

  @Test
  void stopsAtTheLimitAndSkipsHugeFiles() throws IOException {
    for (int i = 0; i < 6; i++) {
      write("f" + i + ".txt", "apple ".repeat(ProjectSearch.PER_FILE + 5));
    }
    write("huge.txt", "apple ".repeat((int) (ProjectSearch.MAX_BYTES / 6) + 10));
    var done = searcher.perform(new SearchFiles(1, root, Optional.empty(), Map.of(), FIND));
    assertThat(done.truncated()).isTrue();
    assertThat(found().stream().mapToInt(f -> f.hits().size()).sum())
        .isEqualTo(ProjectSearch.LIMIT);
    assertThat(found()).allSatisfy(f -> assertThat(f.hits()).hasSizeLessThanOrEqualTo(1000));
    assertThat(found()).extracting(FileHits::file).doesNotContain(root.resolve("huge.txt"));
  }

  @Test
  void aNewerQueryStopsAnOlderSearch() throws Exception {
    write("a.txt", "apple\n");
    new Pause(generations).perform(new Rest(2, 0));
    var done = searcher.perform(new SearchFiles(1, root, Optional.empty(), Map.of(), FIND));
    assertThat(done.searched()).isZero();
    assertThat(fired).isEmpty();
  }

  @Test
  void aPatternThatTakesTooLongFailsTheSearch() throws IOException {
    write("a.txt", "a".repeat(30));
    var slow = new Search.Find("(.*a){12}c", new Search.Options(true, true, false));
    assertThatThrownBy(
            () -> searcher.perform(new SearchFiles(1, root, Optional.empty(), Map.of(), slow)))
        .isInstanceOf(IOException.class)
        .hasMessage("Pattern takes too long");
  }

  @Test
  void replaceAllKeepsEachFilesCharsetAndLineBreaks() throws IOException {
    var latin = root.resolve("latin.txt");
    Files.write(latin, "café apple\r\napple\r\n".getBytes(Charset.forName("windows-1252")));
    var plain = write("plain.txt", "apple\n");
    var none = write("none.txt", "pear\n");
    var summary =
        new FileReplacer(new FileWriter())
            .perform(
                new ReplaceInFiles(
                    List.of(latin, plain, none, root.resolve("gone")), FIND, "plum"));
    assertThat(summary.files()).isEqualTo(2);
    assertThat(summary.matches()).isEqualTo(3);
    assertThat(summary.failed()).singleElement().asString().startsWith("gone");
    assertThat(Files.readAllBytes(latin))
        .isEqualTo("café plum\r\nplum\r\n".getBytes(Charset.forName("windows-1252")));
    assertThat(Files.readString(plain)).isEqualTo("plum\n");
    assertThat(Files.readString(none)).isEqualTo("pear\n");
  }
}
