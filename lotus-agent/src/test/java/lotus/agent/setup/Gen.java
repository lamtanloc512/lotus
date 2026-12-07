package lotus.agent.setup;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lotus.agent.McpServers;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

/** Generators for the setup's laws. */
final class Gen {

  private Gen() {}

  static Arbitrary<String> name() {
    return Arbitraries.strings().withChars("abcxyz019-_").ofMinLength(1).ofMaxLength(6);
  }

  static Arbitrary<String> text() {
    return Arbitraries.strings().withChars("ab \"\\'=#[]{}é$\n\t:.,").ofMaxLength(10);
  }

  static Arbitrary<Item> item() {
    return Combinators.combine(
            Arbitraries.of(Item.Kind.class), Arbitraries.of("a", "b", "c", "x:y", "p@m"))
        .as(Item::new);
  }

  static Arbitrary<Switches> switches() {
    var one =
        Combinators.combine(
                item(), Arbitraries.of(Target.class).optional(), Arbitraries.of(true, false))
            .as((i, t, on) -> (UnaryOperator<Switches>) s -> s.set(i, t, on));
    return one.list()
        .ofMaxSize(6)
        .map(ops -> {
          var s = Switches.EMPTY;
          for (var op : ops) {
            s = op.apply(s);
          }
          return s;
        });
  }

  static Arbitrary<Map<String, String>> strings() {
    return Arbitraries.maps(name(), text()).ofMaxSize(3);
  }

  /** A server Codex accepts: its name in its letters, standard input and output or HTTP. */
  static Arbitrary<McpServers.Server> codexServer() {
    var stdio =
        Combinators.combine(
                name(), text().filter(t -> !t.isBlank()), text().list().ofMaxSize(3), strings())
            .as((n, c, a, e) ->
                new McpServers.Server(n, McpServers.Kind.STDIO, c, a, e, "", Map.of()));
    var http =
        Combinators.combine(name(), name().map(n -> "https://" + n + ".example/mcp"), strings())
            .as((n, u, h) ->
                new McpServers.Server(n, McpServers.Kind.HTTP, "", List.of(), Map.of(), u, h));
    return Arbitraries.oneOf(stdio, http);
  }

  static Arbitrary<List<McpServers.Server>> codexServers() {
    return codexServer()
        .array(McpServers.Server[].class)
        .ofMaxSize(4)
        .map(l ->
            Arrays.stream(l)
                .collect(
                    Collectors.toMap(
                        McpServers.Server::name, s -> s, (a, b) -> a, LinkedHashMap::new))
                .values()
                .stream()
                .toList());
  }

  static Arbitrary<Effective.Entry> entry() {
    var server =
        name()
            .map(n ->
                (Effective.Payload)
                    new Effective.Payload.Server(
                        new McpServers.Server(
                            n,
                            McpServers.Kind.HTTP,
                            "",
                            List.of(),
                            Map.of(),
                            "https://" + n + ".example",
                            Map.of())));
    var folder =
        name().map(n -> (Effective.Payload) new Effective.Payload.Folder(Path.of("/lib/" + n)));
    var file =
        name()
            .map(n -> (Effective.Payload) new Effective.Payload.File(Path.of("/lib/" + n + ".md")));
    return Combinators.combine(
            item(),
            Arbitraries.of(Origin.class),
            Arbitraries.of("", "", "p@m", "q"),
            Arbitraries.oneOf(server, folder, file))
        .as(Effective.Entry::new);
  }

  static Arbitrary<List<Effective.Entry>> inventory() {
    return entry().list().ofMaxSize(8);
  }

  static Optional<Target> any() {
    return Optional.empty();
  }
}
