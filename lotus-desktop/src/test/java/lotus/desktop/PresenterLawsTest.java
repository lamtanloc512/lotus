package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** The render thread draws the newest frame, in order, and closes every frame once. */
class PresenterLawsTest {

    /** A frame that counts how often it is closed. */
    private record Frame(int number, AtomicInteger closes) implements AutoCloseable {
        Frame(int number) {
            this(number, new AtomicInteger());
        }

        @Override
        public void close() {
            closes.incrementAndGet();
        }
    }

    @Property(tries = 60)
    void everyFrameIsClosedOnceAndTheNewestIsDrawnInOrder(
            @ForAll @Size(min = 1, max = 40) List<@IntRange(min = 0, max = 300) Integer> offerPausesMicros,
            @ForAll @IntRange(min = 0, max = 400) int drawMicros) throws InterruptedException {
        int count = offerPausesMicros.size();
        var drawn = Collections.synchronizedList(new ArrayList<Integer>());
        var lastDrawn = new CountDownLatch(1);
        var frames = new ArrayList<Frame>();
        var presenter = new Presenter<Frame>("test-render", f -> {
            LockSupport.parkNanos(drawMicros * 1_000L);
            drawn.add(f.number());
            if (f.number() == count) {
                lastDrawn.countDown();
            }
        }, e -> {
            throw new AssertionError(e);
        });
        for (int i = 1; i <= count; i++) {
            var frame = new Frame(i);
            frames.add(frame);
            presenter.offer(frame);
            LockSupport.parkNanos(offerPausesMicros.get(i - 1) * 1_000L);
        }
        assertThat(lastDrawn.await(5, TimeUnit.SECONDS)).as("the last frame offered is drawn").isTrue();
        presenter.close();

        assertThat(frames).allSatisfy(f -> assertThat(f.closes()).hasValue(1));
        assertThat(drawn).isSorted().doesNotHaveDuplicates().endsWith(count);
        assertThat(presenter.idle()).isTrue();
    }

    @Example
    void afterCloseNothingIsDrawnAndAnOfferIsClosedAtOnce() {
        var drawn = new AtomicInteger();
        var presenter = new Presenter<Frame>("test-render", f -> drawn.incrementAndGet(), e -> {
        });
        presenter.close();
        var late = new Frame(1);
        presenter.offer(late);
        presenter.close();

        assertThat(late.closes()).hasValue(1);
        assertThat(drawn).hasValue(0);
    }

    @Example
    void aFrameThatFailsIsReportedAndTheNextIsDrawn() throws InterruptedException {
        var failures = Collections.synchronizedList(new ArrayList<Throwable>());
        var failed = new CountDownLatch(1);
        var second = new CountDownLatch(1);
        var presenter = new Presenter<Frame>("test-render", f -> {
            if (f.number() == 1) {
                throw new IllegalStateException("no drawable");
            }
            second.countDown();
        }, e -> {
            failures.add(e);
            failed.countDown();
        });
        var first = new Frame(1);
        presenter.offer(first);
        assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();
        var next = new Frame(2);
        presenter.offer(next);

        assertThat(second.await(5, TimeUnit.SECONDS)).isTrue();
        presenter.close();
        assertThat(failures).singleElement().extracting(Throwable::getMessage).isEqualTo("no drawable");
        assertThat(first.closes()).hasValue(1);
        assertThat(next.closes()).hasValue(1);
    }

    @Example
    void anOfferIfEmptyNeverReplacesAWaitingFrame() throws InterruptedException {
        var drawing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var drawn = Collections.synchronizedList(new ArrayList<Integer>());
        var allDrawn = new CountDownLatch(3);
        var secondTaken = new CountDownLatch(1);
        var presenter = new Presenter<Frame>("test-render", f -> {
            drawing.countDown();
            if (f.number() == 2) {
                secondTaken.countDown();
            }
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            drawn.add(f.number());
            allDrawn.countDown();
        }, e -> {
            throw new AssertionError(e);
        });
        var first = new Frame(1);
        presenter.offer(first);
        assertThat(drawing.await(5, TimeUnit.SECONDS)).isTrue();
        var waiting = new Frame(2);
        presenter.offer(waiting);
        var repeat = new Frame(3);
        assertThat(presenter.offerIfEmpty(repeat)).isFalse();
        assertThat(repeat.closes()).hasValue(1);
        release.countDown();
        assertThat(secondTaken.await(5, TimeUnit.SECONDS)).isTrue();
        var again = new Frame(4);
        assertThat(presenter.offerIfEmpty(again)).isTrue();
        assertThat(allDrawn.await(5, TimeUnit.SECONDS)).isTrue();
        presenter.close();

        assertThat(drawn).containsExactly(1, 2, 4);
        assertThat(List.of(first, waiting, again)).allSatisfy(f -> assertThat(f.closes()).hasValue(1));
    }
}
