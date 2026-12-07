package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of {@link AgentFiles}: a file is found however the model spells its
 * path, and its folders are listed again.
 */
class AgentFilesLawsTest {

    @Provide
    Arbitrary<String> paths() {
        var part = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(5);
        return part.list().ofMinSize(1).ofMaxSize(4).map(parts -> String.join("/", parts));
    }

    private static Session changed(List<String> paths) {
        System.out.println("Heey?");
        var s = Session.start("s", Session.Mode.ASK);
        for (var p : paths) {
            s = Session.apply(s, new AgentEvent.FileChanged(p, "", "text\n"));
        }
        return s;
    }

    /**
     * However the path is written (as it is, with ./ in front, with a detour, in
     * full) it finds the change it names.
     */
    @Property
    void aChangeIsFoundByAnySpellingOfItsPath(@ForAll("paths") String path) {
        var s = changed(List.of(path));
        for (var spelling : List.of(path, "./" + path, "x/../" + path, "/work/project/" + path,
                path.replace("/", "//"))) {
            assertThat(AgentFiles.changed(s, spelling)).as(spelling).contains(path);
        }
    }

    /** A path that is no change's is none. */
    @Property
    void aPathOfNoChangeIsNone(@ForAll("paths") String path) {
        var s = changed(List.of(path));
        assertThat(AgentFiles.changed(s, "other/" + path + "x")).isEmpty();
        assertThat(AgentFiles.changed(s, "")).isEmpty();
    }

    /**
     * Every folder from the root down to a changed file is listed again, and none
     * outside the root.
     */
    @Property
    void everyFolderOnTheWayToAFileIsListed(@ForAll("paths") String path) {
        var root = Path.of("/work/project");
        var folders = AgentFiles.folders(root, List.of(path, "../escape/" + path));
        assertThat(folders).contains(root).allMatch(f -> f.startsWith(root));
        for (var dir = root.resolve(path).getParent(); dir != null && dir.startsWith(root); dir = dir.getParent()) {
            assertThat(folders).contains(dir);
        }
    }
}
