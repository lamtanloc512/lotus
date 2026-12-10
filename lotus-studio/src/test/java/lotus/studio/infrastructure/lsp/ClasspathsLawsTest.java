package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The Java server's answers about a project's class path (ADR 0100). */
class ClasspathsLawsTest {

  private static final Path FOLDER = Path.of("/work/app");

  @Provide
  Arbitrary<List<Path>> projects() {
    var name = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(6);
    var inside = name.map(FOLDER::resolve);
    var outside = name.map(n -> Path.of("/elsewhere").resolve(n));
    var beside = name.map(n -> Path.of("/work/app-" + n));
    return Arbitraries.oneOf(inside, outside, beside, Arbitraries.just(FOLDER)).list().ofMaxSize(8);
  }

  @Provide
  Arbitrary<List<String>> paths() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(4)
        .map(s -> "/m2/" + s + ".jar")
        .list()
        .ofMaxSize(10);
  }

  @Provide
  Arbitrary<List<List<String>>> lists() {
    return paths().list().ofMaxSize(5);
  }

  @Property
  void theProjectsInsideTheFolderAreKeptInOrder(@ForAll("projects") List<Path> projects) {
    var all = new JsonArray();
    projects.forEach(p -> all.add(p.toUri().toString()));
    var kept = Classpaths.projects(all.toString(), FOLDER);
    var wanted = new ArrayList<String>();
    projects.stream()
        .filter(p -> p.startsWith(FOLDER))
        .forEach(p -> wanted.add(p.toUri().toString()));
    assertThat(kept).isEqualTo(wanted);
  }

  @Property
  void theEntriesAreEachPathOnceInOrder(
      @ForAll("paths") List<String> classpaths, @ForAll("paths") List<String> modulepaths) {
    var o = new JsonObject();
    var c = new JsonArray();
    classpaths.forEach(c::add);
    var m = new JsonArray();
    modulepaths.forEach(m::add);
    o.add("classpaths", c);
    o.add("modulepaths", m);
    o.addProperty("projectRoot", "file:/work/app");
    var wanted = new LinkedHashSet<String>(classpaths);
    wanted.addAll(modulepaths);
    assertThat(Classpaths.entries(o.toString())).containsExactlyElementsOf(wanted);
  }

  @Property
  void theUnionKeepsEachEntryOnceTheFirstFirst(@ForAll("lists") List<List<String>> each) {
    var union = Classpaths.union(each);
    var wanted = new LinkedHashSet<String>();
    each.forEach(wanted::addAll);
    assertThat(union).containsExactlyElementsOf(wanted);
  }

  @Property
  void anyTextGivesAnAnswer(@ForAll String text) {
    assertThat(Classpaths.projects(text, FOLDER)).isNotNull();
    assertThat(Classpaths.entries(text)).isNotNull();
  }

  @Example
  void jdtlsAnswersAsItDid() {
    var all =
        "[\"file:/work/app/lotus-a2ui/\",\"file:/work/app/lotus-pad/\","
            + "\"file:/ws/jdt.ls-java-project/\"]";
    assertThat(Classpaths.projects(all, FOLDER))
        .containsExactly("file:/work/app/lotus-a2ui/", "file:/work/app/lotus-pad/");
    var cp =
        "{\"projectRoot\":\"file:/work/app/lotus-pad\",\"classpaths\":"
            + "[\"/work/app/lotus-pad/target/classes\",\"/m2/gson-2.15.0.jar\"],"
            + "\"modulepaths\":[]}";
    assertThat(Classpaths.entries(cp))
        .containsExactly("/work/app/lotus-pad/target/classes", "/m2/gson-2.15.0.jar");
  }
}
