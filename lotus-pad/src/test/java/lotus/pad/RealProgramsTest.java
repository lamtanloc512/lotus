package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import lotus.core.vt.Screen;
import lotus.core.vt.TermFeed;
import lotus.process.Launch;
import lotus.process.ProcessEvent;
import lotus.process.ProcessId;
import lotus.process.Processes;
import lotus.process.WindowSize;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Real programs on a real pseudo-terminal, read from the screen the feed hands over: vim, less, top, git log
 * --graph, man, a progress line, tmux. Opt-in ({@code -Dlotus.realPrograms=true}); each runs in a temporary HOME
 * under /tmp and a copy of nothing the user owns.
 */
class RealProgramsTest {

    private static final boolean ON = Boolean.getBoolean("lotus.realPrograms");
    private Path home;
    private Consoles consoles;
    private final AtomicReference<Screen> screen = new AtomicReference<>();
    private final StringBuffer replies = new StringBuffer();
    private ProcessId id;
    private Thread runner;
    private volatile boolean ended;

    @BeforeTry
    void home() throws Exception {
        home = Files.createDirectories(Path.of("/tmp/terminal-real-home-" + ProcessHandle.current().pid()));
        consoles = new Consoles(Processes.local(), Duration.ofMillis(8));
        screen.set(null);
        ended = false;
    }

    @AfterTry
    void stop() throws Exception {
        if (id != null) {
            consoles.port().stop(id);
        }
        if (runner != null) {
            runner.join(5000);
        }
    }

    private void start(int cols, int rows, String script) throws Exception {
        id = new ProcessId("real-" + System.nanoTime());
        var env = new java.util.HashMap<>(Terminals.environment(Map.of()));
        env.put("HOME", home.toString());
        env.put("PS1", "$ ");
        env.put("PAGER", "less");
        env.put("LESS", "");
        var launch = Launch.terminal(List.of("/bin/sh", "-c", script), home, new WindowSize(cols, rows))
                .withEnvironment(env);
        runner = Thread.ofPlatform().start(() -> {
            try {
                consoles.run(id, launch, 1000, e -> ended |= e instanceof ProcessEvent.Ended, f -> {
                    screen.set(f.terminal().screen());
                    if (!f.replies().isEmpty()) {
                        try {
                            consoles.port().write(id, f.replies().getBytes(StandardCharsets.UTF_8));
                        } catch (Exception ex) {
                            replies.append("! ").append(ex.getMessage());
                        }
                    }
                });
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    private void type(String keys) throws Exception {
        consoles.port().write(id, keys.getBytes(StandardCharsets.UTF_8));
    }

    private Screen until(String what, Predicate<Screen> test) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < end) {
            var s = screen.get();
            if (s != null && test.test(s)) {
                return s;
            }
            Thread.sleep(20);
        }
        var s = screen.get();
        throw new AssertionError("waited for " + what + "; the screen is:\n" + (s == null ? "nothing" : s.text()));
    }

    @Example
    void aProgressLineRedrawsInPlace() throws Exception {
        assumeThat(ON).isTrue();
        start(60, 5, "for i in 10 50 90 100; do printf '\\r[%3d%%] building' $i; sleep 0.05; done; echo; "
                + "printf '|\\b/\\b-\\b\\\\\\bdone\\n'; sleep 30");
        var s = until("the last step", x -> x.text().contains("done"));
        assertThat(s.text()).startsWith("[100%] building\ndone");
    }

    @Example
    void lessShowsAFileOnTheAlternateScreenAndGivesThePromptBack() throws Exception {
        assumeThat(ON && Files.isExecutable(Path.of("/usr/bin/less"))).isTrue();
        var file = home.resolve("long.txt");
        var text = new StringBuilder();
        for (int i = 1; i <= 200; i++) {
            text.append("line ").append(i).append('\n');
        }
        Files.writeString(file, text);
        start(40, 10, "echo before; less " + file + "; echo after; sleep 30");
        var shown = until("less", Screen::altScreen);
        until("the first page", x -> x.text().contains("line 9"));
        type(" ");
        until("the next page", x -> x.text().contains("line 18"));
        type("q");
        var back = until("the prompt", x -> !x.altScreen() && x.text().contains("after"));
        assertThat(back.text()).contains("before").contains("after").doesNotContain("line 18");
        assertThat(shown.cols()).isEqualTo(40);
    }

    @Example
    void vimEditsAndQuitsCleanly() throws Exception {
        assumeThat(ON && Files.isExecutable(Path.of("/usr/bin/vim"))).isTrue();
        var file = home.resolve("note.txt");
        start(50, 12, "vim -u NONE -N " + file + "; echo vim-ended; cat " + file + "; sleep 30");
        until("vim", Screen::altScreen);
        type("itiếng Việt ok\u001b:wq\r");
        var back = until("vim to end", x -> x.text().contains("vim-ended") && x.text().contains("tiếng Việt ok"));
        assertThat(back.altScreen()).isFalse();
        assertThat(Files.readString(file)).isEqualTo("tiếng Việt ok\n");
    }

    @Example
    void gitLogGraphInColourLinesUp() throws Exception {
        assumeThat(ON && Files.isExecutable(Path.of("/usr/bin/git"))).isTrue();
        var repo = Files.createDirectories(home.resolve("repo"));
        start(80, 20, "cd " + repo + " && git init -q -b main && git -c user.name=t -c user.email=t@t commit -q "
                + "--allow-empty -m one && git checkout -q -b side && git -c user.name=t -c user.email=t@t commit -q "
                + "--allow-empty -m two && git checkout -q main && git -c user.name=t -c user.email=t@t commit -q "
                + "--allow-empty -m three && git -c user.name=t -c user.email=t@t merge -q --no-edit side && "
                + "git --no-pager log --graph --color=always --oneline --all; echo graph-done; sleep 30");
        var s = until("the graph", x -> x.text().contains("graph-done"));
        assertThat(s.text()).contains("*").contains("one").contains("two").contains("three");
        assertThat(s.text()).containsPattern("[|\\\\/]");
    }

    @Example
    void topDrawsAFullScreenAndQuits() throws Exception {
        assumeThat(ON && Files.isExecutable(Path.of("/usr/bin/top"))).isTrue();
        start(100, 30, "top; echo top-ended; sleep 30");
        until("top's header", x -> x.text().contains("PID"));
        type("q");
        until("top to end", x -> x.text().contains("top-ended"));
    }

    @Example
    void manPagesThroughLess() throws Exception {
        assumeThat(ON && Files.isExecutable(Path.of("/usr/bin/man"))).isTrue();
        start(80, 24, "man ls; echo man-ended; sleep 30");
        until("the page", x -> x.text().contains("NAME") || x.text().toLowerCase().contains("list directory"));
        type("q");
        until("man to end", x -> x.text().contains("man-ended"));
    }

    @Example
    void tmuxSplitsAndRedraws() throws Exception {
        var tmux = Path.of("/opt/homebrew/bin/tmux");
        assumeThat(ON && Files.isExecutable(tmux)).isTrue();
        start(80, 24, tmux + " -L lotus-test -f /dev/null new-session 'echo left-pane; sleep 30' \\; "
                + "split-window -h 'echo right-pane; sleep 30'; echo tmux-ended; sleep 30");
        var s = until("both panes", x -> x.text().contains("left-pane") && x.text().contains("right-pane"));
        assertThat(s.text()).contains("│");
        type("\u0002:");
        until("tmux's prompt", x -> x.line(x.rows() - 1).text().startsWith(":"));
        type("kill-server\r");
        until("tmux to end", x -> x.text().contains("tmux-ended"));
    }

    @Example
    void aResizeWhileAShellRunsKeepsThePrompt() throws Exception {
        assumeThat(ON).isTrue();
        start(40, 8, "exec /bin/sh -i");
        until("the prompt", x -> x.text().contains("$"));
        type("echo " + "x".repeat(70) + "\r");
        until("the long line", x -> x.text().contains("x".repeat(30)));
        consoles.resize(id, 100, 8);
        var wide = until("the wrapped line joined", x -> x.cols() == 100 && x.text().contains("x".repeat(70)));
        assertThat(wide.text()).endsWith("$");
        consoles.resize(id, 20, 8);
        var narrow = until("narrow", x -> x.cols() == 20);
        assertThat(narrow.transcript().replace("\n", "")).contains("x".repeat(70));
        assertThat(narrow.text()).endsWith("$");
    }

    /**
     * Resizes that race (each runs on a thread of its own, as commands do) leave the screen and the pseudo-terminal at
     * one size: the program, which prints the size it is told, and the screen agree after every pair.
     */
    @Example
    void racingResizesLeaveTheScreenAndTheProgramAtOneSize() throws Exception {
        assumeThat(ON).isTrue();
        start(80, 24, "trap 'printf \"\\033[2J\\033[Hsize %s\\n\" \"$(stty size)\"' WINCH; "
                + "printf 'ready\\n'; while :; do sleep 0.02; done");
        until("ready", x -> x.text().contains("ready"));
        var random = new java.util.Random(7);
        for (int i = 0; i < 20; i++) {
            int a = 40 + random.nextInt(120);
            int b = 40 + random.nextInt(120);
            var one = Thread.ofVirtual().start(() -> consoles.resize(id, a, 20));
            var two = Thread.ofVirtual().start(() -> consoles.resize(id, b, 30));
            one.join();
            two.join();
            var s = until("the size told, " + a + " or " + b,
                    x -> x.text().contains("size ") && x.text().matches("(?s).*size \\d+ \\d+.*"));
            Thread.sleep(80);
            s = screen.get();
            var told = java.util.regex.Pattern.compile("size (\\d+) (\\d+)").matcher(s.text());
            assertThat(told.find()).isTrue();
            assertThat(told.group(2) + "x" + told.group(1)).as("round %d", i).isEqualTo(s.cols() + "x" + s.rows());
        }
    }
}
