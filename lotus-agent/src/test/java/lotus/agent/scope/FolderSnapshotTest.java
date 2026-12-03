package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.agent.AgentEvent;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** What a shell command changed: the files it added, removed and edited, with their text before. */
class FolderSnapshotTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("snapshot");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** Nothing changed is nothing; every change, addition and removal is named once. */
    @Property(tries = 300)
    void changedNamesEveryDifference(@ForAll Map<@IntRange(max = 20) Integer, @IntRange(max = 3) Integer> a,
                                     @ForAll Map<@IntRange(max = 20) Integer, @IntRange(max = 3) Integer> b) {
        var before = new HashMap<String, FolderSnapshot.Stamp>();
        a.forEach((k, v) -> before.put("f" + k, new FolderSnapshot.Stamp(v, 0)));
        var after = new HashMap<String, FolderSnapshot.Stamp>();
        b.forEach((k, v) -> after.put("f" + k, new FolderSnapshot.Stamp(v, 0)));
        assertThat(FolderSnapshot.changed(before, before)).isEmpty();
        var changed = FolderSnapshot.changed(before, after);
        for (var k : java.util.stream.Stream.concat(before.keySet().stream(), after.keySet().stream()).distinct().toList()) {
            assertThat(changed.contains(k)).isEqualTo(!java.util.Objects.equals(before.get(k), after.get(k)));
        }
        assertThat(changed).doesNotHaveDuplicates().isSorted();
    }

    private void git(String... args) throws IOException, InterruptedException {
        var command = new java.util.ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@example.com"));
        command.addAll(List.of(args));
        var p = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertThat(p.waitFor()).isZero();
    }

    /** A command's edits show with the text before it, even over an edit not yet committed. */
    @Example
    void aCommandsEditsShowWithTheirTextBefore() throws Exception {
        git("init", "-q");
        Files.writeString(root.resolve("a.txt"), "one\n");
        Files.writeString(root.resolve("gone.txt"), "bye\n");
        git("add", ".");
        git("commit", "-q", "-m", "start");
        Files.writeString(root.resolve("a.txt"), "two\n"); // not committed
        Files.writeString(root.resolve("loose.txt"), "untracked\n");
        var before = FolderSnapshot.take(root);
        Thread.sleep(5);
        Files.writeString(root.resolve("a.txt"), "three\n");
        Files.writeString(root.resolve("new.txt"), "made\n");
        Files.delete(root.resolve("gone.txt"));
        Files.writeString(root.resolve("loose.txt"), "changed\n");
        Files.createDirectories(root.resolve("target"));
        Files.writeString(root.resolve("target/out.class"), "build output");
        var changes = before.since();
        assertThat(changes.files()).containsExactlyInAnyOrder(
                new AgentEvent.FileChanged("a.txt", "two\n", "three\n"),
                new AgentEvent.FileChanged("new.txt", "", "made\n"),
                new AgentEvent.FileChanged("gone.txt", "bye\n", ""));
        assertThat(changes.unknown()).containsExactly("loose.txt");
        assertThat(changes.note()).contains("a.txt").contains("loose.txt").doesNotContain("target");
    }

    /** The execute tool reports what its command changed. */
    @Example
    void theExecuteToolReportsWhatItsCommandChanged() throws Exception {
        Files.writeString(root.resolve("x.txt"), "");
        var tools = new ProjectTools(root);
        var events = new java.util.ArrayList<AgentEvent>();
        tools.listen("s1", events::add);
        var ctx = io.agentscope.core.agent.RuntimeContext.builder().userId("u").sessionId("s1").build();
        var out = tools.execute(ctx, "printf 'made\\n' > made.txt", 30);
        assertThat(events).containsExactly(new AgentEvent.FileChanged("made.txt", "", "made\n"));
        assertThat(out).contains("Files changed by the command: made.txt");
    }

    /** The names a note carries are the names read back from a command's output, wherever the note sits in it. */
    @Property(tries = 300)
    void aNotesNamesReadBack(@ForAll List<@net.jqwik.api.constraints.AlphaChars @net.jqwik.api.constraints.StringLength(min = 1, max = 8) String> names,
                             @ForAll @net.jqwik.api.constraints.AlphaChars String output) {
        var note = new FolderSnapshot.Changes(List.of(), names).note();
        assertThat(FolderSnapshot.Changes.named("Exit code 0\n" + output + "\n" + note)).isEqualTo(names);
        assertThat(FolderSnapshot.Changes.named("Exit code 0\n" + output)).isEmpty();
    }

    /** A picture the command wrote has no text to diff, but it is named; so is an empty file. */
    @Example
    void aPictureAndAnEmptyFileAreNamed() throws Exception {
        var before = FolderSnapshot.take(root);
        Thread.sleep(5);
        Files.write(root.resolve("logo.png"), new byte[] {(byte) 0x89, 'P', 'N', 'G', 0, 1, 2});
        Files.writeString(root.resolve("empty.txt"), "");
        var changes = before.since();
        assertThat(changes.files()).isEmpty();
        assertThat(changes.unknown()).containsExactlyInAnyOrder("logo.png", "empty.txt");
        assertThat(FolderSnapshot.Changes.named("Exit code 0\n" + changes.note()))
                .containsExactlyInAnyOrder("logo.png", "empty.txt");
    }

    /** A command that never ends is killed at its limit and gives nothing, and one that prints is read whole. */
    @Example
    void aHungCommandIsKilledAtItsLimitAndCannotHoldTheCallerUp() {
        long t0 = System.nanoTime();
        assertThat(FolderSnapshot.run(List.of("sleep", "30"), root, java.time.Duration.ofMillis(300))).isEmpty();
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5_000);
        assertThat(FolderSnapshot.run(List.of("sh", "-c", "printf 'a%.0s' $(seq 1 100000)"), root,
                java.time.Duration.ofSeconds(10))).hasValueSatisfying(t -> assertThat(t).hasSize(100_000));
        assertThat(FolderSnapshot.run(List.of("sh", "-c", "exit 1"), root, java.time.Duration.ofSeconds(10))).isEmpty();
    }
}
