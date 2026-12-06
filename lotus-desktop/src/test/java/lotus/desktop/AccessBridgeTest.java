package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Ui;
import lotus.core.AccessTree;
import lotus.core.Interaction;
import org.junit.jupiter.api.Test;

/**
 * The bridge's callbacks, called through their native stubs as an adapter calls them: the first update is the whole
 * tree, later ones what changed, and a request becomes the {@link Interaction.Read} of the node it names. The
 * adapter here is a stand-in that records; the updates go into AccessKit's own library.
 */
@SuppressWarnings("restricted")
class AccessBridgeTest {

    private static final java.lang.invoke.MethodHandle CALL_FACTORY = Linker.nativeLinker()
            .downcallHandle(AccessKit.FACTORY);
    private static final java.lang.invoke.MethodHandle CALL_ACTION = Linker.nativeLinker()
            .downcallHandle(AccessKit.ACTION_HANDLER);
    private static final java.lang.invoke.MethodHandle CALL_DEACTIVATION = Linker.nativeLinker()
            .downcallHandle(AccessKit.DEACTIVATION_HANDLER);

    /** Records what the bridge asks of an adapter, and calls its callbacks as a reader would. */
    private static final class Recorder implements AccessBridge.Adapter {
        final AccessKit kit;
        final List<String> updates = new ArrayList<>();
        final List<Boolean> focus = new ArrayList<>();
        MemorySegment activation;
        MemorySegment action;
        MemorySegment deactivation;
        boolean onUiThread = true;
        boolean listening;
        boolean freed;
        int requestsFreed;

        Recorder(AccessKit kit) {
            this.kit = kit;
        }

        @Override
        public MemorySegment make(MemorySegment activation, MemorySegment action, MemorySegment deactivation) {
            this.activation = activation;
            this.action = action;
            this.deactivation = deactivation;
            return MemorySegment.ofAddress(1);
        }

        @Override
        public boolean activatesOnUiThread() {
            return onUiThread;
        }

        void activate() throws Throwable {
            take((MemorySegment) CALL_FACTORY.invokeExact(activation, MemorySegment.NULL));
            listening = true;
        }

        /** A reader starts and stops as AT-SPI says so: from a thread of the adapter's own. */
        MemorySegment activateElsewhere() throws Throwable {
            MemorySegment[] answer = new MemorySegment[1];
            Throwable[] failed = new Throwable[1];
            var thread = new Thread(() -> {
                try {
                    answer[0] = (MemorySegment) CALL_FACTORY.invokeExact(activation, MemorySegment.NULL);
                } catch (Throwable t) {
                    failed[0] = t;
                }
            });
            thread.start();
            thread.join();
            if (failed[0] != null) {
                throw failed[0];
            }
            listening = true;
            return answer[0];
        }

        void deactivateElsewhere() throws Throwable {
            Throwable[] failed = new Throwable[1];
            var thread = new Thread(() -> {
                try {
                    CALL_DEACTIVATION.invokeExact(deactivation, MemorySegment.NULL);
                } catch (Throwable t) {
                    failed[0] = t;
                }
            });
            thread.start();
            thread.join();
            if (failed[0] != null) {
                throw failed[0];
            }
            listening = false;
        }

        @Override
        public void update(MemorySegment adapter, MemorySegment factory) {
            if (!listening) {
                return;
            }
            try {
                take((MemorySegment) CALL_FACTORY.invokeExact(factory, MemorySegment.NULL));
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
        }

        private void take(MemorySegment update) {
            assertThat(update).isNotEqualTo(MemorySegment.NULL);
            try {
                updates.add(kit.debug(update));
            } finally {
                kit.free(update);
            }
        }

        void ask(byte code, long node) throws Throwable {
            try (var arena = Arena.ofConfined()) {
                var request = arena.allocate(AccessKit.REQUEST_SIZE, 8);
                request.set(ValueLayout.JAVA_BYTE, 0, code);
                request.set(ValueLayout.JAVA_LONG, 24, node);
                CALL_ACTION.invokeExact(action, request, MemorySegment.NULL);
            }
        }

        void select(long node, long anchorRun, long anchor, long focusRun, long focus) throws Throwable {
            try (var arena = Arena.ofConfined()) {
                var request = arena.allocate(AccessKit.REQUEST_SIZE, 8);
                request.set(ValueLayout.JAVA_BYTE, 0, (byte) 18);
                request.set(ValueLayout.JAVA_LONG, 24, node);
                request.set(ValueLayout.JAVA_BOOLEAN, 32, true);
                request.set(ValueLayout.JAVA_INT, 40, AccessKit.DATA_SET_TEXT_SELECTION);
                request.set(ValueLayout.JAVA_LONG, 48, anchorRun);
                request.set(ValueLayout.JAVA_LONG, 56, anchor);
                request.set(ValueLayout.JAVA_LONG, 64, focusRun);
                request.set(ValueLayout.JAVA_LONG, 72, focus);
                CALL_ACTION.invokeExact(action, request, MemorySegment.NULL);
            }
        }

        void type(long node, String text) throws Throwable {
            try (var arena = Arena.ofConfined()) {
                var request = arena.allocate(AccessKit.REQUEST_SIZE, 8);
                request.set(ValueLayout.JAVA_BYTE, 0, (byte) 10);
                request.set(ValueLayout.JAVA_LONG, 24, node);
                request.set(ValueLayout.JAVA_BOOLEAN, 32, true);
                request.set(ValueLayout.JAVA_INT, 40, AccessKit.DATA_VALUE);
                request.set(ValueLayout.ADDRESS, 48, arena.allocateFrom(text));
                CALL_ACTION.invokeExact(action, request, MemorySegment.NULL);
            }
        }

        @Override
        public void focused(MemorySegment adapter, boolean on) {
            focus.add(on);
        }

        @Override
        public void free(MemorySegment adapter) {
            freed = true;
        }

        @Override
        public void freeRequest(MemorySegment request) {
            requestsFreed++;
        }
    }

    @Test
    void aReaderGetsTheTreeThenChangesAndItsPressesDoWhatAPressDoes() throws Throwable {
        var kit = AccessKit.load();
        assumeTrue(kit.isPresent(), () -> AccessKit.why().orElse("no library"));
        Ui<String> ui = Ui.of();
        var app = AccessUpdateLawsTest.app(ui.column(ui.button("Save", "save"), ui.button("Open", "open")).grow(1));
        var recorder = new Recorder(kit.get());
        AccessTree[] last = {AccessTree.EMPTY};
        var bridge = new AccessBridge(kit.get(), recorder, previous -> last[0] = app.access(), read -> {
            var id = last[0].idOf(read.target()).orElseThrow();
            app.read(read.action(), id);
        }, Runnable::run, () -> 2, "Lotuspad");
        try {
            bridge.update();
            assertThat(recorder.updates).isEmpty();
            recorder.activate();
            assertThat(recorder.updates.getLast()).contains("TreeInfo").contains("\"Save\"").contains("\"Open\"")
                    .contains("Window");
            bridge.update();
            assertThat(recorder.updates.getLast()).doesNotContain("TreeInfo").contains("nodes: []");
            var save = last[0].nodes().stream().filter(n -> n.name().equals("Save")).findFirst().orElseThrow();
            recorder.ask((byte) 0, save.id());
            assertThat(recorder.requestsFreed).isEqualTo(1);
            app.settle();
            assertThat(app.state()).containsExactly("save");
            recorder.ask((byte) 7, save.id());
            recorder.ask((byte) 0, 9_999);
            assertThat(recorder.requestsFreed).isEqualTo(3);
            app.settle();
            assertThat(app.state()).containsExactly("save");
            bridge.focused(true);
            assertThat(recorder.focus).containsExactly(true);
        } finally {
            bridge.close();
            bridge.close();
        }
        assertThat(recorder.freed).isTrue();
        bridge.update();
        assertThat(recorder.updates).hasSize(2);
    }

    @Test
    void aReaderSelectsByRunsAndTypesIntoAnEditor() throws Throwable {
        var kit = AccessKit.load();
        assumeTrue(kit.isPresent(), () -> AccessKit.why().orElse("no library"));
        var app = AccessTextUpdateLawsTest.editor("first line\nsecond line", false);
        var recorder = new Recorder(kit.get());
        AccessTree[] last = {AccessTree.EMPTY};
        var bridge = new AccessBridge(kit.get(), recorder, previous -> last[0] = app.access(), read -> {
            var id = last[0].idOf(read.target()).orElseThrow();
            app.read(read.action(), id, read.data());
        }, Runnable::run, () -> 1, "w");
        try {
            recorder.activate();
            assertThat(recorder.updates.getLast()).contains("TextRun").contains("text_selection");
            var tree = last[0];
            var editor = tree.nodes().stream().filter(n -> n.text().isPresent()).findFirst().orElseThrow();
            long secondLine = editor.runs().get(1);
            recorder.select(editor.id(), secondLine, 0, secondLine, 6);
            recorder.type(editor.id(), "next");
            assertThat(recorder.requestsFreed).isEqualTo(2);
            assertThat(app.settle().state()).isEqualTo("first line\nnext line");
            bridge.update();
            assertThat(recorder.updates.getLast()).contains("next line").doesNotContain("first line");
        } finally {
            bridge.close();
        }
    }

    @Test
    void anAdapterAskingFromItsOwnThreadGetsTheWholeTreeFromTheUiThreadAndAgainAfterAStop() throws Throwable {
        var kit = AccessKit.load();
        assumeTrue(kit.isPresent(), () -> AccessKit.why().orElse("no library"));
        Ui<String> ui = Ui.of();
        var app = AccessUpdateLawsTest.app(ui.column(ui.button("Save", "save")).grow(1));
        var recorder = new Recorder(kit.get());
        recorder.onUiThread = false;
        var queue = new java.util.ArrayDeque<Runnable>();
        var bridge = new AccessBridge(kit.get(), recorder, previous -> app.access(), read -> { }, task -> {
            synchronized (queue) {
                queue.add(task);
            }
        }, () -> 1, "w");
        Runnable drain = () -> {
            while (true) {
                Runnable task;
                synchronized (queue) {
                    task = queue.poll();
                }
                if (task == null) {
                    return;
                }
                task.run();
            }
        };
        try {
            assertThat(recorder.activateElsewhere()).isEqualTo(MemorySegment.NULL);
            assertThat(recorder.updates).isEmpty();
            drain.run();
            assertThat(recorder.updates).hasSize(1);
            assertThat(recorder.updates.getLast()).contains("TreeInfo").contains("\"Save\"");
            bridge.update();
            assertThat(recorder.updates.getLast()).doesNotContain("TreeInfo").contains("nodes: []");
            recorder.deactivateElsewhere();
            drain.run();
            bridge.update();
            assertThat(recorder.updates).hasSize(2);
            recorder.activateElsewhere();
            drain.run();
            assertThat(recorder.updates).hasSize(3);
            assertThat(recorder.updates.getLast()).contains("TreeInfo").contains("\"Save\"");
        } finally {
            bridge.close();
        }
    }
}
