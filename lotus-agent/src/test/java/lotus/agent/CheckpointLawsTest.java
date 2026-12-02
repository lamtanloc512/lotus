package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Rewinding a session to a request puts every file back as it was before it, and the session as it was then. */
class CheckpointLawsTest {

    /** One edit: a file and its new text ("" deletes it). */
    record Edit(String path, String text) {
    }

    @Provide
    Arbitrary<List<List<Edit>>> turns() {
        var edit = Combinators.combine(Arbitraries.of("a.txt", "b.txt", "c/d.txt"),
                Arbitraries.of("", "one\n", "two\n", "one\ntwo\n", "three")).as(Edit::new);
        return edit.list().ofMaxSize(4).list().ofMinSize(1).ofMaxSize(5);
    }

    /** The disk and the session after running {@code turns}; the disk before each turn kept in {@code before}. */
    private static Session run(List<List<Edit>> turns, Map<String, String> disk, List<Map<String, String>> before) {
        var s = Session.start("s", Session.Mode.AUTO);
        for (var turn : turns) {
            before.add(new HashMap<>(disk));
            s = s.ask("turn " + before.size());
            for (var e : turn) {
                var was = disk.getOrDefault(e.path(), "");
                disk.put(e.path(), e.text());
                s = Session.apply(s, new AgentEvent.FileChanged(e.path(), was, e.text()));
            }
            s = Session.apply(s, new AgentEvent.Text("r" + before.size(), "done"));
            s = Session.apply(s, new AgentEvent.Finished("", false));
        }
        return s;
    }

    @Property(tries = 500)
    void rewindingPutsTheFilesAndTheSessionBack(@ForAll("turns") List<List<Edit>> turns,
                                                @ForAll @net.jqwik.api.constraints.IntRange(max = 4) int pick) {
        var disk = new HashMap<String, String>();
        var before = new ArrayList<Map<String, String>>();
        var s = run(turns, disk, before);
        int k = pick % turns.size();
        var requests = new ArrayList<Integer>();
        for (int i = 0; i < s.items().size(); i++) {
            if (s.items().get(i) instanceof Session.User) {
                requests.add(i);
            }
        }
        var rewind = s.rewind(requests.get(k));
        for (var f : rewind.files()) {
            assertThat(disk.getOrDefault(f.path(), "")).isEqualTo(f.agent()); // nobody else touched the files
            disk.put(f.path(), f.before());
        }
        for (var path : List.of("a.txt", "b.txt", "c/d.txt")) {
            assertThat(disk.getOrDefault(path, "")).as(path).isEqualTo(before.get(k).getOrDefault(path, ""));
        }
        var replay = run(turns.subList(0, k), new HashMap<>(), new ArrayList<>());
        assertThat(rewind.session().changes()).isEqualTo(replay.changes());
        assertThat(rewind.session().items()).isEqualTo(replay.items());
        assertThat(rewind.request()).isEqualTo("turn " + (k + 1));
    }

    /** A request keeps one checkpoint per file, its text before the request. */
    @Example
    void oneCheckpointPerFilePerRequest() {
        var s = Session.start("s", Session.Mode.AUTO).ask("go");
        s = Session.apply(s, new AgentEvent.FileChanged("a", "0", "1"));
        s = Session.apply(s, new AgentEvent.FileChanged("a", "1", "2"));
        s = Session.apply(s, new AgentEvent.Finished("", false)).ask("again");
        s = Session.apply(s, new AgentEvent.FileChanged("a", "2", "3"));
        assertThat(s.items().stream().filter(i -> i instanceof Session.Checkpoint).toList())
                .containsExactly(new Session.Checkpoint("a", "0"), new Session.Checkpoint("a", "2"));
    }
}
