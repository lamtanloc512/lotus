package lotus.pad;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lotus.core.vt.Screen;
import lotus.core.vt.TermFeed;
import lotus.core.vt.Terminal;
import lotus.process.Launch;
import lotus.process.ProcessEvent;
import lotus.process.ProcessId;
import lotus.process.ProcessPort;
import lotus.process.WindowSize;

/**
 * The terminal panel's programs and their screens: each program runs on {@link #port()}, and its output is parsed
 * on the port's reader thread by a {@link TermFeed}, which hands the update loop the newest screen at most once per
 * {@code interval}. So the UI thread never parses, a flood costs it one small message per interval, and the program
 * waits while the parser is behind instead of a queue growing. Engine (OOP): it keeps the feed of each running
 * program by its {@link ProcessId}, the same name the model uses for the process, so a command can resize the screen
 * and the pseudo-terminal together. Thread-safe.
 */
final class Consoles {

    /** The least time between two screens of one terminal in the app: about a frame at 120 Hz. */
    static final Duration FRAME = Duration.ofMillis(8);

    private final ProcessPort port;
    private final Duration interval;
    private final ConcurrentHashMap<ProcessId, TermFeed> feeds = new ConcurrentHashMap<>();

    /**
     * @param port     runs the programs
     * @param interval the least time between two screens of one program; zero hands over every read's screen on the
     *                 reader's thread, in order (deterministic, for tests)
     */
    Consoles(ProcessPort port, Duration interval) {
        this.port = Objects.requireNonNull(port, "port");
        this.interval = Objects.requireNonNull(interval, "interval");
    }

    /** Every read's screen at once. */
    static Consoles immediate(ProcessPort port) {
        return new Consoles(port, Duration.ZERO);
    }

    /** The port the programs run on, for writing to them and stopping them. */
    ProcessPort port() {
        return port;
    }

    /**
     * Runs {@code launch} as {@code id} until it ends, on a screen of the launch's size keeping {@code scrollback}
     * rows: {@code events} gets {@code Started} and {@code Ended} (never {@code Output}), {@code frames} the screens,
     * the last one before {@code Ended}. The screen lives from the launch until {@code Ended} (a port's run returns
     * after it) or a failed run.
     *
     * @throws Exception as {@link ProcessPort#run} does
     */
    void run(ProcessId id, Launch launch, int scrollback, Consumer<? super ProcessEvent> events,
             Consumer<TermFeed.Frame> frames) throws Exception {
        run(id, launch, scrollback, "", events, frames);
    }

    /**
     * Runs {@code launch} as {@link #run(ProcessId, Launch, int, Consumer, Consumer)} does, with {@code header} on
     * the screen before the program's output; a run with a header also ends its screen with how the program ended.
     */
    void run(ProcessId id, Launch launch, int scrollback, String header, Consumer<? super ProcessEvent> events,
             Consumer<TermFeed.Frame> frames) throws Exception {
        var size = launch.io() instanceof lotus.process.Io.Terminal t ? t.size() : new WindowSize(80, 24);
        var feed = TermFeed.of(Terminal.of(Screen.blank(size.columns(), size.rows(), scrollback)), interval, frames);
        feeds.put(id, feed);
        if (!header.isEmpty()) {
            var bytes = header.getBytes(StandardCharsets.UTF_8);
            feed.accept(bytes, 0, bytes.length);
        }
        try {
            port.run(id, launch, e -> {
                switch (e) {
                    case ProcessEvent.Output(var pid, var bytes) -> {
                        TermLog.output(id, bytes, 0, bytes.length);
                        feed.accept(bytes, 0, bytes.length);
                    }
                    case ProcessEvent.Ended(var pid, var exit) -> {
                        if (!header.isEmpty()) {
                            var bytes = Terminals.footer(exit).getBytes(StandardCharsets.UTF_8);
                            feed.accept(bytes, 0, bytes.length);
                        }
                        feed.close();
                        feeds.remove(id, feed);
                        events.accept(e);
                    }
                    case ProcessEvent.Started _ -> events.accept(e);
                }
            });
        } catch (Exception e) {
            feeds.remove(id, feed);
            feed.close();
            throw e;
        }
    }

    /** Clears {@code id}'s screen as ⌘K does ({@link Screen#cleared()}); nothing if it is not running. */
    void clear(ProcessId id) {
        var feed = feeds.get(id);
        if (feed != null) {
            feed.change(Screen::cleared);
        }
    }

    /**
     * Resizes {@code id}'s screen and pseudo-terminal together; nothing if it is not running. Two resizes on two
     * threads do not interleave, so the screen and the program never end at different sizes.
     */
    void resize(ProcessId id, int columns, int rows) {
        var feed = feeds.get(id);
        if (feed == null) {
            return;
        }
        synchronized (feed) {
            TermLog.size(id, columns, rows);
            feed.resize(columns, rows);
            port.resize(id, new WindowSize(columns, rows));
        }
    }
}
