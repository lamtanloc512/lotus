package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The sandbox's arguments say what the policy says, and leave the command as given. */
class SandboxLawsTest {

  @Provide
  Arbitrary<Path> paths() {
    return Arbitraries.strings()
        .withChars("abc \"\\()")
        .ofMinLength(1)
        .ofMaxLength(6)
        .list()
        .ofMinSize(1)
        .ofMaxSize(3)
        .map(parts -> Path.of("/" + String.join("/", parts)));
  }

  @Provide
  Arbitrary<Sandbox.Policy> policies() {
    var hidden =
        Combinators.combine(paths(), Arbitraries.of(true, false))
            .as(Sandbox.Hidden::new)
            .list()
            .ofMaxSize(4);
    return Combinators.combine(paths().list().ofMaxSize(4), hidden, Arbitraries.of(true, false))
        .as(Sandbox.Policy::new);
  }

  @Provide
  Arbitrary<List<String>> commands() {
    return Arbitraries.strings().ofMaxLength(8).list().ofMinSize(1).ofMaxSize(4);
  }

  @Property(tries = 300)
  void theCommandRunsAsGivenAfterTheSandbox(
      @ForAll("policies") Sandbox.Policy policy,
      @ForAll("commands") List<String> command,
      @ForAll Sandbox.Kind kind) {
    var wrapped = Sandbox.wrap(kind, policy, command);
    assertThat(wrapped.subList(wrapped.size() - command.size(), wrapped.size())).isEqualTo(command);
    if (kind == Sandbox.Kind.NONE) {
      assertThat(wrapped).isEqualTo(command);
    }
  }

  @Property(tries = 300)
  void bubblewrapBindsEveryWritableFolderAndHidesEverySecretAfterThem(
      @ForAll("policies") Sandbox.Policy policy) {
    var args = Sandbox.bubblewrap(policy);
    assertThat(args.getFirst()).isEqualTo("bwrap");
    assertThat(args.getLast()).isEqualTo("--");
    int lastBind = -1;
    for (var w : policy.writable()) {
      int at = indexOfTriple(args, "--bind", w.toString(), w.toString());
      assertThat(at).as("bind " + w).isGreaterThanOrEqualTo(0);
      lastBind = Math.max(lastBind, at);
    }
    for (var h : policy.hidden()) {
      int at =
          h.folder()
              ? indexOfPair(args, "--tmpfs", h.path().toString())
              : indexOfTriple(args, "--ro-bind", "/dev/null", h.path().toString());
      assertThat(at).as("hide " + h).isGreaterThan(lastBind);
    }
    assertThat(args.contains("--unshare-net")).isEqualTo(!policy.network());
  }

  @Property(tries = 300)
  void seatbeltAllowsWritesOnlyWhereItSaysAndHidesLast(@ForAll("policies") Sandbox.Policy policy) {
    var profile = Sandbox.seatbelt(policy);
    int denyWrites = profile.indexOf("(deny file-write*)");
    assertThat(profile).startsWith("(version 1)\n(allow default)\n");
    assertThat(denyWrites).isPositive();
    var allow = profile.lines().filter(l -> l.startsWith("(allow file-write*")).toList();
    assertThat(allow).hasSize(1);
    for (var w : policy.writable()) {
      assertThat(allow.getFirst()).contains("(subpath " + quoted(w) + ")");
    }
    int lastAllow = profile.indexOf("(allow file-write*");
    for (var h : policy.hidden()) {
      int at =
          profile.indexOf(
              "(deny file-read* file-write* ("
                  + (h.folder() ? "subpath " : "literal ")
                  + quoted(h.path())
                  + "))");
      assertThat(at).as("hide " + h).isGreaterThan(lastAllow);
    }
    assertThat(profile.contains("(deny network-outbound")).isEqualTo(!policy.network());
  }

  private static String quoted(Path p) {
    return "\"" + p.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  private static int indexOfPair(List<String> args, String a, String b) {
    for (int i = 0; i + 1 < args.size(); i++) {
      if (args.get(i).equals(a) && args.get(i + 1).equals(b)) {
        return i;
      }
    }
    return -1;
  }

  private static int indexOfTriple(List<String> args, String a, String b, String c) {
    for (int i = 0; i + 2 < args.size(); i++) {
      if (args.get(i).equals(a) && args.get(i + 1).equals(b) && args.get(i + 2).equals(c)) {
        return i;
      }
    }
    return -1;
  }

  @Example
  void theSecretsAreTheUsersKeysAndLotuspadsOwn() {
    var home = Path.of("/home/u");
    var secrets = Sandbox.secrets(home, home.resolve(".lotuspad"));
    assertThat(secrets)
        .contains(
            new Sandbox.Hidden(home.resolve(".ssh"), true),
            new Sandbox.Hidden(home.resolve(".aws"), true),
            new Sandbox.Hidden(home.resolve(".gnupg"), true),
            new Sandbox.Hidden(home.resolve("Library/Keychains"), true),
            new Sandbox.Hidden(home.resolve(".local/share/keyrings"), true),
            new Sandbox.Hidden(home.resolve(".lotuspad/secrets.json"), false),
            new Sandbox.Hidden(home.resolve(".lotuspad/agent.properties"), false));
  }

  @Example
  void aRefusalReadsAsOne() {
    assertThat(Sandbox.refused("touch: /Users/u/x: Operation not permitted")).isTrue();
    assertThat(Sandbox.refused("cp: cannot create '/etc/x': Read-only file system")).isTrue();
    assertThat(Sandbox.refused("curl: (6) Could not resolve host: example.com")).isTrue();
    assertThat(Sandbox.refused("BUILD SUCCESS")).isFalse();
  }

  private static final Path HOME = Path.of("/home/u");

  private static final List<Sandbox.Hidden> SECRETS =
      Sandbox.secrets(HOME, HOME.resolve(".lotuspad"));

  /** Folders near the secrets: each secret, its parents up to the root, and what lies inside it. */
  @Provide
  Arbitrary<List<String>> written() {
    var near = new ArrayList<String>(List.of("~", "~/", "/", "/home", "~/work", "rel/x"));
    for (var h : SECRETS) {
      var rel = HOME.relativize(h.path()).toString();
      near.add("~/" + rel);
      near.add(h.path().toString());
      near.add(h.path().resolve("inner").toString());
      near.add(h.path() + "/../" + h.path().getFileName());
      if (h.path().getParent() != null) {
        near.add(h.path().getParent().toString());
      }
    }
    near.addAll(List.of("~/.m2", "~/.cache/x", "/opt/work", "~/Library", "~/.local"));
    return Arbitraries.of(near).list().ofMaxSize(8);
  }

  @Property(tries = 500)
  void noFolderTheUserAddsOpensASecret(@ForAll("written") List<String> written) {
    var wanted = Sandbox.folders(written, HOME);
    wanted.addAll(Sandbox.caches(HOME, Sandbox.Kind.SEATBELT));
    var allowed = Sandbox.allowed(wanted, SECRETS);
    for (var w : allowed) {
      for (var h : SECRETS) {
        assertThat(w.startsWith(h.path()) || h.path().startsWith(w))
            .as(w + " and " + h.path())
            .isFalse();
      }
    }
    var profile = Sandbox.seatbelt(new Sandbox.Policy(allowed, SECRETS, true));
    int allow = profile.indexOf("(allow file-write*");
    for (var h : SECRETS) {
      assertThat(profile.indexOf(quoted(h.path()))).isGreaterThan(allow);
    }
    for (var w : wanted) {
      var clear =
          SECRETS.stream()
              .noneMatch(h -> w.startsWith(h.path()) || h.path().startsWith(w.normalize()));
      assertThat(allowed.contains(w.normalize())).as(w.toString()).isEqualTo(clear);
    }
  }

  @Property
  void theCachesHoldNoSecretAndAreAllowed(@ForAll Sandbox.Kind kind) {
    var caches = Sandbox.caches(HOME, kind);
    assertThat(Sandbox.allowed(caches, SECRETS)).isEqualTo(caches);
    assertThat(caches).allMatch(c -> c.startsWith(HOME));
  }

  @Example
  void theCachesAreTheBuildToolsOnes() {
    assertThat(Sandbox.caches(HOME, Sandbox.Kind.SEATBELT))
        .contains(
            HOME.resolve(".m2"),
            HOME.resolve(".gradle"),
            HOME.resolve(".npm"),
            HOME.resolve(".pnpm-store"),
            HOME.resolve(".local/share/pnpm"),
            HOME.resolve(".yarn"),
            HOME.resolve(".cache"),
            HOME.resolve(".cargo/registry"),
            HOME.resolve(".cargo/git"),
            HOME.resolve("go/pkg"),
            HOME.resolve("Library/Caches"))
        .doesNotContain(HOME.resolve(".rustup"), HOME.resolve(".cargo"));
    assertThat(Sandbox.caches(HOME, Sandbox.Kind.BUBBLEWRAP))
        .doesNotContain(HOME.resolve("Library/Caches"));
    assertThat(Sandbox.caches(HOME, Sandbox.Kind.NONE)).isEmpty();
  }

  @Example
  void theUsersFoldersReadHomeAndDropRelativeOnes() {
    assertThat(Sandbox.folders(List.of("~", "~/a/../b", "/opt/x", "rel", ""), HOME))
        .containsExactly(HOME, HOME.resolve("b"), Path.of("/opt/x"));
  }

  @Property
  void optionsKeepEachFolderOnceWithoutBlanks(
      @ForAll("written") List<String> written, @ForAll boolean on, @ForAll boolean network) {
    var o = new Sandbox.Options(on, network, written);
    assertThat(o.folders()).doesNotHaveDuplicates().noneMatch(String::isBlank);
    assertThat(o.folders(o.folders())).isEqualTo(o);
  }
}
