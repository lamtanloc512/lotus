package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.util.ArrayList;
import lotus.studio.domain.lsp.Managed;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * JDT LS really fetched from its publisher into an empty app folder: the newest version asked, the
 * tarball downloaded and its sum checked, unpacked into a folder named by its version, every stage
 * told in order. Opt-in: runs only with {@code -Dlotus.skipRealServers=false} (about 50 MB).
 */
@Tag("real-server")
class RealDownloadTest {

  @Test
  void jdtlsIsFetchedCheckedAndUnpacked() throws Exception {
    assumeTrue(
        "false".equals(System.getProperty("lotus.skipRealServers")),
        "real downloads only with -Dlotus.skipRealServers=false");
    var app = Files.createTempDirectory("studio-real").toRealPath();
    try {
      var servers =
          new ManagedServers(
              app,
              new HttpTransport(),
              ManagedServers.Runner.system(),
              ServerSources.Target.current(),
              ManagedServers.ownJava());
      var phases = new ArrayList<Managed.Phase>();
      var version =
          servers.install(
              "java",
              p -> {
                if (phases.isEmpty() || phases.getLast() != p.phase()) {
                  phases.add(p.phase());
                }
              });
      assertThat(servers.installed("java")).contains(version);
      assertThat(Files.isDirectory(app.resolve("servers/java").resolve(version))).isTrue();
      assertThat(phases).contains(Managed.Phase.DOWNLOADING, Managed.Phase.UNPACKING);
      assertThat(phases.indexOf(Managed.Phase.DOWNLOADING))
          .isLessThan(phases.indexOf(Managed.Phase.UNPACKING));
    } finally {
      ManagedServers.delete(app);
    }
  }
}
