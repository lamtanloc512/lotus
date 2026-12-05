package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.agent.AgentEvent;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.api.Result;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Sessions as files: written whole, then added to, listed from their heads and ends, and read back or refused with a reason. */
class SessionFilesTest {

    private Path dir;

    @BeforeTry
    void folder() throws IOException {
        dir = Files.createTempDirectory("sessions").resolve("sessions");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(dir.getParent())) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private SessionFiles files() {
        return new SessionFiles(dir, 1_700_000_000_000L, () -> 42L);
    }

    private static Session asked(String request) {
        var changed = Session.apply(Session.start("s1", Session.Mode.ACCEPT_EDITS).ask(request),
                new AgentEvent.FileChanged("a.txt", "", "new\n"));
        return Session.apply(changed, new AgentEvent.Finished("", false));
    }

    @Example
    void aSavedSessionIsListedAndReadBack() throws IOException {
        var store = files();
        var name = store.name("s1");
        store.save(name, asked("Add a file"), Path.of("/work/app"));
        var listed = store.list();
        assertThat(listed).hasSize(1);
        assertThat(listed.getFirst().file()).isEqualTo(name);
        assertThat(listed.getFirst().summary()).isInstanceOfSatisfying(Result.Ok.class, ok ->
                assertThat(ok.value()).isEqualTo(new lotus.agent.SessionCodec.Summary("s1", "Add a file", "/work/app", 42, 2, 1))); // the request and its checkpoint
        var back = ((Result.Ok<lotus.agent.SavedSession>) store.load(name)).value();
        assertThat(back.session().items()).hasSize(2);
        assertThat(back.session().items().get(1)).isInstanceOf(lotus.agent.Session.Checkpoint.class);
        assertThat(back.session().changes()).containsEntry("a.txt", new FileChange("a.txt", "", "new\n"));
        assertThat(back.root()).isEqualTo("/work/app");
    }

    /** Saving again keeps one file, read as the last save; no temporary file is left behind. */
    @Example
    void savingAgainKeepsOneFileAndLeavesNoTemporaryFile() throws IOException {
        var store = files();
        var name = store.name("s1");
        store.save(name, asked("first"), Path.of("/p"));
        store.save(name, asked("second"), Path.of("/p"));
        assertThat(store.list()).hasSize(1);
        try (var names = Files.list(dir)) {
            assertThat(names.map(p -> p.getFileName().toString()).toList()).containsExactly(name + ".session");
        }
        assertThat(((Result.Ok<lotus.agent.SavedSession>) store.load(name)).value().session().title()).isEqualTo("second");
    }

    @Example
    void aLateSaveCannotUndoARenameOrRecreateADeletedSession() throws IOException {
        var store = files();
        var name = store.name("s1");
        var root = Path.of("/p");
        var before = asked("Original title");
        var renamed = before.titled("New title");
        store.save(name, renamed, root, 2);
        store.save(name, before, root, 1);
        assertThat(store.load(name)).isInstanceOfSatisfying(Result.Ok.class, ok ->
                assertThat(((lotus.agent.SavedSession) ok.value()).session()).isEqualTo(renamed));

        store.delete(name);
        store.save(name, renamed, root, 3);
        assertThat(store.list()).isEmpty();
    }

    /** A failed write leaves the old file: here the new text cannot be moved into place over a folder. */
    @Example
    void aFailedWriteKeepsTheOldFileAndNoTemporaryFile() throws IOException {
        var store = files();
        var name = store.name("s1");
        store.save(name, asked("kept"), Path.of("/p"));
        net.jqwik.api.Assume.that(Files.getFileStore(dir).supportsFileAttributeView("posix")
                && !"root".equals(System.getProperty("user.name")));
        var target = dir.resolve(name + ".session");
        var saved = Files.readString(target);
        Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
        var nextRun = files(); // writes the whole file, as the first save of a run does
        try {
            assertThatThrownBy(() -> nextRun.save(name, asked("lost"), Path.of("/p"))).isInstanceOf(IOException.class);
        } finally {
            Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        assertThat(Files.readString(target)).isEqualTo(saved);
        try (var names = Files.list(dir)) {
            assertThat(names.count()).isEqualTo(1);
        }
    }

    /**
     * A session saved turn after turn: each later save adds a block of what changed, the list names the last title,
     * and the file is written whole again once its blocks outgrow it, or when something else changed it.
     */
    @Example
    void laterSavesAddBlocksUntilTheyOutgrowTheFile() throws IOException {
        var store = files();
        var name = store.name("s1");
        var target = dir.resolve(name + ".session");
        var file = "a line of the file\n".repeat(400);
        var s = asked("start");
        store.save(name, s, Path.of("/p"));
        long whole = Files.size(target);
        long before = whole;
        for (int turn = 0; turn < 3; turn++) {
            s = Session.apply(s.ask("turn " + turn), new AgentEvent.FileChanged("b.txt", file + turn, file + (turn + 1)));
            s = Session.apply(s, new AgentEvent.Finished("", false));
            store.save(name, s.titled("Title " + turn), Path.of("/p"));
            long size = Files.size(target);
            assertThat(size - before).isLessThan(file.length() / 4 + (turn == 0 ? file.length() : 0));
            assertThat(Files.readString(target)).startsWith(Files.readString(target).substring(0, (int) whole));
            before = size;
        }
        var last = s.titled("Title 2");
        assertThat(((Result.Ok<lotus.agent.SavedSession>) store.load(name)).value().session()).isEqualTo(last);
        assertThat(store.list().getFirst().summary()).isInstanceOfSatisfying(Result.Ok.class, ok ->
                assertThat(((lotus.agent.SessionCodec.Summary) ok.value()).title()).isEqualTo("Title 2"));

        Files.writeString(target, "\n", java.nio.file.StandardOpenOption.APPEND); // another hand on the file
        store.save(name, last.titled("Rewritten"), Path.of("/p"));
        assertThat(Files.readString(target)).doesNotContain("\nblock\t");
        assertThat(((Result.Ok<lotus.agent.SavedSession>) store.load(name)).value().session().title()).isEqualTo("Rewritten");

        var grown = last;
        for (int i = 0; i < 400 && !Files.readString(target).contains("\nblock\t"); i++) {
            grown = Session.apply(grown.ask("more " + i), new AgentEvent.Finished("", false));
            store.save(name, grown, Path.of("/p"));
        }
        long wholeAgain = 0;
        for (int i = 0; i < 4000; i++) {
            grown = Session.apply(grown.ask("x".repeat(200) + i), new AgentEvent.Finished("", false));
            store.save(name, grown, Path.of("/p"));
            if (!Files.readString(target).contains("\nblock\t")) {
                wholeAgain = i;
                break;
            }
        }
        assertThat(wholeAgain).isPositive();
        assertThat(((Result.Ok<lotus.agent.SavedSession>) store.load(name)).value().session()).isEqualTo(grown);
    }

    @Example
    void aDamagedFileAndANewerOneAreListedWithTheReason() throws IOException {
        var store = files();
        store.save(store.name("s1"), asked("fine"), Path.of("/p"));
        Files.writeString(dir.resolve("broken.session"), "lotus-session\t1\nid\ts9\n");
        Files.writeString(dir.resolve("future.session"), "lotus-session\t" + (lotus.agent.SessionCodec.VERSION + 1) + "\nwhatever\n");
        Files.writeString(dir.resolve("notes.txt"), "not a session");
        var listed = store.list().stream().collect(java.util.stream.Collectors.toMap(SessionStore.Entry::file, e -> e));
        assertThat(listed).containsOnlyKeys(store.name("s1"), "broken", "future");
        assertThat(listed.get("broken").summary()).isInstanceOfSatisfying(Result.Err.class,
                e -> assertThat(e.message()).contains("line"));
        assertThat(listed.get("future").summary()).isInstanceOfSatisfying(Result.Err.class,
                e -> assertThat(e.message()).contains("newer Lotuspad"));
        assertThat(store.load("future")).isInstanceOf(Result.Err.class);
        assertThat(store.load("broken")).isInstanceOf(Result.Err.class);
        Files.write(dir.resolve("bytes.session"), new byte[] {(byte) 0xff, (byte) 0xfe, 0});
        assertThat(store.load("bytes")).isInstanceOf(Result.Err.class);
    }

    @Example
    void anEmptyOrMissingFolderListsNothing() throws IOException {
        assertThat(files().list()).isEmpty();
        Files.createDirectories(dir);
        assertThat(files().list()).isEmpty();
    }

    @Property(tries = 20)
    void fileNamesCannotLeaveTheFolder(@ForAll("bad") String name) {
        var store = files();
        assertThatThrownBy(() -> store.save(name, asked("x"), Path.of("/p"))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> store.load(name)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> store.delete(name)).isInstanceOf(IOException.class);
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<String> bad() {
        return net.jqwik.api.Arbitraries.of("../x", "a/b", "..\\x", ".hidden", "");
    }

    /** Two runs of Lotuspad both call their first session s1: their files differ. */
    @Example
    void twoLaunchesNeverShareAFile() {
        var a = new SessionFiles(dir, 1_700_000_000_000L, () -> 1L);
        var b = new SessionFiles(dir, 1_700_000_000_000L, () -> 1L);
        assertThat(a.name("s1")).isNotEqualTo(b.name("s1")).startsWith("20231114-221320-");
    }

    @Example
    void deletingTakesTheFileAwayAndIsQuietWhenItIsGone() throws IOException {
        var store = files();
        var name = store.name("s1");
        store.save(name, asked("x"), Path.of("/p"));
        store.delete(name);
        store.delete(name);
        assertThat(store.list()).isEmpty();
    }

    @Example
    void concurrentSavesOfOneSessionLeaveOneWholeFile() throws Exception {
        var store = files();
        var name = store.name("s1");
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 50; i++) {
                var s = asked("request " + i);
                jobs.add(pool.submit(() -> {
                    store.save(name, s, Path.of("/p"));
                    return null;
                }));
            }
            for (var j : jobs) {
                j.get();
            }
        }
        assertThat(store.load(name)).isInstanceOf(Result.Ok.class);
        assertThat(store.list()).hasSize(1);
    }
}
