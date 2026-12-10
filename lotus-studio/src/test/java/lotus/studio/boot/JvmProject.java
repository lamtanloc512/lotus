package lotus.studio.boot;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A Java project's world for the end-to-end tests of External Libraries (ADR 0100): a JDK whose
 * {@code lib/src.zip} holds {@code java.lang.Object}, a Maven repository holding gson's jar and its
 * sources jar, and the library copies a Java server would keep for {@code java.lang.Object} and
 * {@code com.google.gson.Gson}. {@link #serve} hands them to a {@link FakeLanguages}; {@link
 * #close} puts {@code maven.repo.local} back and deletes it all.
 */
final class JvmProject implements AutoCloseable {

  /** The group, artifact and version of the jar on the class path. */
  static final String GSON = "com.google.code.gson:gson";

  static final String VERSION = "2.10.1";

  final Path base;
  final Path jdk;
  final Path jar;
  final Path sourcesJar;
  final Path objectCopy;
  final Path gsonCopy;
  final Path keptIn;
  private final String repoBefore;

  JvmProject() throws IOException {
    base = Files.createTempDirectory("studio-jvm").toRealPath();
    jdk = Files.createDirectories(base.resolve("jdk"));
    Files.writeString(jdk.resolve("release"), "JAVA_VERSION=\"25.0.1\"\n");
    zip(
        Files.createDirectories(jdk.resolve("lib")).resolve("src.zip"),
        Map.of(
            "java.base/java/lang/Object.java", "package java.lang;\n\npublic class Object {}\n",
            "java.base/java/lang/String.java", "package java.lang;\n\npublic class String {}\n"));
    var repo = Files.createDirectories(base.resolve("m2"));
    var folder = Files.createDirectories(repo.resolve("com/google/code/gson/gson/" + VERSION));
    jar = folder.resolve("gson-" + VERSION + ".jar");
    zip(jar, Map.of("com/google/gson/Gson.class", "cafebabe"));
    sourcesJar = folder.resolve("gson-" + VERSION + "-sources.jar");
    zip(
        sourcesJar,
        Map.of(
            "com/google/gson/Gson.java",
            "package com.google.gson;\n\npublic final class Gson {}\n",
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\n"));
    var sources = base.resolve("home/.lotus-studio/sources");
    objectCopy =
        Files.createDirectories(sources.resolve("jdt/java.base/0a1b")).resolve("Object.java");
    Files.writeString(objectCopy, "package java.lang;\n\npublic class Object {}\n");
    var address =
        "jdt://contents/java.base/java.lang/Object.class?=project/"
            + URLEncoder.encode(
                jdk + "/lib/jrt-fs.jar`java.base=/java.lang=/Object.class", StandardCharsets.UTF_8);
    Files.writeString(objectCopy.resolveSibling(".uri"), address);
    gsonCopy =
        Files.createDirectories(sources.resolve("jdt/gson-" + VERSION + ".jar/2c3d"))
            .resolve("Gson.java");
    Files.writeString(gsonCopy, "package com.google.gson;\n\npublic final class Gson {}\n");
    keptIn = sources.resolve("jar/gson-" + VERSION + "-sources.jar/4e5f");
    repoBefore = System.getProperty("maven.repo.local");
    System.setProperty("maven.repo.local", repo.toString());
  }

  /** {@code servers}' Java server gives this class path, these sources and keeps entries here. */
  void serve(FakeLanguages servers, Path project) {
    servers.java(
        List.of(jar.toString(), project.resolve("target/classes").toString()),
        Map.of("java.lang.Object", objectCopy, "com.google.gson.Gson", gsonCopy),
        keptIn);
  }

  @Override
  public void close() throws IOException {
    if (repoBefore == null) {
      System.clearProperty("maven.repo.local");
    } else {
      System.setProperty("maven.repo.local", repoBefore);
    }
    try (var walk = Files.walk(base)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static void zip(Path file, Map<String, String> entries) throws IOException {
    try (var out = new ZipOutputStream(Files.newOutputStream(file))) {
      for (var e : entries.entrySet()) {
        out.putNextEntry(new ZipEntry(e.getKey()));
        out.write(e.getValue().getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
      }
    }
  }
}
