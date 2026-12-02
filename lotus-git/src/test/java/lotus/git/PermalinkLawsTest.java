package lotus.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Permalinks: each host's form by example, and the laws for any path, any lines, any spelling of the address. */
class PermalinkLawsTest {

    private static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";

    private static String link(String remote, String path, int first, int last) {
        return Permalink.of(remote, COMMIT, path, first, last).orElseThrow();
    }

    // ---- examples per host and form -------------------------------------------------------------

    @Example
    void gitHubInEveryFormOfItsAddress() {
        var line = "https://github.com/owner/repo/blob/" + COMMIT + "/src/Main.java#L12";
        for (var remote : List.of("https://github.com/owner/repo", "https://github.com/owner/repo.git",
                "https://github.com/owner/repo/", "http://github.com/owner/repo.git",
                "https://user@github.com/owner/repo.git", "https://user:s3cret@github.com/owner/repo.git",
                "ssh://git@github.com/owner/repo.git", "ssh://git@github.com:22/owner/repo.git",
                "git@github.com:owner/repo.git", "git@github.com:owner/repo", "github.com:owner/repo.git",
                "git://github.com/owner/repo.git", "ssh://github.com:2222/owner/repo", "HTTPS://GitHub.com/owner/repo.git")) {
            assertThat(link(remote, "src/Main.java", 12, 12)).as(remote).isEqualTo(line);
        }
        assertThat(link("git@github.com:owner/repo.git", "src/Main.java", 12, 20))
                .isEqualTo("https://github.com/owner/repo/blob/" + COMMIT + "/src/Main.java#L12-L20");
    }

    @Example
    void gitLabKeepsItsGroupsAndWritesRangesWithOneL() {
        assertThat(link("https://gitlab.com/group/sub/project.git", "a/b.py", 3, 9))
                .isEqualTo("https://gitlab.com/group/sub/project/-/blob/" + COMMIT + "/a/b.py#L3-9");
        assertThat(link("git@gitlab.com:group/project.git", "a.py", 7, 7))
                .isEqualTo("https://gitlab.com/group/project/-/blob/" + COMMIT + "/a.py#L7");
        assertThat(link("ssh://git@gitlab.example.org:2222/team/app.git", "x", 1, 2))
                .isEqualTo("https://gitlab.example.org/team/app/-/blob/" + COMMIT + "/x#L1-2");
    }

    @Example
    void bitbucketWritesLinesAsALinesFragment() {
        assertThat(link("https://bitbucket.org/workspace/repo.git", "src/app.ts", 4, 10))
                .isEqualTo("https://bitbucket.org/workspace/repo/src/" + COMMIT + "/src/app.ts#lines-4:10");
        assertThat(link("git@bitbucket.org:workspace/repo.git", "src/app.ts", 4, 4))
                .isEqualTo("https://bitbucket.org/workspace/repo/src/" + COMMIT + "/src/app.ts#lines-4");
        assertThat(link("https://user@bitbucket.org/workspace/repo.git", "a", 1, 1))
                .isEqualTo("https://bitbucket.org/workspace/repo/src/" + COMMIT + "/a#lines-1");
    }

    @Example
    void anHttpAddressKeepsItsPortAndASshPortIsDropped() {
        assertThat(link("https://gitlab.example.com:8443/team/app.git", "a", 1, 1))
                .isEqualTo("https://gitlab.example.com:8443/team/app/-/blob/" + COMMIT + "/a#L1");
        assertThat(link("ssh://git@github.example.com:7999/team/app.git", "a", 1, 1))
                .isEqualTo("https://github.example.com/team/app/blob/" + COMMIT + "/a#L1");
    }

    @Example
    void aSelfHostedHostOnPlainHttpKeepsHttp() {
        assertThat(link("http://gitlab.intranet:8080/team/app.git", "a", 1, 1))
                .isEqualTo("http://gitlab.intranet:8080/team/app/-/blob/" + COMMIT + "/a#L1");
    }

    @Example
    void theCredentialsOfAnAddressNeverReachTheLink() {
        assertThat(link("https://me:ghp_secret@github.com/o/r.git", "a", 1, 1)).doesNotContain("secret").doesNotContain("me:");
    }

    @Example
    void anUnknownHostOrAnAddressThatIsNotAWebRepositoryGivesNothing() {
        for (var remote : List.of("https://example.com/o/r.git", "git@selfhosted.dev:o/r.git", "/srv/git/repo.git",
                "file:///srv/git/repo.git", "../repo", "C:\\repos\\r", "https://github.com/onlyowner", "https://github.com/",
                "", "ftp://github.com/o/r", "https://[::1]/o/r")) {
            assertThat(Permalink.of(remote, COMMIT, "a", 1, 1)).as(remote).isEmpty();
        }
        assertThat(Permalink.host("https://example.com/o/r.git")).isEmpty();
        assertThat(Permalink.host("git@github.com:o/r")).contains(Permalink.Site.GITHUB);
        assertThat(Permalink.host("https://gitlab.com/o/r")).contains(Permalink.Site.GITLAB);
        assertThat(Permalink.host("git@bitbucket.org:o/r")).contains(Permalink.Site.BITBUCKET);
    }

    @Example
    void aCommitPathOrLinesThatAreNotWhatTheySayGiveNothing() {
        var remote = "https://github.com/o/r.git";
        assertThat(Permalink.of(remote, "", "a", 1, 1)).isEmpty();
        assertThat(Permalink.of(remote, "(initial)", "a", 1, 1)).isEmpty();
        assertThat(Permalink.of(remote, "main", "a", 1, 1)).isEmpty();
        assertThat(Permalink.of(remote, COMMIT, "", 1, 1)).isEmpty();
        assertThat(Permalink.of(remote, COMMIT, "/abs", 1, 1)).isEmpty();
        assertThat(Permalink.of(remote, COMMIT, "a", 0, 1)).isEmpty();
        assertThat(Permalink.of(remote, COMMIT, "a", 5, 4)).isEmpty();
    }

    @Example
    void aPathWithSpacesAndSpecialCharactersIsEscaped() {
        assertThat(link("git@github.com:o/r.git", "my dir/a#b?c%d é.txt", 1, 1))
                .isEqualTo("https://github.com/o/r/blob/" + COMMIT + "/my%20dir/a%23b%3Fc%25d%20%C3%A9.txt#L1");
        assertThat(link("https://github.com/o/my%20repo.git", "a", 1, 1))
                .isEqualTo("https://github.com/o/my%20repo/blob/" + COMMIT + "/a#L1");
    }

    // ---- laws ----------------------------------------------------------------------------------------

    @Provide
    Arbitrary<String> paths() {
        var segment = Arbitraries.of("a", "B", " ", "é", "漢", "😀", "#", "?", "%", "&", "=", "+", "\\", "\"", "<", ">", "[", "]",
                        "'", ".", "-", "~", "@", ":", "\t", "%41", "😀x")
                .list().ofMinSize(1).ofMaxSize(5).map(l -> String.join("", l));
        return segment.filter(s -> !s.equals(".") && !s.equals("..")).list().ofMinSize(1).ofMaxSize(4)
                .map(l -> String.join("/", l));
    }

    @Provide
    Arbitrary<String> remotes() {
        return Arbitraries.of("https://github.com/o/r.git", "git@github.com:o/r.git", "https://gitlab.com/g/s/p",
                "ssh://git@gitlab.com:2222/g/s/p.git", "https://bitbucket.org/w/r.git", "git@bitbucket.org:w/r");
    }

    @Property
    void theLinkIsAValidUrlWhateverThePathHolds(@ForAll("remotes") String remote, @ForAll("paths") String path,
                                                @ForAll @IntRange(min = 1, max = 5000) int first,
                                                @ForAll @IntRange(min = 0, max = 100) int more) throws Exception {
        var link = link(remote, path, first, first + more);
        assertThat(link.chars()).allMatch(c -> c > 32 && c < 127);
        var uri = new URI(link);
        assertThat(uri.getScheme()).isEqualTo("https");
        assertThat(uri.getRawQuery()).isNull();
        assertThat(uri.getUserInfo()).isNull();
        var view = switch (Permalink.host(remote).orElseThrow()) {
            case GITHUB -> "/blob/";
            case GITLAB -> "/-/blob/";
            case BITBUCKET -> "/src/";
        };
        assertThat(uri.getPath()).endsWith(view + COMMIT + "/" + path);
        assertThat(uri.getRawFragment()).isEqualTo(link.substring(link.indexOf('#') + 1));
    }

    @Property
    void theFragmentNamesExactlyTheLinesAsked(@ForAll("remotes") String remote,
                                              @ForAll @IntRange(min = 1, max = 5000) int first,
                                              @ForAll @IntRange(min = 0, max = 100) int more) {
        int last = first + more;
        var fragment = link(remote, "a.txt", first, last).split("#")[1];
        var numbers = java.util.regex.Pattern.compile("\\d+").matcher(fragment).results()
                .map(m -> Integer.parseInt(m.group())).toList();
        assertThat(numbers).isEqualTo(more == 0 ? List.of(first) : List.of(first, last));
    }

    @Property
    void everyFormOfTheSameAddressGivesTheSameLink(@ForAll("paths") String path,
                                                   @ForAll @IntRange(min = 1, max = 500) int line) {
        var forms = List.of("https://github.com/o/r", "https://github.com/o/r.git", "https://u:t@github.com/o/r.git/",
                "ssh://git@github.com:22/o/r.git", "git@github.com:o/r.git", "git://github.com/o/r");
        var first = link(forms.getFirst(), path, line, line);
        for (var form : forms) {
            assertThat(link(form, path, line, line)).as(form).isEqualTo(first);
        }
    }

    @Property
    void encodingLeavesOnlyUnreservedCharactersAndSlashes(@ForAll("paths") String path) {
        var encoded = Permalink.encode(path);
        assertThat(encoded).matches("[A-Za-z0-9._~/%-]*");
        assertThat(java.net.URLDecoder.decode(encoded.replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(path);
    }

    // ---- pull requests

    @org.junit.jupiter.api.Test
    void aPullRequestPageOnEachSite() {
        assertThat(Permalink.pullRequest("git@github.com:o/r.git", "lotus/1700"))
                .contains("https://github.com/o/r/compare/lotus/1700?expand=1");
        assertThat(Permalink.pullRequest("https://gitlab.com/g/s/p.git", "fix x".replace(" ", "-")))
                .contains("https://gitlab.com/g/s/p/-/merge_requests/new?merge_request%5Bsource_branch%5D=fix-x");
        assertThat(Permalink.pullRequest("git@bitbucket.org:w/r", "feature/a"))
                .contains("https://bitbucket.org/w/r/pull-requests/new?source=feature%2Fa");
        assertThat(Permalink.pullRequest("https://example.com/o/r.git", "main")).isEmpty();
        assertThat(Permalink.pullRequest("git@github.com:o/r.git", "")).isEmpty();
        assertThat(Permalink.pullRequest("git@github.com:o/r.git", "-x")).isEmpty();
    }

    @Provide
    Arbitrary<String> branches() {
        var segment = Arbitraries.strings().withCharRange('a', 'z').withChars('-', '_', '.', '+', '#', '%', 'é')
                .ofMinLength(1).ofMaxLength(6).filter(x -> !x.contains("..") && !x.startsWith("-"));
        return segment.list().ofMinSize(1).ofMaxSize(3).map(l -> String.join("/", l));
    }

    /** Law: a pull request's page is a valid address on the remote's site that names the branch, and only it. */
    @Property
    void aPullRequestPageNamesTheBranch(@ForAll("remotes") String remote, @ForAll("branches") String branch)
            throws Exception {
        var link = Permalink.pullRequest(remote, branch).orElseThrow();
        assertThat(link.chars()).allMatch(c -> c > 32 && c < 127);
        var uri = new URI(link);
        assertThat(uri.getScheme()).isEqualTo("https");
        assertThat(uri.getUserInfo()).isNull();
        var named = switch (Permalink.host(remote).orElseThrow()) {
            case GITHUB -> uri.getPath().substring(uri.getPath().indexOf("/compare/") + "/compare/".length());
            case GITLAB, BITBUCKET -> java.net.URLDecoder.decode(uri.getRawQuery().substring(
                    uri.getRawQuery().indexOf('=') + 1).replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8);
        };
        assertThat(named).isEqualTo(branch);
    }
}
