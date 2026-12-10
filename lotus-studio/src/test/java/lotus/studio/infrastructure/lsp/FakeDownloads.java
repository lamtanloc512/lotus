package lotus.studio.infrastructure.lsp;

import java.io.IOException;
import java.nio.file.Path;

/**
 * The servers Lotus Studio fetches, kept below {@code app} with the network faked: for tests in
 * other packages, which must never download.
 */
public final class FakeDownloads {

  private FakeDownloads() {}

  /**
   * A {@link ManagedServers} whose publisher serves JDT LS {@code version} (a small tarball with
   * the launcher, its sum correct), that runs no process.
   */
  public static ManagedServers jdtls(Path app, String version) {
    var net = new FakeNet().jdtls(version, FakeNet.jdtlsTar("fake"));
    return new ManagedServers(
        app,
        net,
        (command, dir, env) -> {
          throw new IOException("no processes in this test");
        },
        ServerSources.Target.current(),
        Path.of("/jdk/bin/java"));
  }
}
