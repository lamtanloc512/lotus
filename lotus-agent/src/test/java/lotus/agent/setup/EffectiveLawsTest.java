package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What a target gets: never what is switched off for it, the global set under an empty project, in order. */
class EffectiveLawsTest {

    @Provide
    Arbitrary<List<Effective.Entry>> inventory() {
        return Gen.inventory();
    }

    @Provide
    Arbitrary<Switches> layer() {
        return Gen.switches();
    }

    @Property(tries = 300)
    void anItemSwitchedOffIsInNoProjection(@ForAll("inventory") List<Effective.Entry> inventory,
                                           @ForAll("layer") Switches global, @ForAll("layer") Switches project,
                                           @ForAll Target target) {
        var layers = global.combine(project);
        var got = Effective.of(inventory, layers, target);
        assertThat(got).allMatch(e -> layers.on(e.item(), target));
        assertThat(got).allMatch(e -> !e.inPlugin() || layers.on(Item.plugin(e.plugin()), target));
        var claude = Projection.claude(new Projection.Claude(got, Path.of("/work"), false, Optional.empty(), ""));
        var codex = Projection.codex(new Projection.Codex(got, "", java.util.Map.of(), java.util.Map.of()));
        for (var e : inventory) {
            if (Effective.on(e, layers, target) || got.stream().anyMatch(g -> shares(g, e))) {
                continue;
            }
            if (e.payload() instanceof Effective.Payload.Server(var s)) {
                assertThat(Projection.servers(got)).noneMatch(x -> x.name().equals(s.name()));
            }
            for (var files : List.of(claude, codex)) {
                assertThat(files.files().values()).noneMatch(f -> f instanceof Projection.File.Link(var to)
                        && to.equals(path(e)));
            }
        }
    }

    private static Path path(Effective.Entry e) {
        return switch (e.payload()) {
            case Effective.Payload.Folder(var p) -> p;
            case Effective.Payload.File(var p) -> p;
            case Effective.Payload.Server s -> null;
        };
    }

    /** Whether {@code g} hands over what {@code e} is made of too: the same folder or file, or a server of its name. */
    private static boolean shares(Effective.Entry g, Effective.Entry e) {
        if (g.payload() instanceof Effective.Payload.Server(var a) && e.payload() instanceof Effective.Payload.Server(var b)) {
            return a.name().equals(b.name());
        }
        return path(e) != null && path(e).equals(path(g));
    }

    @Property(tries = 300)
    void anEmptyProjectGivesTheGlobalSet(@ForAll("inventory") List<Effective.Entry> inventory,
                                         @ForAll("layer") Switches global, @ForAll Target target) {
        assertThat(Effective.of(inventory, global.combine(Switches.EMPTY), target))
                .isEqualTo(Effective.of(inventory, global, target));
    }

    @Property(tries = 300)
    void aPartOfAPluginThatIsOffIsNeverThere(@ForAll("inventory") List<Effective.Entry> inventory,
                                             @ForAll("layer") Switches layers, @ForAll Target target) {
        var off = layers.set(Item.plugin("p@m"), Optional.of(target), false);
        assertThat(Effective.of(inventory, off, target)).noneMatch(e -> e.plugin().equals("p@m"));
    }

    @Property(tries = 300)
    void itIsASubListInOrder(@ForAll("inventory") List<Effective.Entry> inventory, @ForAll("layer") Switches layers,
                             @ForAll Target target) {
        var got = Effective.of(inventory, layers, target);
        int i = 0;
        for (var e : got) {
            while (inventory.get(i) != e) {
                i++;
            }
            i++;
        }
        assertThat(inventory).containsAll(got);
    }

    @Property(tries = 200)
    void aSnapshotFindsTheFirstEntryOfAnItemAndAnswersAsItsLayers(@ForAll("inventory") List<Effective.Entry> inventory,
                                                                  @ForAll("layer") Switches global,
                                                                  @ForAll("layer") Switches project) {
        var snapshot = new Snapshot(inventory, Switches.EMPTY, Switches.EMPTY, global, project, List.of());
        for (var e : inventory) {
            assertThat(snapshot.entry(e.item())).contains(inventory.stream().filter(x -> x.item().equals(e.item()))
                    .findFirst().orElseThrow());
            for (var t : Target.values()) {
                assertThat(snapshot.on(e, t)).isEqualTo(Effective.on(e, global.combine(project), t));
            }
        }
    }
}
