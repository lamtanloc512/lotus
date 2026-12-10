package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The Language servers page's laws: Install only when nothing managed is usable, Update or Remove
 * only when something is; no button while a fetch runs; the line to copy only for a server Lotus
 * Studio cannot fetch and the search path lacks; what the row says it uses is what is there.
 */
class ServerRowsLawsTest {

  @Provide
  Arbitrary<ServerInventory.Entry> entries() {
    var onPath = Arbitraries.of(Optional.<Path>empty(), Optional.of(Path.of("/usr/bin/jdtls")));
    var managed = Arbitraries.of(Optional.<String>empty(), Optional.of("1.2.0"));
    var install = Arbitraries.of(Optional.<String>empty(), Optional.of("brew install x"));
    return Combinators.combine(
            onPath,
            managed,
            Arbitraries.of(ServerConfig.Source.class),
            Arbitraries.of(true, false),
            Arbitraries.of(true, false),
            install)
        .as((p, m, src, can, builtIn, line) ->
            new ServerInventory.Entry(
                p, can ? m : Optional.empty(), src, can, builtIn, "Server", "", line));
  }

  @Provide
  Arbitrary<Managed.Status> statuses() {
    var progress = new Managed.Progress(Managed.Phase.DOWNLOADING, 5, 10);
    return Arbitraries.of(
        new Managed.Missing(),
        new Managed.Fetching(Optional.empty(), progress),
        new Managed.Fetching(Optional.of("1.0.0"), progress),
        new Managed.Installed("1.2.0"),
        new Managed.UpdateAvailable("1.2.0", "1.3.0"),
        new Managed.Failed("offline", Optional.empty()),
        new Managed.Failed("offline", Optional.of("1.2.0")));
  }

  @Property
  void theButtonsFollowWhatIsUsable(
      @ForAll("entries") ServerInventory.Entry e, @ForAll("statuses") Managed.Status status) {
    var row = ServerRows.row("java", e, status);
    var usable = status.usable().or(e::managed);
    if (status.busy() || !e.can()) {
      assertThat(row.actions())
          .doesNotContain(
              ServerRows.Action.INSTALL, ServerRows.Action.UPDATE, ServerRows.Action.REMOVE);
    } else if (usable.isEmpty()) {
      assertThat(row.actions()).contains(ServerRows.Action.INSTALL);
      assertThat(row.actions()).doesNotContain(ServerRows.Action.REMOVE);
    } else {
      assertThat(row.actions()).contains(ServerRows.Action.REMOVE);
      assertThat(row.actions()).doesNotContain(ServerRows.Action.INSTALL);
    }
    assertThat(row.actions().contains(ServerRows.Action.UPDATE))
        .isEqualTo(e.can() && status instanceof Managed.UpdateAvailable);
    assertThat(row.busy()).isEqualTo(status.busy());
  }

  @Property
  void theLineToCopyIsOnlyForWhatCannotBeFetchedNorFound(
      @ForAll("entries") ServerInventory.Entry e, @ForAll("statuses") Managed.Status status) {
    var row = ServerRows.row("go", e, status);
    boolean copy = !e.can() && e.onPath().isEmpty() && e.install().isPresent();
    assertThat(row.actions().contains(ServerRows.Action.COPY)).isEqualTo(copy);
    assertThat(row.command().isPresent()).isEqualTo(copy);
  }

  @Property
  void aRowInUseSaysWhereItsServerComesFrom(
      @ForAll("entries") ServerInventory.Entry e, @ForAll("statuses") Managed.Status status) {
    var row = ServerRows.row("java", e, status);
    if (row.ok() && !row.busy()) {
      assertThat(row.status()).startsWith("Using the");
    }
    if (status instanceof Managed.Failed) {
      assertThat(row.ok()).isFalse();
      assertThat(row.status()).startsWith("Could not install");
    }
  }

  @Example
  void theRowsFollowTheInventorysOrderWithEachFetchsState() {
    var java =
        new ServerInventory.Entry(
            Optional.empty(),
            Optional.empty(),
            ServerConfig.Source.AUTO,
            true,
            true,
            "JDT LS",
            "EPL-2.0",
            Optional.empty());
    var go =
        new ServerInventory.Entry(
            Optional.empty(),
            Optional.empty(),
            ServerConfig.Source.AUTO,
            false,
            false,
            "gopls",
            "",
            Optional.of("go install golang.org/x/tools/gopls@latest"));
    var installs =
        Installs.NONE
            .inventory(new ServerInventory(Map.of("java", java), true))
            .step("java", new Managed.Begin());
    var inventory = new LinkedHashMap<String, ServerInventory.Entry>();
    inventory.put("java", java);
    inventory.put("go", go);
    var rows = ServerRows.rows(installs.inventory(new ServerInventory(inventory, true)));
    assertThat(rows.stream().map(ServerRows.Row::id)).containsExactly("java", "go");
    assertThat(rows.getFirst().status()).isEqualTo("Looking up the newest version…");
    assertThat(rows.getFirst().detail()).contains("Built in.", "EPL-2.0");
    assertThat(rows.get(1).command()).contains("go install golang.org/x/tools/gopls@latest");
    assertThat(List.of(rows.get(1).title(), ServerRows.title("c")))
        .containsExactly("Go", "C and C++");
  }

  @Example
  void aFetchIsSaidStageByStage() {
    assertThat(ServerRows.phase(new Managed.Progress(Managed.Phase.DOWNLOADING, 40, 100)))
        .isEqualTo("Downloading 40%");
    assertThat(ServerRows.phase(new Managed.Progress(Managed.Phase.UNPACKING, 0, 0)))
        .isEqualTo("Unpacking");
    assertThat(ServerRows.installing("JDT LS", new Managed.Progress(Managed.Phase.VERIFYING, 0, 0)))
        .isEqualTo("Installing JDT LS: Checking the download…");
  }
}
