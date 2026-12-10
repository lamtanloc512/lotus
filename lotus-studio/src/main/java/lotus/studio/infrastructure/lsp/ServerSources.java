package lotus.studio.infrastructure.lsp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Platform;
import lotus.studio.domain.lsp.Version;

/**
 * The language servers Lotuspad can fetch and keep itself, where each comes from, and how to start
 * it, as pure data and pure readers of what the publishers print. Value (FP); the one effect,
 * asking a publisher for a page, is the {@link Fetch} the caller passes in.
 *
 * <p>Sources (all over HTTPS; a sum is checked whenever the publisher gives one):
 *
 * <ul>
 *   <li>Java: Eclipse JDT LS (EPL-2.0), the newest build in {@code
 *       download.eclipse.org/jdtls/snapshots} ({@code latest.txt} names the file; a {@code .sha256}
 *       lies beside it).
 *   <li>Scala: Metals (Apache-2.0) from Maven Central; Coursier's launcher (Apache-2.0, a GitHub
 *       release, checked by the digest GitHub gives) fetches its class path, each jar checked by
 *       Maven Central's sums.
 *   <li>Kotlin: JetBrains' Kotlin language server (a free JetBrains licence; its source is
 *       Apache-2.0), the VS Code package of the newest GitHub release, from JetBrains' download
 *       server ({@code .sha256} beside it). It carries its own Java runtime.
 *   <li>Rust: rust-analyzer (MIT or Apache-2.0), GitHub release, checked by its digest.
 *   <li>C and C++: clangd (Apache-2.0 with LLVM exceptions), the clangd GitHub release, checked by
 *       its digest.
 *   <li>Gradle build scripts: Microsoft's Gradle Language Server (MIT), the newest VS Code package
 *       of {@code vscjava.vscode-gradle} on Open VSX, checked by the {@code .sha256} Open VSX keeps
 *       beside it. It speaks over a Unix domain socket it is given, not its standard streams; not
 *       on Windows, where it takes a named pipe.
 * </ul>
 *
 * <p>Lombok (MIT) comes from Maven Central, checked by the SHA-1 Maven Central keeps beside it (the
 * one sum published for it), and is given to JDT LS as a Java agent ({@link #lombok}).
 *
 * <p>Laws ({@code ServerSourcesTest}): a release's version is a safe folder name and its address is
 * HTTPS, whatever the page said; the newest stable Metals version is never a pre-release when a
 * stable one exists.
 */
public final class ServerSources {

  private ServerSources() {}

  /**
   * How a publisher's pages are read: the text at an address. Blocks; may throw when the network
   * fails.
   */
  @FunctionalInterface
  interface Fetch {

    /** The text at {@code uri}. */
    String text(URI uri) throws IOException;
  }

  /** What a server is started from. */
  enum Kind {
    JDTLS,
    METALS,
    KOTLIN,
    RUST_ANALYZER,
    CLANGD,
    GRADLE
  }

  /**
   * A server Lotuspad can install.
   *
   * @param id the language it serves, as {@link LspClients.Spec} names it
   * @param name what the user is told it is
   * @param license how it is licensed
   * @param kind where it comes from and how it is started
   * @param note a line the user reads before it is fetched, or {@code ""}
   */
  public record Source(String id, String name, String license, Kind kind, String note) {
    public Source {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(license, "license");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(note, "note");
    }
  }

  /** The servers that can be installed, by language. Java, Scala and Kotlin are built in. */
  static final List<Source> ALL =
      List.of(
          new Source("java", "Eclipse JDT Language Server", "EPL-2.0", Kind.JDTLS, ""),
          new Source("scala", "Metals", "Apache-2.0", Kind.METALS, ""),
          new Source(
              "kotlin",
              "Kotlin Language Server by JetBrains",
              "JetBrains free plugin licence",
              Kind.KOTLIN,
              "About 370 MB to download and 1.2 GB on disk, with its own Java runtime."),
          new Source("rust", "rust-analyzer", "MIT or Apache-2.0", Kind.RUST_ANALYZER, ""),
          new Source("c", "clangd", "Apache-2.0 with LLVM exceptions", Kind.CLANGD, ""),
          new Source("gradle", "Gradle Language Server by Microsoft", "MIT", Kind.GRADLE, ""));

  /** The languages whose servers need no setup: Lotuspad fetches them when a file opens. */
  public static final List<String> BUILT_IN = List.of("java", "scala", "kotlin", "gradle");

  /** The source for {@code language}, if Lotuspad can install one. */
  public static Optional<Source> of(String language) {
    return ALL.stream().filter(s -> s.id().equals(language)).findFirst();
  }

  /** The machine a server is for. */
  public record Target(Platform os, boolean arm) {

    /** This machine. */
    public static Target current() {
      var arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
      return new Target(Platform.current(), arch.contains("aarch64") || arch.contains("arm64"));
    }
  }

  /**
   * A file to download.
   *
   * @param url where it is, over HTTPS
   * @param file the name it is kept under (and the format is read from)
   * @param format how it is unpacked
   * @param sum the sum the publisher gave, if it gave one in the page already
   * @param sumUrl a file holding the sum, if the publisher keeps it beside the download
   */
  public record Artifact(
      URI url, String file, Archive.Format format, Optional<Checksum> sum, Optional<URI> sumUrl) {
    public Artifact {
      Objects.requireNonNull(url, "url");
      if (!"https".equalsIgnoreCase(url.getScheme())) {
        throw new IllegalArgumentException("not an https address: " + url);
      }
      sumUrl.ifPresent(u -> {
        if (!"https".equalsIgnoreCase(u.getScheme())) {
          throw new IllegalArgumentException("not an https address: " + u);
        }
      });
      Objects.requireNonNull(format, "format");
      if (!SAFE.matcher(file).matches()) {
        throw new IllegalArgumentException("not a safe file name: " + file);
      }
    }

    /** Whether the publisher gave a sum to check. */
    boolean verifiable() {
      return sum.isPresent() || sumUrl.isPresent();
    }
  }

  /**
   * What to install: a version, the file, and what runs after it is unpacked.
   *
   * @param version the version, a safe folder name
   * @param artifact the file to download
   * @param coursier the Maven coordinates whose class path Coursier fetches after the launcher is
   *     unpacked, if any
   */
  public record Release(String version, Artifact artifact, Optional<String> coursier) {
    public Release {
      if (!SAFE.matcher(version).matches()) {
        throw new IllegalArgumentException("not a safe version: " + version);
      }
      Objects.requireNonNull(artifact, "artifact");
      Objects.requireNonNull(coursier, "coursier");
    }

    Release(String version, Artifact artifact) {
      this(version, artifact, Optional.empty());
    }
  }

  /**
   * A name that can be a folder or a file anywhere: letters, digits and {@code . _ + -}, not
   * starting with a dot.
   */
  static final Pattern SAFE = Pattern.compile("[A-Za-z0-9_+][A-Za-z0-9._+-]{0,127}");

  // ---- what is newest
  // -----------------------------------------------------------------------------

  static final URI JDTLS_LATEST =
      URI.create("https://download.eclipse.org/jdtls/snapshots/latest.txt");
  static final URI METALS_VERSIONS =
      URI.create("https://repo1.maven.org/maven2/org/scalameta/metals_2.13/maven-metadata.xml");
  static final URI COURSIER_LATEST =
      URI.create("https://api.github.com/repos/coursier/coursier/releases/latest");
  static final URI KOTLIN_LATEST =
      URI.create("https://api.github.com/repos/Kotlin/kotlin-lsp/releases/latest");
  static final URI RUST_LATEST =
      URI.create("https://api.github.com/repos/rust-lang/rust-analyzer/releases/latest");
  static final URI CLANGD_LATEST =
      URI.create("https://api.github.com/repos/clangd/clangd/releases/latest");
  static final URI GRADLE_LATEST =
      URI.create("https://open-vsx.org/api/vscjava/vscode-gradle/latest");
  public static final URI LOMBOK_VERSIONS =
      URI.create("https://repo1.maven.org/maven2/org/projectlombok/lombok/maven-metadata.xml");

  /** The newest release of {@code source} for {@code target}, as its publisher's pages say. */
  static Release latest(Source source, Target target, Fetch fetch) throws IOException {
    try {
      return switch (source.kind()) {
        case JDTLS -> jdtls(fetch.text(JDTLS_LATEST));
        case METALS -> metals(fetch.text(METALS_VERSIONS), fetch.text(COURSIER_LATEST));
        case KOTLIN -> kotlin(fetch.text(KOTLIN_LATEST), target);
        case RUST_ANALYZER -> rustAnalyzer(fetch.text(RUST_LATEST), target);
        case CLANGD -> clangd(fetch.text(CLANGD_LATEST), target);
        case GRADLE -> gradle(fetch.text(GRADLE_LATEST));
      };
    } catch (IllegalArgumentException | IllegalStateException | JsonParseException e) {
      throw new IOException(
          "could not read what " + source.name() + "'s publisher says: " + e.getMessage(), e);
    }
  }

  /** Just the newest version, which needs one page for the servers whose version is in it. */
  static String latestVersion(Source source, Target target, Fetch fetch) throws IOException {
    return latest(source, target, fetch).version();
  }

  private static final Pattern JDTLS_FILE =
      Pattern.compile("(jdt-language-server-(\\S+)\\.tar\\.gz)");

  /**
   * JDT LS: {@code latest.txt} names the tarball ({@code
   * jdt-language-server-1.64.0-202612022318.tar.gz}).
   */
  static Release jdtls(String latestTxt) {
    var m = JDTLS_FILE.matcher(latestTxt.strip());
    if (!m.find()) {
      throw new IllegalArgumentException("latest.txt names no tarball: " + abbreviate(latestTxt));
    }
    var url = URI.create("https://download.eclipse.org/jdtls/snapshots/" + m.group(1));
    return new Release(
        m.group(2),
        new Artifact(
            url,
            m.group(1),
            Archive.Format.TAR_GZ,
            Optional.empty(),
            Optional.of(URI.create(url + ".sha256"))));
  }

  private static final Pattern VERSION_TAG = Pattern.compile("<version>([^<]+)</version>");

  /**
   * The newest stable version Maven Central lists in {@code maven-metadata.xml}; a pre-release only
   * if there is no other.
   */
  static String newestStable(String metadata) {
    var all = new ArrayList<Version>();
    var m = VERSION_TAG.matcher(metadata);
    while (m.find()) {
      all.add(new Version(m.group(1).strip()));
    }
    var stable = all.stream().filter(v -> !v.preRelease()).max(Comparator.naturalOrder());
    return stable
        .or(() -> all.stream().max(Comparator.naturalOrder()))
        .orElseThrow(() -> new IllegalArgumentException("no versions listed"))
        .text();
  }

  /**
   * Metals: the newest stable version, fetched through Coursier's launcher ({@code coursierRelease}
   * is GitHub's JSON).
   */
  static Release metals(String metadata, String coursierRelease) {
    var version = newestStable(metadata);
    var launcher = githubAsset(coursierRelease, "coursier");
    return new Release(
        version,
        new Artifact(
            launcher.url(), "coursier.jar", Archive.Format.RAW, launcher.sum(), Optional.empty()),
        Optional.of("org.scalameta:metals_2.13:" + version));
  }

  private static final Pattern DOWNLOAD =
      Pattern.compile(
          "https://download\\.jetbrains\\.com/language-server/kotlin-server/[^)\\s]*?\\.vsix");

  /** The part of a VS Code package's name that says which machine it is for. */
  static String kotlinSuffix(Target t) {
    return switch (t.os()) {
      case MAC -> t.arm() ? "-mac-aarch64.vsix" : "-mac-amd64.vsix";
      case LINUX -> t.arm() ? "-linux-aarch64.vsix" : "-linux-amd64.vsix";
      case WINDOWS -> t.arm() ? "-win-aarch64.vsix" : "-win-amd64.vsix";
    };
  }

  /**
   * Kotlin: the release's text links the VS Code package for each machine, with its sum beside it
   * ({@code .vsix.sha256}); the tag ({@code kotlin-lsp/v271.3588.0}) is the version. The standalone
   * archives are left out: the Mac one is a {@code .sit}.
   */
  static Release kotlin(String releaseJson, Target target) {
    var json = JsonParser.parseString(releaseJson).getAsJsonObject();
    var tag = json.get("tag_name").getAsString();
    var version = tag.substring(tag.lastIndexOf('/') + 1).replaceFirst("^v", "");
    var body =
        json.has("body") && !json.get("body").isJsonNull() ? json.get("body").getAsString() : "";
    var suffix = kotlinSuffix(target);
    var m = DOWNLOAD.matcher(body);
    while (m.find()) {
      if (m.group().endsWith(suffix)) {
        var url = URI.create(m.group());
        var name = m.group().substring(m.group().lastIndexOf('/') + 1);
        return new Release(
            version,
            new Artifact(
                url,
                name,
                Archive.Format.ZIP,
                Optional.empty(),
                Optional.of(URI.create(url + ".sha256"))));
      }
    }
    throw new IllegalArgumentException("the release lists no package ending " + suffix);
  }

  /**
   * rust-analyzer: the release asset for this machine ({@code
   * rust-analyzer-aarch64-apple-darwin.gz}).
   */
  static Release rustAnalyzer(String releaseJson, Target t) {
    var arch = t.arm() ? "aarch64" : "x86_64";
    var asset =
        switch (t.os()) {
          case MAC -> "rust-analyzer-" + arch + "-apple-darwin.gz";
          case LINUX -> "rust-analyzer-" + arch + "-unknown-linux-gnu.gz";
          case WINDOWS -> "rust-analyzer-" + arch + "-pc-windows-msvc.zip";
        };
    var found = githubAsset(releaseJson, asset);
    var tag = JsonParser.parseString(releaseJson).getAsJsonObject().get("tag_name").getAsString();
    return new Release(
        tag,
        new Artifact(
            found.url(),
            asset,
            Archive.Format.of(asset).orElseThrow(),
            found.sum(),
            Optional.empty()));
  }

  /** clangd: the release asset for this machine ({@code clangd-mac-23.1.0.zip}). */
  static Release clangd(String releaseJson, Target t) {
    var tag = JsonParser.parseString(releaseJson).getAsJsonObject().get("tag_name").getAsString();
    var os =
        switch (t.os()) {
          case MAC -> "mac";
          case LINUX -> "linux";
          case WINDOWS -> "windows";
        };
    var asset = "clangd-" + os + "-" + tag + ".zip";
    var found = githubAsset(releaseJson, asset);
    return new Release(
        tag, new Artifact(found.url(), asset, Archive.Format.ZIP, found.sum(), Optional.empty()));
  }

  /**
   * The Gradle Language Server: Open VSX's JSON for the newest {@code vscjava.vscode-gradle} names
   * its version, the package ({@code files.download}) and its sum ({@code files.sha256}).
   */
  public static Release gradle(String openVsxJson) {
    var json = JsonParser.parseString(openVsxJson).getAsJsonObject();
    var version = json.get("version").getAsString();
    var files = json.getAsJsonObject("files");
    var url = URI.create(files.get("download").getAsString());
    var sum = URI.create(files.get("sha256").getAsString());
    return new Release(
        version,
        new Artifact(
            url,
            "vscode-gradle-" + version + ".vsix",
            Archive.Format.ZIP,
            Optional.empty(),
            Optional.of(sum)));
  }

  /**
   * Lombok to fetch: the newest stable version Maven Central lists ({@code maven-metadata.xml}),
   * its jar and the SHA-1 file beside it.
   *
   * @param version the version, a safe folder name
   * @param jar the jar, over HTTPS
   * @param sha1 the file holding its SHA-1, over HTTPS
   */
  record Lombok(String version, URI jar, URI sha1) {
    Lombok {
      if (!SAFE.matcher(version).matches()) {
        throw new IllegalArgumentException("not a safe version: " + version);
      }
    }
  }

  /**
   * The newest Lombok that {@code metadata} (Maven Central's {@code maven-metadata.xml} for it)
   * lists.
   */
  static Lombok lombok(String metadata) {
    var version = newestStable(metadata);
    var base =
        "https://repo1.maven.org/maven2/org/projectlombok/lombok/"
            + version
            + "/lombok-"
            + version
            + ".jar";
    return new Lombok(version, URI.create(base), URI.create(base + ".sha1"));
  }

  /**
   * A GitHub release asset: its address and the digest GitHub keeps for it ({@code sha256:...}).
   */
  record Asset(URI url, Optional<Checksum> sum) {}

  /** The asset called {@code name} in a GitHub release's JSON. */
  static Asset githubAsset(String releaseJson, String name) {
    JsonObject json = JsonParser.parseString(releaseJson).getAsJsonObject();
    if (!json.has("assets")) {
      throw new IllegalArgumentException(
          "the release has no assets"
              + (json.has("message") ? " (" + json.get("message").getAsString() + ")" : ""));
    }
    for (var a : json.getAsJsonArray("assets")) {
      var o = a.getAsJsonObject();
      if (o.get("name").getAsString().equals(name)) {
        var digest =
            o.has("digest") && !o.get("digest").isJsonNull()
                ? Checksum.parse(o.get("digest").getAsString())
                : Optional.<Checksum>empty();
        return new Asset(URI.create(o.get("browser_download_url").getAsString()), digest);
      }
    }
    throw new IllegalArgumentException("the release has no asset " + name);
  }

  private static String abbreviate(String s) {
    var one = s.strip().replaceAll("\\s+", " ");
    return one.length() > 80 ? one.substring(0, 80) + "…" : one;
  }

  // ---- starting
  // --------------------------------------------------------------------------------------

  /**
   * What an installation holds, for working out its command.
   *
   * @param dir the folder
   * @param files every file in it, as a path below {@code dir} with {@code /}
   * @param classpath for Metals: the jars' paths below {@code dir}, one per line, as the install
   *     wrote them
   */
  public record Installation(Path dir, List<String> files, Optional<String> classpath) {
    public Installation {
      files = List.copyOf(files);
    }
  }

  /** Where Metals' class path is kept, below the install folder. */
  static final String CLASSPATH_FILE = "classpath.txt";

  /**
   * The command that starts the server of {@code source} from {@code install}, or empty when the
   * installation lacks what it needs (so a half-made one is never started).
   *
   * @param jvm the Java Lotuspad runs on, for the servers that are Java programs
   */
  public static Optional<List<String>> command(
      Source source, Target target, Installation install, Path jvm) {
    var dir = install.dir();
    return switch (source.kind()) {
      case JDTLS -> {
        var launcher =
            install.files().stream()
                .filter(f ->
                    f.startsWith("plugins/org.eclipse.equinox.launcher_") && f.endsWith(".jar"))
                .sorted()
                .reduce((a, b) -> b);
        var config = jdtlsConfig(install.files(), target);
        if (launcher.isEmpty() || config.isEmpty()) {
          yield Optional.empty();
        }
        yield Optional.of(
            java(
                jvm,
                "-Declipse.application=org.eclipse.jdt.ls.core.id1",
                "-Dosgi.bundles.defaultStartLevel=4",
                "-Declipse.product=org.eclipse.jdt.ls.core.product",
                "-Dfile.encoding=UTF-8",
                "-Xmx1G",
                "--add-modules=ALL-SYSTEM",
                "--add-opens",
                "java.base/java.util=ALL-UNNAMED",
                "--add-opens",
                "java.base/java.lang=ALL-UNNAMED",
                "-jar",
                dir.resolve(launcher.get()).toString(),
                "-configuration",
                dir.resolve(config.get()).toString()));
      }
      case METALS ->
          install
              .classpath()
              .filter(c -> !c.isBlank())
              .map(c -> {
                var jars =
                    c.lines()
                        .filter(l -> !l.isBlank())
                        .map(l -> dir.resolve(l).toString())
                        .toList();
                return java(
                    jvm,
                    "-Xss4m",
                    "-Xms100m",
                    "-Dfile.encoding=UTF-8",
                    "-cp",
                    String.join(File.pathSeparator, jars),
                    "scala.meta.metals.Main");
              });
      case KOTLIN -> {
        var exe =
            "extension/server/bin/intellij-server"
                + (target.os() == Platform.WINDOWS ? ".exe" : "");
        yield install.files().contains(exe)
            ? Optional.of(List.of(dir.resolve(exe).toString(), "--stdio"))
            : Optional.empty();
      }
      case RUST_ANALYZER -> {
        var exe = "rust-analyzer" + (target.os() == Platform.WINDOWS ? ".exe" : "");
        yield install.files().contains(exe)
            ? Optional.of(List.of(dir.resolve(exe).toString()))
            : Optional.empty();
      }
      case CLANGD -> {
        var exe = "/bin/clangd" + (target.os() == Platform.WINDOWS ? ".exe" : "");
        yield install.files().stream()
            .filter(f -> f.endsWith(exe))
            .sorted()
            .findFirst()
            .map(f -> List.of(dir.resolve(f).toString()));
      }
      case GRADLE -> {
        // the server jar's manifest names the rest of its class path; the socket's path follows
        // (LspClients)
        var jar = "extension/lib/gradle-server.jar";
        yield target.os() != Platform.WINDOWS && install.files().contains(jar)
            ? Optional.of(
                java(
                    jvm,
                    "-Xmx512m",
                    "-cp",
                    dir.resolve(jar).toString(),
                    "com.microsoft.gradle.GradleLanguageServer"))
            : Optional.empty();
      }
    };
  }

  /**
   * A Java server started on {@code jvm} with {@code args}, as a background process: headless, so
   * on macOS it never shows in the Dock, whichever program {@code jvm} is (the app's own launcher
   * too).
   */
  static List<String> java(Path jvm, String... args) {
    var c = new ArrayList<String>();
    c.add(jvm.toString());
    c.addAll(HEADLESS);
    c.addAll(List.of(args));
    return List.copyOf(c);
  }

  /** The options that keep a Java server out of the Dock and the menu bar. */
  static final List<String> HEADLESS =
      List.of("-Djava.awt.headless=true", "-Dapple.awt.UIElement=true");

  /**
   * JDT LS's configuration folder for the machine: {@code config_mac_arm}, {@code config_linux},
   * {@code config_win}...
   */
  static Optional<String> jdtlsConfig(List<String> files, Target t) {
    var base =
        switch (t.os()) {
          case MAC -> "config_mac";
          case LINUX -> "config_linux";
          case WINDOWS -> "config_win";
        };
    var candidates = t.arm() ? List.of(base + "_arm", base) : List.of(base);
    for (var c : candidates) {
      if (files.stream().anyMatch(f -> f.startsWith(c + "/"))) {
        return Optional.of(c);
      }
    }
    return Optional.empty();
  }

  /**
   * {@code classpath}, the jars' absolute paths joined by {@code separator}, as paths below {@code
   * base}, one per line; what a folder that moves (the install is made in a temporary folder) can
   * keep. Jars outside {@code base} are an error: the install would not survive the folder's
   * removal.
   */
  static String relativize(String classpath, Path base, String separator) {
    var out = new ArrayList<String>();
    for (var jar : classpath.strip().split(Pattern.quote(separator))) {
      if (jar.isBlank()) {
        continue;
      }
      var p = Path.of(jar).toAbsolutePath().normalize();
      if (!p.startsWith(base)) {
        throw new IllegalArgumentException("a jar outside the install folder: " + jar);
      }
      out.add(base.relativize(p).toString().replace('\\', '/'));
    }
    return String.join("\n", out);
  }
}
