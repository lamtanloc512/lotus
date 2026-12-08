package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.pad.files.Libraries;
import lotus.pad.files.Libraries.Lib;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The ids of External Libraries rows, which key the rows of the folder panel (ADR 0098). */
class ShelfLawsTest {

  private static final Path SITE = Path.of("/work/app/.venv/lib/python3.12/site-packages");

  @Provide
  Arbitrary<List<Lib>> libs() {
    var name = Arbitraries.of("a", "b", "google-auth", "google-api-core", "zope.interface");
    var version = Arbitraries.of("1", "2", "1.0.0");
    var folder = Arbitraries.of("google", "zope", "a", "b");
    return Combinators.combine(name, version, folder)
        .as((n, v, f) -> new Lib(n, v, SITE.resolve(f), "g", true, true, "", "python"))
        .list()
        .ofMaxSize(12)
        .uniqueElements(l -> l.name() + "\u0000" + l.version() + "\u0000" + l.path());
  }

  @Property(tries = 300)
  void libsThatDifferHaveRowsThatDiffer(@ForAll("libs") List<Lib> libs) {
    var ids = new HashSet<String>();
    var under = new Tree.Group(Path.of("/work/app"), "g").id();
    for (var l : libs) {
      assertThat(ids.add(new Tree.Held(under, l, true).id())).isTrue();
    }
  }

  @Provide
  Arbitrary<Set<String>> namespaced() {
    return Arbitraries.of("google_auth", "google_api_core", "googleapis_common", "zope_event")
        .set()
        .ofMaxSize(4);
  }

  @Property(tries = 100)
  void packagesThatShareANamespaceAreRowsApart(@ForAll("namespaced") Set<String> dists) {
    var entries = new HashSet<String>(Set.of("google", "zope"));
    for (var d : dists) {
      entries.add(d + "-1.0.dist-info");
    }
    var libs =
        Libraries.python(
            SITE,
            ".venv",
            entries,
            info -> Optional.of(info.startsWith("zope") ? "zope\n" : "google\n"),
            Set.of());
    var ids = new HashSet<String>();
    for (var l : libs) {
      assertThat(ids.add(new Tree.Held("libs", l, true).id())).isTrue();
    }
  }
}
