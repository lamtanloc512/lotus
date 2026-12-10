package lotus.studio.domain.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of the breadcrumbs' folders. */
class CrumbsLawsTest {

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings()
        .alpha()
        .numeric()
        .ofMinLength(1)
        .ofMaxLength(8)
        .list()
        .ofMaxSize(6);
  }

  private static Path under(Path top, List<String> names) {
    var p = top;
    for (var n : names) {
      p = p.resolve(n);
    }
    return p;
  }

  private static void aChainDownTo(List<Crumbs.Segment> segments, Path file) {
    for (var s : segments) {
      assertThat(file.startsWith(s.folder())).isTrue();
      assertThat(s.label()).isNotEmpty();
    }
    for (int i = 1; i < segments.size(); i++) {
      assertThat(segments.get(i).folder().getParent()).isEqualTo(segments.get(i - 1).folder());
    }
    if (!segments.isEmpty()) {
      assertThat(segments.getLast().folder()).isEqualTo(file.getParent());
    }
  }

  @Property
  void aFileInTheProjectGoesFromTheProjectFolderToItsOwn(
      @ForAll("names") List<String> above, @ForAll("names") List<String> below) {
    var root = under(Path.of("/w", "project"), above);
    var file = under(root, below).resolve("Main.java");
    var segments = Crumbs.segments(Optional.of(root), file);
    aChainDownTo(segments, file);
    assertThat(segments.getFirst().folder()).isEqualTo(root);
    assertThat(segments).hasSize(below.size() + 1);
    var joined = new ArrayList<String>();
    segments.forEach(s -> joined.add(s.label()));
    joined.add(file.getFileName().toString());
    var place = root.getFileName().resolve(root.relativize(file)).toString();
    assertThat(String.join("/", joined)).isEqualTo(place);
  }

  @Property
  void aFileOutsideTheProjectGoesFromTheTopOfItsPath(
      @ForAll("names") List<String> names, @ForAll boolean open) {
    var file = under(Path.of("/elsewhere"), names).resolve("notes.txt");
    var root = open ? Optional.of(Path.of("/w", "project")) : Optional.<Path>empty();
    var segments = Crumbs.segments(root, file);
    aChainDownTo(segments, file);
    assertThat(segments.getFirst().folder()).isEqualTo(Path.of("/elsewhere"));
    assertThat(segments).hasSize(names.size() + 1);
  }
}
