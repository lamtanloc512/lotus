package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The session file: every session reads back as written, and no text makes the reader throw. */
class SessionCodecLawsTest {

    private static final List<String> AWKWARD = List.of("", " ", "\n", "\r\n", "\t", "a\tb\nc", "\\", "\\n", "\\u0041",
            "\"quoted\" and 'single'", "{\"path\":\"a.txt\"}", "日本語 tiếng Việt", "🙂 emoji", "\u0000", "\u007f",
            "\ud800", "\udc00x", "end", "item\tuser\tx", "line\u2028separator", "trailing newline\n", "\n\nleading");

    @Provide
    Arbitrary<String> text() {
        return Arbitraries.oneOf(Arbitraries.of(AWKWARD),
                Arbitraries.strings().ofMaxLength(24),
                Arbitraries.strings().all().ofMaxLength(12),
                Combinators.combine(Arbitraries.of(AWKWARD), Arbitraries.of(AWKWARD)).as(String::concat));
    }

    @Provide
    Arbitrary<Session.Item> item() {
        return item(2);
    }

    /** Items, with sub-agents nested at most {@code depth} deep. */
    private Arbitrary<Session.Item> item(int depth) {
        var t = text();
        var plain = flat();
        if (depth == 0) {
            return plain;
        }
        var inner = Combinators.combine(t, t, item(depth - 1).list().ofMaxSize(3), Arbitraries.of(Session.Phase.class), t,
                        changes(), Arbitraries.of(Session.Mode.class), usage()).as(Session::new);
        var agent = Combinators.combine(t, t, t, t, t, Arbitraries.of(Session.AgentState.class),
                Arbitraries.integers().between(0, 100_000), inner).as(Session.SubAgent::new);
        return Arbitraries.frequencyOf(net.jqwik.api.Tuple.of(8, plain), net.jqwik.api.Tuple.of(1, agent));
    }

    private Arbitrary<Session.Item> flat() {
        var t = text();
        return Arbitraries.oneOf(
                t.map(Session.User::new),
                Combinators.combine(t, t).as((id, text) -> new Session.Steer(id, text, true)),
                Combinators.combine(t, t).as(Session.Reply::new),
                Combinators.combine(t, t).as(Session.Thought::new),
                Combinators.combine(t, t, t, t, Arbitraries.of(Session.ToolState.class), t).as(Session.Tool::new),
                Combinators.combine(t, Arbitraries.of(true, false)).as(Session.Notice::new),
                Combinators.combine(t, t).as(Session.Checkpoint::new),
                t.map(Session.Summary::new),
                Combinators.combine(t, Arbitraries.of(Todo.State.class)).as(Todo::new).list().ofMaxSize(4)
                        .map(l -> new Session.Plan(l.stream().filter(x -> !x.text().isEmpty()).toList())));
    }

    @Provide
    Arbitrary<FileChange> change() {
        return Combinators.combine(text(), text(), text(), text()).as(FileChange::new);
    }

    private Arbitrary<LinkedHashMap<String, FileChange>> changes() {
        return Combinators.combine(text(), change()).as(java.util.Map::entry).list().ofMaxSize(4)
                .map(es -> {
                    var m = new LinkedHashMap<String, FileChange>();
                    es.forEach(e -> m.put(e.getKey(), e.getValue()));
                    return m;
                });
    }

    private static Arbitrary<Session.Usage> usage() {
        return Combinators.combine(Arbitraries.integers().between(0, Integer.MAX_VALUE),
                Arbitraries.integers().between(0, Integer.MAX_VALUE),
                Arbitraries.integers().between(0, Integer.MAX_VALUE),
                Arbitraries.integers().between(0, Integer.MAX_VALUE)).as(Session.Usage::new);
    }

    @Provide
    Arbitrary<Session> session() {
        return Combinators.combine(text(), text(), item().list().ofMaxSize(8), Arbitraries.of(Session.Phase.class),
                        text(), changes(), Arbitraries.of(Session.Mode.class), usage())
                .as(Session::new);
    }

    @Provide
    Arbitrary<Session> idle() {
        return session().map(s -> new Session(s.id(), s.title(), s.items(), Session.Phase.IDLE, "", s.changes(),
                s.mode(), s.usage()));
    }

    @Provide
    Arbitrary<Session> busy() {
        return Combinators.combine(session(), Arbitraries.of(Session.Phase.RUNNING, Session.Phase.ASKING))
                .as((s, p) -> new Session(s.id(), s.title(), s.items(), p, s.reply(), s.changes(), s.mode(), s.usage()));
    }

    @Provide
    Arbitrary<SavedSession> saved() {
        return Combinators.combine(session(), text(), Arbitraries.longs()).as((s, r, at) -> new SavedSession(s, r, at));
    }

    /** Whatever was written is read back, as the session stands once the app that wrote it is gone. */
    @Property(tries = 1000)
    void decodeOfEncodeIsTheSession(@ForAll("saved") SavedSession s) {
        var back = SessionCodec.decode(SessionCodec.encode(s));
        assertThat(back).isEqualTo(Result.ok(new SavedSession(s.session().interrupted(), s.root(), s.saved())));
    }

    /** A session that was not working comes back equal to itself. */
    @Property(tries = 1000)
    void anIdleSessionRoundTripsExactly(@ForAll("idle") Session s, @ForAll("text") String root, @ForAll long at) {
        var saved = new SavedSession(s, root, at);
        assertThat(SessionCodec.decode(SessionCodec.encode(saved))).isEqualTo(Result.ok(saved));
    }

    /** A session that was working or waiting comes back idle, its open calls failed, with a notice saying so. */
    @Property(tries = 500)
    void aBusySessionComesBackInterrupted(@ForAll("busy") Session s) {
        var back = ((Result.Ok<SavedSession>) SessionCodec.decode(SessionCodec.encode(new SavedSession(s, "/p", 1))))
                .value().session();
        assertThat(back.phase()).isEqualTo(Session.Phase.IDLE);
        assertThat(back.reply()).isEmpty();
        assertThat(back.items()).last().isEqualTo(new Session.Notice(Session.INTERRUPTED, true));
        assertThat(back.items()).noneMatch(i -> i instanceof Session.Tool t
                && (t.state() == Session.ToolState.RUNNING || t.state() == Session.ToolState.ASKING));
        assertThat(back.changes()).isEqualTo(s.changes());
        assertThat(back.title()).isEqualTo(s.title());
    }

    /** Reading the file's first lines gives what the session list shows. */
    @Property(tries = 500)
    void theSummaryNeedsOnlyTheHead(@ForAll("saved") SavedSession s) {
        var text = SessionCodec.encode(s);
        var head = String.join("\n", List.of(text.split("\n", -1)).subList(0, 11)) + "\n";
        assertThat(SessionCodec.summary(head)).isEqualTo(Result.ok(s.summary()));
        assertThat(SessionCodec.summary(text)).isEqualTo(Result.ok(s.summary()));
    }

    /** A field never holds a tab or a line break, so the file's lines are its records. */
    @Property(tries = 500)
    void everyLineStartsWithAKnownKey(@ForAll("saved") SavedSession s) {
        var lines = SessionCodec.encode(s).split("\n", -1);
        assertThat(lines[lines.length - 1]).isEmpty();
        for (int i = 0; i < lines.length - 1; i++) {
            assertThat(lines[i].split("\t", -1)[0]).isIn("lotus-session", "id", "title", "root", "saved", "phase",
                    "reply", "mode", "usage", "items", "changes", "item", "change", "end");
        }
    }

    /** Text cut short anywhere before its last line break is an error, never an exception or a wrong session. */
    @Property(tries = 300)
    void aCutFileIsAnErrorNotAnException(@ForAll("saved") SavedSession s, @ForAll long seed) {
        var text = SessionCodec.encode(s);
        int cut = (int) Math.floorMod(seed, (long) text.length() - 1); // 0 .. length - 2: the line break is not lost alone
        var decoded = SessionCodec.decode(text.substring(0, cut));
        assertThat(decoded).isInstanceOf(Result.Err.class);
    }

    /** Any bytes at all: a result, never an exception. */
    @Property(tries = 2000)
    void garbageIsAnErrorNotAnException(@ForAll("anything") String junk) {
        assertThat(SessionCodec.decode(junk)).isNotNull();
        assertThat(SessionCodec.summary(junk)).isNotNull();
    }

    @Provide
    Arbitrary<String> anything() {
        return Arbitraries.oneOf(Arbitraries.strings().all().ofMaxLength(80),
                Arbitraries.of("lotus-session\t1\n", "id\tx\n", "\t\t\t", "\\u12", "\n\n\n")
                        .list().ofMaxSize(30).map(l -> String.join("", l)));
    }

    /** One character changed in a good file: still a result, never an exception. */
    @Property(tries = 1000)
    void aDamagedFileIsAResult(@ForAll("saved") SavedSession s, @ForAll long where, @ForAll char c) {
        var text = new StringBuilder(SessionCodec.encode(s));
        text.setCharAt((int) Math.floorMod(where, (long) text.length()), c);
        assertThat(SessionCodec.decode(text.toString())).isNotNull();
    }

    /**
     * The session list reads only a file's head. A long session has more items than the head has lines, and its
     * summary is read all the same (it used to be "a count of 54 does not fit the text").
     */
    @Property(tries = 100)
    void aLongSessionsSummaryNeedsOnlyTheHead(@ForAll("saved") SavedSession s,
                                              @ForAll @net.jqwik.api.constraints.IntRange(min = 12, max = 400) int more) {
        var items = new java.util.ArrayList<>(s.session().items());
        for (int i = 0; i < more; i++) {
            items.add(new Session.User("request " + i));
        }
        var before = s.session();
        var longer = new SavedSession(new Session(before.id(), before.title(), items, before.phase(), before.reply(),
                before.changes(), before.mode(), before.usage()), s.root(), s.saved());
        var text = SessionCodec.encode(longer);
        var head = String.join("\n", List.of(text.split("\n", -1)).subList(0, 11)) + "\n";
        assertThat(SessionCodec.summary(head)).isEqualTo(Result.ok(longer.summary()));
        assertThat(SessionCodec.decode(text)).isInstanceOf(Result.Ok.class);
        assertThat(SessionCodec.decode(head)).isInstanceOf(Result.Err.class); // the whole file is still checked
    }

    /** A newer format is refused by name, whatever follows. */
    @Property(tries = 200)
    void aNewerVersionIsRefused(@ForAll("saved") SavedSession s, @ForAll @net.jqwik.api.constraints.IntRange(min = 6, max = 99) int v) {
        var text = SessionCodec.encode(s).replaceFirst("^lotus-session\t5\n", "lotus-session\t" + v + "\nsomething new\n");
        assertThat(SessionCodec.decode(text)).isInstanceOfSatisfying(Result.Err.class,
                e -> assertThat(e.message()).contains("newer Lotuspad").contains("format " + v));
        assertThat(SessionCodec.summary(text)).isInstanceOf(Result.Err.class);
    }

    private static final SavedSession SAMPLE = new SavedSession(new Session("s1", "Fix \"it\"", List.of(
            new Session.User("Fix it\nplease"),
            new Session.Reply("b1", "Ok."),
            new Session.Tool("c1", "edit_file", "{\"path\":\"a.txt\"}", "a.txt", Session.ToolState.DONE, "Edited"),
            new Session.Checkpoint("a.txt", "old\n"),
            new Session.Notice("Stopped", false)), Session.Phase.IDLE, "", java.util.Map.of(
            "a.txt", new FileChange("a.txt", "old\n", "new\n")), Session.Mode.ACCEPT_EDITS, new Session.Usage(10, 4, 2, 258400)),
            "/work/app", 1700000000000L);

    /** The version 4 file, as it was written before steers: it reads as the session it was. */
    @Example
    void versionFourStillReads() {
        assertThat(SessionCodec.decode("""
                lotus-session\t4
                id\ts1
                title\tFix "it"
                root\t/work/app
                saved\t1700000000000
                phase\tIDLE
                reply\t
                mode\tACCEPT_EDITS
                usage\t10\t4\t2\t258400
                items\t5
                changes\t1
                item\tuser\tFix it\\nplease
                item\treply\tb1\tOk.
                item\ttool\tc1\tedit_file\t{"path":"a.txt"}\ta.txt\tDONE\tEdited
                item\tcheckpoint\ta.txt\told\\n
                item\tnotice\tStopped\tfalse
                change\ta.txt\ta.txt\told\\n\tnew\\n\told\\n
                end
                """)).isEqualTo(Result.ok(SAMPLE));
    }

    /** A session that was steered: the steer the model read is a line of its own; the one it never read is not kept. */
    private static final SavedSession STEERED = new SavedSession(new Session("s1", "Fix it", List.of(
            new Session.User("Fix it"),
            new Session.Tool("c1", "execute", "{\"command\":\"make\"}", "", Session.ToolState.DONE, "ok"),
            new Session.Steer("steer-2", "Also add a test", true),
            new Session.Reply("b1", "Adding it."),
            new Session.Steer("steer-4", "And the docs", false)), Session.Phase.RUNNING, "", java.util.Map.of(),
            Session.Mode.AUTO, Session.Usage.NONE), "/work/app", 1700000000000L);

    /** The format as the version 5 file: a change here is a change of format and needs a new version. */
    @Example
    void versionFiveLooksLikeThis() {
        assertThat(SessionCodec.encode(STEERED)).isEqualTo("""
                lotus-session\t5
                id\ts1
                title\tFix it
                root\t/work/app
                saved\t1700000000000
                phase\tRUNNING
                reply\t
                mode\tAUTO
                usage\t0\t0\t0\t0
                items\t4
                changes\t0
                item\tuser\tFix it
                item\ttool\tc1\texecute\t{"command":"make"}\t\tDONE\tok
                item\tsteer\tsteer-2\tAlso add a test
                item\treply\tb1\tAdding it.
                end
                """);
        var back = SessionCodec.decode(SessionCodec.encode(STEERED)).fold(SavedSession::session, e -> null);
        assertThat(back).isEqualTo(STEERED.session().interrupted());
        assertThat(back.items()).contains(new Session.Steer("steer-2", "Also add a test", true));
        assertThat(back.waiting()).isEmpty();
    }

    @Example
    void errorsNameTheLine() {
        var text = SessionCodec.encode(SAMPLE);
        assertMessage(text.replace("phase\tIDLE", "phase\tSLEEPING"), "line 6", "unknown phase");
        assertMessage(text.replace("items\t5", "items\t9"), "line 17", "expected item");
        assertMessage(text.replace("item\tuser\t", "item\twizard\t"), "line 12", "unknown item");
        assertMessage(text.replace("usage\t10\t4", "usage\tten\t4"), "line 9", "not a number");
        assertMessage("", "line 1", "expected lotus-session");
        assertMessage("hello", "line 1", "expected lotus-session");
        assertMessage(text + "more\n", "text after end");
        assertMessage(text.replace("lotus-session\t5", "lotus-session\t0"), "not a session file");
    }

    /** A file of version 1, which had no checkpoints, still reads. */
    @Example
    void versionOneStillReads() {
        var one = SessionCodec.encode(SAMPLE).replace("lotus-session\t5", "lotus-session\t1")
                .replace("usage\t10\t4\t2\t258400", "usage\t10\t2")
                .replace("item\tcheckpoint\ta.txt\told\\n\n", "").replace("items\t5", "items\t4")
                .replace("\tnew\\n\told\\n\n", "\tnew\\n\n");
        var back = SessionCodec.decode(one);
        assertThat(back).isInstanceOf(Result.Ok.class);
        assertThat(back.fold(SavedSession::session, e -> null).items()).hasSize(4);
    }

    /** A file of version 2 had two numbers for the usage, the tokens read and written; it reads with no cache or window. */
    @Example
    void versionTwoStillReads() {
        var two = SessionCodec.encode(SAMPLE).replace("lotus-session\t5", "lotus-session\t2")
                .replace("usage\t10\t4\t2\t258400", "usage\t10\t2");
        Session.Usage usage = SessionCodec.decode(two).fold(x -> x.session().usage(), e -> null);
        assertThat(usage).isEqualTo(new Session.Usage(10, 0, 2, 0));
    }

    /** A file of version 3, which had no subagents, reads as it was written. */
    @Example
    void versionThreeStillReads() {
        var three = SessionCodec.encode(SAMPLE).replace("lotus-session\t5", "lotus-session\t3");
        assertThat(SessionCodec.decode(three)).isEqualTo(Result.ok(SAMPLE));
    }

    private static final Session.SubAgent SCOUT = new Session.SubAgent("t1", "Scout", "explorer", "Find the tests", "gpt",
            Session.AgentState.DONE, 42, new Session("t1", "New session", List.of(new Session.Reply("b", "Found 3.")),
            Session.Phase.IDLE, "", java.util.Map.of("t.txt", new FileChange("t.txt", "", "x\n")), Session.Mode.ASK,
            new Session.Usage(5, 0, 1, 0)));

    /** A subagent is its line and then its own session's lines. */
    @Example
    void aSubAgentIsWrittenWithItsSession() {
        var saved = new SavedSession(new Session("s1", "t", List.of(new Session.User("go"), SCOUT), Session.Phase.IDLE, "",
                java.util.Map.of(), Session.Mode.ASK, Session.Usage.NONE), "/w", 1);
        var text = SessionCodec.encode(saved);
        assertThat(text).contains("""
                items\t2
                changes\t0
                item\tuser\tgo
                item\tsubagent\tt1\tScout\texplorer\tFind the tests\tgpt\tDONE\t42\tt1\tNew session\tIDLE\t\tASK\t5\t0\t1\t0\t1\t1
                item\treply\tb\tFound 3.
                change\tt.txt\tt.txt\t\tx\\n\t
                end
                """);
        assertThat(SessionCodec.decode(text)).isEqualTo(Result.ok(saved));
    }

    /** Subagents nested past the bound are an error, not a deep recursion. */
    @Example
    void nestingIsBounded() {
        var line = "item\tsubagent\tx\t\t\t\t\tRUNNING\t0\tx\t\tIDLE\t\tASK\t0\t0\t0\t0\t1\t0\n";
        var text = "lotus-session\t4\nid\ts\ntitle\tt\nroot\t/\nsaved\t0\nphase\tIDLE\nreply\t\nmode\tASK\n"
                + "usage\t0\t0\t0\t0\nitems\t1\nchanges\t0\n" + line.repeat(40) + "item\tuser\tx\n" + "end\n";
        assertMessage(text, "nested deeper than 32");
    }

    private static void assertMessage(String text, String... parts) {
        assertThat(SessionCodec.decode(text)).isInstanceOfSatisfying(Result.Err.class,
                e -> assertThat(e.message()).contains(parts));
    }

    /** A session saved while working says so when it is read: the run did not finish. */
    @Example
    void aWorkingSessionComesBackWithANotice() {
        var running = Session.start("s2", Session.Mode.ASK).ask("Do it");
        var withTool = Session.apply(running, new AgentEvent.ToolCall("c1", "execute", "{}", ""));
        var back = ((Result.Ok<SavedSession>) SessionCodec.decode(SessionCodec.encode(new SavedSession(withTool, "/p", 5))))
                .value().session();
        assertThat(back.phase()).isEqualTo(Session.Phase.IDLE);
        assertThat(back.items()).hasSize(3);
        assertThat(back.items().get(1)).isInstanceOfSatisfying(Session.Tool.class,
                t -> assertThat(t.state()).isEqualTo(Session.ToolState.FAILED));
        assertThat(back.items().getLast()).isEqualTo(new Session.Notice(Session.INTERRUPTED, true));
    }

    @Example
    void anOldCodeSessionKeepsOrderOfChanges() {
        var changes = new LinkedHashMap<String, FileChange>();
        var order = new ArrayList<String>();
        for (var name : List.of("z", "a", "m")) {
            changes.put(name, new FileChange(name, "", name));
            order.add(name);
        }
        var s = new Session("s", "t", List.of(), Session.Phase.IDLE, "", changes, Session.Mode.AUTO, Session.Usage.NONE);
        var back = ((Result.Ok<SavedSession>) SessionCodec.decode(SessionCodec.encode(new SavedSession(s, "", 0)))).value();
        assertThat(List.copyOf(back.session().changes().keySet())).isEqualTo(order);
    }
}
