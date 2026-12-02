package lotus.process;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Tuple;

final class Generators {

    static final ProcessId ID = new ProcessId("p");

    private Generators() {
    }

    static Arbitrary<byte[]> chunks(int maxSize) {
        return Arbitraries.bytes().array(byte[].class).ofMaxSize(maxSize);
    }

    static Arbitrary<byte[]> nonEmptyChunks() {
        return Arbitraries.bytes().array(byte[].class).ofMinSize(1).ofMaxSize(12);
    }

    static Arbitrary<ProcessId> ids() {
        return Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(8).map(ProcessId::new);
    }

    static Arbitrary<Map<String, String>> environments() {
        var keys = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(4);
        var values = Arbitraries.strings().alpha().numeric().ofMaxLength(6);
        return Arbitraries.maps(keys, values).ofMaxSize(5);
    }

    static Arbitrary<Launch> launches() {
        var program = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6);
        var args = Arbitraries.strings().alpha().ofMaxLength(4).list().ofMaxSize(3);
        var directory = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6).map(d -> Path.of("/tmp", d));
        var size = Combinators.combine(Arbitraries.integers().between(1, 400), Arbitraries.integers().between(1, 200))
                .as(WindowSize::new);
        Arbitrary<Io> io = Arbitraries.oneOf(size.map(Io.Terminal::new), Arbitraries.just(new Io.Pipes()));
        return Combinators.combine(program, args, directory, environments(), io).as((p, a, d, e, i) -> {
            var command = new ArrayList<String>();
            command.add(p);
            command.addAll(a);
            return new Launch(command, d, e, i);
        });
    }

    static Arbitrary<Exit> ends() {
        return Arbitraries.oneOf(
                Arbitraries.integers().between(-3, 300).map(Exit.Exited::new),
                Arbitraries.integers().between(1, 64).map(Exit.Killed::new));
    }

    static Arbitrary<ProcessEvent> events() {
        return Arbitraries.frequencyOf(
                Tuple.of(2, Arbitraries.longs().between(1, 99_999).map(pid -> new ProcessEvent.Started(ID, pid))),
                Tuple.of(4, nonEmptyChunks().map(b -> new ProcessEvent.Output(ID, b))),
                Tuple.of(2, ends().map(e -> new ProcessEvent.Ended(ID, e))),
                Tuple.of(1, Arbitraries.just(new ProcessEvent.Ended(ID, new Exit.NotStarted("no")))));
    }

    static Arbitrary<List<ProcessEvent>> wellFormed() {
        var started = Arbitraries.longs().between(1, 99_999).map(pid -> new ProcessEvent.Started(ID, pid));
        var outputs = nonEmptyChunks().map(b -> new ProcessEvent.Output(ID, b)).list().ofMaxSize(6);
        var end = ends().map(e -> new ProcessEvent.Ended(ID, e));
        Arbitrary<List<ProcessEvent>> ran = Combinators.combine(started, outputs, end).as((s, o, e) -> {
            var all = new ArrayList<ProcessEvent>();
            all.add(s);
            all.addAll(o);
            all.add(e);
            return List.copyOf(all);
        });
        var notStarted = Arbitraries.strings().ofMaxLength(5)
                .map(r -> List.<ProcessEvent>of(new ProcessEvent.Ended(ID, new Exit.NotStarted(r))));
        return Arbitraries.frequencyOf(Tuple.of(4, ran), Tuple.of(1, notStarted));
    }

    static Arbitrary<List<ProcessEvent>> anySequences() {
        var random = events().list().ofMaxSize(8);
        var spliced = Combinators.combine(wellFormed(), events(), Arbitraries.integers().between(0, 8))
                .as((events, extra, at) -> {
                    var all = new ArrayList<>(events);
                    all.add(Math.min(at, all.size()), extra);
                    return List.<ProcessEvent>copyOf(all);
                });
        var cut = Combinators.combine(wellFormed(), Arbitraries.integers().between(0, 8))
                .as((events, n) -> events.subList(0, Math.min(n, events.size())));
        return Arbitraries.oneOf(random, wellFormed(), spliced, cut);
    }
}
