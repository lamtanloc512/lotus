package lotus.core.vt;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** A feed parses where the bytes are read and hands over the newest screen, never more than one per interval. */
class TermFeedTest {

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Property(tries = 200)
    void anyChunkingEndsOnTheScreenOfTheWholeStream(@ForAll("streams") byte[] data,
                                                     @ForAll @Size(max = 8) List<@IntRange(min = 0, max = 400) Integer> cuts,
                                                     @ForAll @IntRange(min = 0, max = 3) int interval) {
        var frames = new CopyOnWriteArrayList<TermFeed.Frame>();
        var clock = new AtomicLong();
        var feed = new TermFeed(Terminal.of(20, 6), interval, clock::get, frames::add);
        int at = 0;
        for (int cut : cuts.stream().sorted().toList()) {
            int to = Math.min(cut, data.length);
            if (to > at) {
                feed.accept(data, at, to - at);
                clock.incrementAndGet();
                at = to;
            }
        }
        feed.accept(data, at, data.length - at);
        feed.close();
        var whole = Terminal.of(20, 6).feed(data);
        var shown = frames.isEmpty() ? Terminal.of(20, 6) : frames.getLast().terminal();
        assertThat(shown.screen()).isEqualTo(whole.screen());
        assertThat(String.join("", frames.stream().map(TermFeed.Frame::replies).toList())).isEqualTo(whole.reply());
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<byte[]> streams() {
        var pieces = net.jqwik.api.Arbitraries.of("hello ", "wörld ", "日本", "\r\n", "\u001b[31m", "\u001b[0m",
                "\u001b[6n", "\u001b[c", "\u001b[2J", "\u001b[H", "x".repeat(30), "\u001b[?1049h", "\u001b[?1049l");
        return pieces.list().ofMaxSize(40).map(l -> bytes(String.join("", l)));
    }

    @Example
    void aFloodWithinOneIntervalIsOneFrameNowAndOneWhenItIsUp() throws InterruptedException {
        var frames = new CopyOnWriteArrayList<TermFeed.Frame>();
        var clock = new AtomicLong(1_000_000_000L);
        long interval = 500_000_000L;
        var feed = new TermFeed(Terminal.of(40, 10), interval, clock::get, frames::add);
        feed.accept(bytes("line 0\r\n"), 0, bytes("line 0\r\n").length);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (frames.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(frames).hasSize(1); // the first parse goes out at once
        for (int i = 1; i < 1000; i++) {
            feed.accept(bytes("line " + i + "\r\n"), 0, bytes("line " + i + "\r\n").length);
        }
        assertThat(frames).hasSize(1); // the rest wait for the interval
        while (frames.size() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(frames).hasSize(2);
        assertThat(frames.getLast().terminal().screen().text()).endsWith("line 999");
        feed.close();
        assertThat(frames).hasSize(2); // nothing new to hand over
    }

    @Example
    void aRedrawWrittenInTwoPiecesIsShownWhole() throws InterruptedException {
        var frames = new CopyOnWriteArrayList<TermFeed.Frame>();
        var shown = Terminal.of(20, 4).feed(bytes("$ g\r\nlist"));
        var feed = new TermFeed(shown, 8_000_000L, 200_000_000L, System::nanoTime, frames::add);
        feed.accept(bytes("\u001b[A\r$ gi\r\n\u001b[J"), 0, bytes("\u001b[A\r$ gi\r\n\u001b[J").length);
        Thread.sleep(20);
        feed.accept(bytes("list"), 0, 4);
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (frames.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        feed.close();
        assertThat(frames).extracting(f -> f.terminal().screen().text()).containsOnly("$ gi\nlist");
    }

    @Example
    void aResizeIsHandedOverAtOnce() {
        var frames = new ArrayList<TermFeed.Frame>();
        var clock = new AtomicLong();
        var feed = new TermFeed(Terminal.of(40, 10), Long.MAX_VALUE / 4, clock::get, frames::add);
        feed.resize(50, 12);
        assertThat(frames).hasSize(1);
        assertThat(frames.getLast().terminal().screen().cols()).isEqualTo(50);
        feed.resize(50, 12);
        assertThat(frames).hasSize(1); // the same size again changes nothing
    }

    @Example
    void afterCloseNothingIsParsed() {
        var frames = new ArrayList<TermFeed.Frame>();
        var feed = new TermFeed(Terminal.of(10, 3), 0, () -> 0, frames::add);
        feed.close();
        feed.accept(bytes("late"), 0, 4);
        feed.close();
        assertThat(frames).isEmpty();
    }

    @Example
    void aSynchronizedUpdateIsShownWhenItEnds() throws InterruptedException {
        var frames = new CopyOnWriteArrayList<TermFeed.Frame>();
        var feed = new TermFeed(Terminal.of(20, 3), 1_000_000L, System::nanoTime, frames::add);
        Thread.sleep(5);
        feed.accept(bytes("\u001b[?2026hhalf"), 0, bytes("\u001b[?2026hhalf").length);
        Thread.sleep(40);
        assertThat(frames).isEmpty(); // half drawn: held back
        feed.accept(bytes(" whole\u001b[?2026l"), 0, bytes(" whole\u001b[?2026l").length);
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (frames.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(2);
        }
        assertThat(frames.getFirst().terminal().screen().text()).isEqualTo("half whole");
        feed.close();
    }
}
