package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

class LoopTest {

    @Example
    void backgroundCommandsQueueTheirResultAndWakeTheHost() throws InterruptedException {
        var woken = new Semaphore(0);
        try (var loop = Loop.background(Counter.FETCH, Size.of(300, 200), Trees.TEXT, woken::release)) {
            loop.send(new Counter.Load(false));
            assertThat(loop.frame()).isTrue();
            assertThat(loop.state().status()).isEqualTo("loading");
            assertThat(woken.tryAcquire(5, TimeUnit.SECONDS)).isTrue();
            assertThat(loop.pending()).isEqualTo(1);
            loop.frame();
            assertThat(loop.state().status()).isEqualTo("ok data");
        }
    }

    @Example
    void aThrowingBackgroundCommandBecomesAnErrResult() throws InterruptedException {
        var woken = new Semaphore(0);
        try (var loop = Loop.background(Counter.FETCH, Size.of(300, 200), Trees.TEXT, woken::release)) {
            loop.send(new Counter.Load(true));
            loop.frame();
            assertThat(woken.tryAcquire(5, TimeUnit.SECONDS)).isTrue();
            loop.frame();
            assertThat(loop.state().status()).isEqualTo("error boom");
        }
    }

    @Property(tries = 50)
    void sendIsSafeFromManyThreads(@ForAll @IntRange(min = 1, max = 8) int threads,
                                   @ForAll @IntRange(max = 200) int each) throws InterruptedException {
        try (var loop = Loop.inline(Counter.PROGRAM, Size.of(300, 200), Trees.TEXT)) {
            var workers = new Thread[threads];
            for (int t = 0; t < threads; t++) {
                workers[t] = Thread.ofVirtual().start(() -> {
                    for (int i = 0; i < each; i++) {
                        loop.send(new Counter.Inc());
                    }
                });
            }
            for (var w : workers) {
                w.join();
            }
            loop.frame();
            assertThat(loop.state().count()).isEqualTo(threads * each);
        }
    }

    @Example
    void anIdleFrameReportsNoWork() {
        try (var loop = Loop.inline(Counter.PROGRAM, Size.of(300, 200), Trees.TEXT)) {
            var before = loop.measured();
            assertThat(loop.frame()).isFalse();
            assertThat(loop.measured()).isSameAs(before);
            loop.resize(Size.of(300, 200));
            assertThat(loop.measured()).isSameAs(before);
            loop.resize(Size.of(100, 50));
            assertThat(loop.measured().root().bounds()).isEqualTo(Rect.of(Size.of(100, 50)));
        }
    }
}
