package lotus.agent.secrets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/**
 * The laws every store keeps, held by the fake and the file; the system's own store is checked only
 * when {@code -Dlotus.secrets.real=true}, so a run never pops up a keychain prompt by itself.
 */
class SecretsLawsTest {

  @Provide
  Arbitrary<String> word() {
    return Arbitraries.strings().withChars("abc/._-XYZ09").ofMinLength(1).ofMaxLength(12);
  }

  @Provide
  Arbitrary<String> value() {
    return Arbitraries.strings().ofMaxLength(40);
  }

  private static Path temp() throws IOException {
    return Files.createTempDirectory("secrets-laws").resolve(FileSecrets.NAME);
  }

  private static void laws(Secrets s, String service, String account, String a, String b)
      throws IOException {
    s.put(service, account, a);
    assertThat(s.get(service, account)).contains(a);
    s.put(service, account, b);
    assertThat(s.get(service, account)).contains(b);
    assertThat(s.get(service, account + "-other")).isEmpty();
    assertThat(s.get(service + "-other", account)).isEmpty();
    s.delete(service, account);
    assertThat(s.get(service, account)).isEmpty();
    s.delete(service, account);
    assertThat(s.get(service, account)).isEmpty();
  }

  @Property
  void theFakeKeepsTheLaws(
      @ForAll("word") String service,
      @ForAll("word") String account,
      @ForAll("value") String a,
      @ForAll("value") String b)
      throws IOException {
    laws(Secrets.memory(), service, account, a, b);
  }

  @Property(tries = 40)
  void theFileKeepsTheLaws(
      @ForAll("word") String service,
      @ForAll("word") String account,
      @ForAll("value") String a,
      @ForAll("value") String b)
      throws IOException {
    laws(new FileSecrets(temp()), service, account, a, b);
  }

  @Test
  void theFileIsOnlyTheOwners() throws IOException {
    var file = temp();
    var s = new FileSecrets(file);
    s.put("mcp", "gh/TOKEN", "ghp_abc");
    assumeTrue(file.getFileSystem().supportedFileAttributeViews().contains("posix"));
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        .isEqualTo("rw-------");
    Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
    assertThat(s.open()).isTrue();
    s.put("mcp", "gh/OTHER", "x");
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        .isEqualTo("rw-------");
    assertThat(s.where()).isEqualTo(Secrets.FILE);
  }

  @Test
  void theCredentialManagerSaysWhenAValueIsTooLong() {
    assertThat(CredentialManager.tooLong("a", "x".repeat(CredentialManager.MAX_BYTES))).isEmpty();
    assertThat(CredentialManager.tooLong("gh/TOKEN", "x".repeat(CredentialManager.MAX_BYTES + 1)))
        .hasValueSatisfying(m -> assertThat(m).contains("2560").contains("gh/TOKEN"));
    assertThat(CredentialManager.target("mcp", "gh/TOKEN")).isEqualTo("lotuspad:mcp/gh/TOKEN");
  }

  @Test
  void theSystemsOwnStoreKeepsTheLaws() throws IOException {
    assumeTrue(Boolean.getBoolean("lotus.secrets.real"), "set -Dlotus.secrets.real=true");
    var s = Secrets.platform(Files.createTempDirectory("secrets-real"));
    var account = "test-" + UUID.randomUUID();
    try {
      laws(s, "lotuspad-test", account, "first ✓ value", "second value");
    } finally {
      s.delete("lotuspad-test", account);
    }
    System.out.println("checked " + s.where());
  }
}
