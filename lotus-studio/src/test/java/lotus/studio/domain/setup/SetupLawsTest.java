package lotus.studio.domain.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.McpStatus;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.Origin;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Switches;
import lotus.agent.setup.Target;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The Skills &amp; MCP page's laws: {@link Setup#rows} names each item once and only names holding
 * the filter; the global scope shows none of the project's items and the project scope shows them;
 * clearing the filter gives the unfiltered rows; the global scope answers with the snapshot's own
 * global layers; one field of the dialog changes and the others stay; closing the dialog changes
 * nothing else; a server's draft tries as that server.
 */
class SetupLawsTest {

  private static McpServers.Server server(String name) {
    return new McpServers.Server(
        name, McpServers.Kind.STDIO, "npx", List.of("-y", "@acme/" + name), Map.of(), "", Map.of());
  }

  private static Effective.Entry entry(Item item, Origin origin) {
    return switch (item.kind()) {
      case MCP ->
          new Effective.Entry(item, origin, "", new Effective.Payload.Server(server(item.name())));
      case SKILL ->
          new Effective.Entry(
              item,
              origin,
              "",
              new Effective.Payload.Folder(Path.of("/tmp/skills/" + item.name())));
      case COMMAND, AGENT ->
          new Effective.Entry(
              item,
              origin,
              "",
              new Effective.Payload.File(Path.of("/tmp/files/" + item.name() + ".md")));
      case PLUGIN ->
          new Effective.Entry(
              item,
              origin,
              "",
              new Effective.Payload.Folder(Path.of("/tmp/plugins/" + item.name())));
      case HOOK ->
          new Effective.Entry(
              item,
              origin,
              "",
              new Effective.Payload.Hook(
                  new lotus.agent.Lifecycle.Command(
                      lotus.agent.Lifecycle.Event.PRE_TOOL_USE, "", "true", 600)));
    };
  }

  private static Snapshot snapshot(Switches global, Switches project) {
    var entries = new ArrayList<Effective.Entry>();
    entries.add(entry(Item.mcp("github"), Origin.LOTUS));
    entries.add(entry(Item.mcp("context7"), Origin.CLAUDE_CODE));
    entries.add(entry(Item.mcp("codex-db"), Origin.CODEX));
    entries.add(entry(Item.mcp("local-db"), Origin.LOCAL));
    entries.add(entry(Item.mcp("mine"), Origin.PROJECT));
    entries.add(entry(Item.skill("review"), Origin.CLAUDE_CODE));
    entries.add(entry(Item.skill("docs"), Origin.LOTUS));
    entries.add(entry(Item.command("ship"), Origin.LOTUS));
    entries.add(entry(Item.agent("tester"), Origin.CODEX));
    entries.add(entry(Item.plugin("acme@official"), Origin.LOTUS));
    return new Snapshot(entries, Switches.EMPTY, Switches.EMPTY, global, project, List.of());
  }

  @Provide
  Arbitrary<String> filters() {
    return Arbitraries.of("", " ", "git", "Git", "co", "review", "nothing-here", "db");
  }

  @Property
  void rowsHoldEachItemOnceAndOnlyNamesWithTheFilter(@ForAll("filters") String filter) {
    var setup = Setup.NONE.snapshot(snapshot(Switches.EMPTY, Switches.EMPTY)).filter(filter);
    var rows = setup.rows();
    var items = rows.stream().map(Effective.Entry::item).toList();
    assertThat(items).doesNotHaveDuplicates();
    var q = filter.strip().toLowerCase(java.util.Locale.ROOT);
    for (var e : rows) {
      assertThat(e.item().name().toLowerCase(java.util.Locale.ROOT)).contains(q);
    }
  }

  @Property
  void theGlobalScopeHidesTheProjectsItemsAndTheProjectScopeShowsThem(
      @ForAll("filters") String filter) {
    var snapshot = snapshot(Switches.EMPTY, Switches.EMPTY);
    var global = Setup.NONE.snapshot(snapshot).filter(filter).rows();
    var project = Setup.NONE.snapshot(snapshot).scope(Setup.Scope.PROJECT).filter(filter).rows();

    assertThat(global).noneMatch(e -> e.origin() == Origin.PROJECT);
    assertThat(project).containsAll(global);
    for (var e : snapshot.inventory()) {
      if (e.origin() == Origin.PROJECT) {
        assertThat(project.contains(e)).isEqualTo(holds(e.item().name(), filter));
      }
    }
  }

  /** Whether {@code name} holds {@code filter}, as the page reads it. */
  private static boolean holds(String name, String filter) {
    return filter.strip().isEmpty()
        || name.toLowerCase(java.util.Locale.ROOT)
            .contains(filter.strip().toLowerCase(java.util.Locale.ROOT));
  }

  @Property
  void clearingTheFilterGivesTheUnfilteredRowsBack(@ForAll("filters") String filter) {
    var snapshot = snapshot(Switches.EMPTY, Switches.EMPTY);
    var unfiltered = Setup.NONE.snapshot(snapshot).rows();
    var cleared = Setup.NONE.snapshot(snapshot).filter(filter).filter("").rows();
    assertThat(cleared).isEqualTo(unfiltered);
  }

  @Property
  void theGlobalScopeAnswersWithTheSnapshotsGlobalLayers(@ForAll("switches") Switches global) {
    var snapshot = snapshot(global, Switches.EMPTY);
    var setup = Setup.NONE.snapshot(snapshot);
    for (var e : setup.rows()) {
      for (var target : Target.values()) {
        assertThat(setup.on(e, target)).isEqualTo(Effective.on(e, global, target));
      }
    }
  }

  @Provide
  Arbitrary<Switches> switches() {
    var targets = Arbitraries.of(Target.values()).list().ofMaxSize(3).map(HashSet::new);
    var items =
        Arbitraries.of("mcp:github", "skill:review", "plugin:acme@official", "command:ship");
    return Combinators.combine(items, targets, Arbitraries.of(true, false))
        .as((key, targetsOf, on) -> {
          var layer = Switches.EMPTY;
          var item = Item.parse(key).orElseThrow();
          for (var target : targetsOf) {
            layer = layer.set(item, Optional.of(target), on);
          }
          return layer;
        });
  }

  @Property
  void aFieldOfTheDialogChangesAndTheOthersStay(@ForAll("names") String name) {
    var form = Setup.Form.editing("github", McpDraft.EMPTY.scope(McpScope.USER), "the keychain");
    var changed = form.draft(form.draft().name(name));

    assertThat(changed.draft().name()).isEqualTo(name);
    assertThat(changed.paste()).isEqualTo(form.paste());
    assertThat(changed.where()).isEqualTo(form.where());
    assertThat(changed.editing()).isEqualTo(form.editing());
    assertThat(changed.phase()).isEqualTo(form.phase());
    assertThat(changed.attempt()).isEqualTo(form.attempt() + 1);
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.of("", "x", "github", "a name with blanks");
  }

  @Property
  void closingTheDialogChangesNothingElseInThePage(@ForAll("filters") String filter) {
    var before =
        Setup.NONE
            .snapshot(snapshot(Switches.EMPTY, Switches.EMPTY))
            .scope(Setup.Scope.PROJECT)
            .filter(filter)
            .form(Setup.Form.EMPTY);
    var closed = before.form(Optional.empty());

    assertThat(closed.scope()).isEqualTo(before.scope());
    assertThat(closed.filter()).isEqualTo(before.filter());
    assertThat(closed.snapshot()).isSameAs(before.snapshot());
    assertThat(closed.rows()).isEqualTo(before.rows());
    assertThat(closed.form()).isEmpty();
    assertThat(before.form()).isPresent();
  }

  @Property
  void aServersDraftTriesAsThatServer(@ForAll("serverNames") String name) {
    var s = server(name);
    var draft = McpDraft.of(s, McpScope.USER);
    var tried = draft.server();

    assertThat(tried).isEqualTo(lotus.api.Result.ok(s));
  }

  @Provide
  Arbitrary<String> serverNames() {
    return Arbitraries.of("github", "context7", "a.b_c-d", "x");
  }

  @Property
  void onlyServersMayBeEditedOrRemoved(@ForAll("origins") Origin origin) {
    var mcp = Setup.writable(entry(Item.mcp("github"), origin));
    var skill = Setup.writable(entry(Item.skill("review"), origin));

    assertThat(mcp.isPresent()).isEqualTo(origin != Origin.PLUGIN);
    assertThat(skill).isEmpty();
  }

  @Provide
  Arbitrary<Origin> origins() {
    return Arbitraries.of(Origin.values());
  }

  @Property
  void codexIsOfferedNoCommandsOrHooks(@ForAll("kinds") Item.Kind kind) {
    assertThat(Setup.offered(kind, Target.CODEX))
        .isEqualTo(kind != Item.Kind.COMMAND && kind != Item.Kind.HOOK);
    assertThat(Setup.offered(kind, Target.LOTUS)).isTrue();
    assertThat(Setup.offered(kind, Target.CLAUDE_CODE)).isTrue();
  }

  @Provide
  Arbitrary<Item.Kind> kinds() {
    return Arbitraries.of(Item.Kind.values());
  }

  @Property
  void everyTargetHasANameAndStudioIsNotLotuspad(@ForAll("targets") Target target) {
    assertThat(Setup.title(target)).isNotEmpty();
    assertThat(Setup.title(Target.LOTUS)).isEqualTo("Studio");
  }

  @Provide
  Arbitrary<Target> targets() {
    return Arbitraries.of(Target.values());
  }

  @Property
  void onlyTheServersThatWaitAreOfferedASignInAndOnlyWhileOneRuns() {
    var servers =
        List.of(
            new McpStatus("github", McpStatus.State.CONNECTED, ""),
            new McpStatus("sentry", McpStatus.State.NEEDS_AUTH, ""),
            new McpStatus("linear", McpStatus.State.FAILED, "no key"));
    var signIns = Setup.SignIns.NONE.checking(true).seen(servers);

    assertThat(signIns.checking()).isFalse();
    assertThat(signIns.knows()).isTrue();
    assertThat(signIns.waiting()).extracting(McpStatus::server).containsExactly("sentry");
    assertThat(signIns.busy(Optional.of("sentry")).busy()).contains("sentry");
    assertThat(Setup.NONE.signIns().knows()).isFalse();
    assertThat(Setup.NONE.signIns().waiting()).isEmpty();
  }

  @Property
  void nothingReadYetListsNothingAndRemovingIsRemembered() {
    assertThat(Setup.NONE.rows()).isEmpty();
    assertThat(Setup.NONE.snapshot(Snapshot.EMPTY).rows()).isEmpty();
    assertThat(
            Setup.NONE
                .snapshot(Snapshot.EMPTY)
                .scope(Setup.Scope.PROJECT)
                .removing(Optional.of("x"))
                .removing())
        .contains("x");
    assertThat(Setup.Scope.values()).hasSize(2);
  }
}
