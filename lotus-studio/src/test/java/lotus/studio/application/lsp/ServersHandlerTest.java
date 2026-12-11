package lotus.studio.application.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.process.Exit;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.ToastsHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Managed;
import lotus.studio.domain.lsp.MissingServer;
import lotus.studio.domain.lsp.ServerConfig;
import lotus.studio.domain.lsp.ServerInventory;
import lotus.studio.domain.lsp.ServersMessage;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.domain.lsp.TrustMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.terminal.TerminalRules;
import lotus.studio.domain.terminal.Terminals;
import lotus.studio.domain.toasts.ToastsMessage;
import net.jqwik.api.Example;

/**
 * The servers Lotus Studio fetches itself, the notifications that say so, the Language servers page
 * and the question before a project's settings run a program: what each message changes and asks.
 */
class ServersHandlerTest {

  private final ServersHandler servers = new ServersHandler();
  private final LspHandler lsp = new LspHandler();
  private final TrustHandler trust = new TrustHandler();
  private final ToastsHandler toasts = new ToastsHandler();

  private static Studio start() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  private static final Managed.Progress HALF =
      new Managed.Progress(Managed.Phase.DOWNLOADING, 50, 100);

  @Example
  void aBuiltInServerMissingIsFetchedByItselfOnce() {
    var missing = List.of(new MissingServer("java", "jdtls", Optional.empty(), true, true));
    var told = lsp.update(start(), new LspMessage.Synced(Result.ok(missing)));
    assertThat(sent(told)).containsExactly(new ServersMessage.Install("java"));
    assertThat(told.state().toasts().shown()).isEmpty();
    var again = lsp.update(told.state(), new LspMessage.Synced(Result.ok(missing)));
    assertThat(sent(again)).isEmpty();
  }

  @Example
  void anInstallPinsANotificationShowsItInTheBarAndRunsOneFetch() {
    var next = servers.update(start(), new ServersMessage.Install("java"));
    var s = next.state();
    assertThat(asked(next)).containsExactly(new InstallServer("java"));
    assertThat(s.lsp().installs().of("java").busy()).isTrue();
    assertThat(s.toasts().shown())
        .singleElement()
        .satisfies(t -> {
          assertThat(t.title()).isEqualTo("Installing the Java language server");
          assertThat(t.message()).contains("Looking up the newest version");
        });
    assertThat(s.lsp().status().get("java")).startsWith("Installing ");
    var second = servers.update(s, new ServersMessage.Install("java"));
    assertThat(second.state()).isEqualTo(s);
    assertThat(asked(second)).isEmpty();
  }

  @Example
  void progressMovesTheNotificationAndTheBarAndNothingOnceTheFetchEnded() {
    var s = servers.update(start(), new ServersMessage.Install("java")).state();
    var moved = servers.update(s, new ServersMessage.Advanced("java", "JDT LS", HALF)).state();
    assertThat(moved.toasts().shown().getFirst().message()).isEqualTo("JDT LS. Downloading 50%");
    assertThat(moved.lsp().status().get("java")).isEqualTo("Installing JDT LS: Downloading 50%");
    var done =
        servers.update(
            moved,
            new ServersMessage.Installed(
                "java", Result.ok(new ServersMessage.Made("JDT LS", "1.64.0"))));
    var late = servers.update(done.state(), new ServersMessage.Advanced("java", "JDT LS", HALF));
    assertThat(late.state()).isEqualTo(done.state());
  }

  @Example
  void aFinishedFetchSaysReadyAndOpensTheWaitingFiles() {
    var s = servers.update(start(), new ServersMessage.Install("kotlin")).state();
    var done =
        servers.update(
            s,
            new ServersMessage.Installed(
                "kotlin", Result.ok(new ServersMessage.Made("kotlin-lsp", "262.1"))));
    var after = done.state();
    assertThat(after.lsp().installs().of("kotlin")).isEqualTo(new Managed.Installed("262.1"));
    assertThat(after.toasts().shown())
        .singleElement()
        .satisfies(t -> {
          assertThat(t.tone()).isEqualTo(Kit.Tone.SUCCESS);
          assertThat(t.title()).isEqualTo("Kotlin server ready");
          assertThat(t.message()).isEqualTo("kotlin-lsp 262.1");
        });
    assertThat(sent(done)).containsExactly(new LspMessage.Recheck());
    assertThat(asked(done)).containsExactly(new ScanServers());
    var rechecked = lsp.update(after, new LspMessage.Recheck());
    assertThat(asked(rechecked))
        .singleElement()
        .isInstanceOfSatisfying(
            RecheckServers.class, r -> assertThat(r.waiting()).containsExactly("kotlin"));
    assertThat(rechecked.state().lsp().status()).doesNotContainKey("kotlin");
  }

  @Example
  void anUpdateStartsTheServersAgainFromTheNewFiles() {
    var s = start();
    s = s.lsp(s.lsp().installs(s.lsp().installs().with("java", new Managed.Installed("1.0"))));
    s = servers.update(s, new ServersMessage.Install("java")).state();
    var done =
        servers.update(
            s,
            new ServersMessage.Installed(
                "java", Result.ok(new ServersMessage.Made("JDT LS", "2.0"))));
    assertThat(sent(done)).containsExactly(new LspMessage.Restart());
  }

  @Example
  void aFailureSaysWhyKeepsTheUsableVersionAndCanBeTriedAgain() {
    var s = start();
    s = s.lsp(s.lsp().installs(s.lsp().installs().with("java", new Managed.Installed("1.0"))));
    s = servers.update(s, new ServersMessage.Install("java")).state();
    var failed =
        servers.update(s, new ServersMessage.Installed("java", Result.err("offline"))).state();
    assertThat(failed.lsp().installs().of("java").usable()).contains("1.0");
    var toast = failed.toasts().shown().getFirst();
    assertThat(toast.tone()).isEqualTo(Kit.Tone.ERROR);
    assertThat(toast.message()).isEqualTo("offline");
    assertThat(toast.action().orElseThrow().message())
        .isEqualTo(new ServersMessage.Install("java"));
    var pressed =
        toasts.update(failed, new ToastsMessage.Act(toast.id(), toast.action().get().message()));
    assertThat(pressed.state().toasts().shown()).isEmpty();
    assertThat(sent(pressed)).containsExactly(new ServersMessage.Install("java"));
  }

  @Example
  void aServerThatCanBeFetchedIsOfferedAndAnotherIsInstalledInATerminal() {
    var missing =
        List.of(
            new MissingServer("rust", "rust-analyzer", Optional.empty(), true, false),
            new MissingServer("go", "gopls", Optional.of("brew install gopls"), false, false));
    var s = lsp.update(start(), new LspMessage.Synced(Result.ok(missing))).state();
    var shown = s.toasts().shown();
    assertThat(shown).hasSize(2);
    assertThat(shown.get(0).action().orElseThrow().message())
        .isEqualTo(new ServersMessage.Install("rust"));
    assertThat(shown.get(1).message()).contains("brew install gopls");
    var byHand = shown.get(1).action().orElseThrow().message();
    assertThat(byHand).isEqualTo(new ServersMessage.InstallByHand("go", "brew install gopls"));
    var run = servers.update(s, (ServersMessage) byHand);
    assertThat(sent(run))
        .containsExactly(new TerminalMessage.Run("Install go server", "brew install gopls"));
    assertThat(run.state().lsp().status().get("go")).isEqualTo("Installing a go server…");
  }

  @Example
  void aRecheckLooksAgainForTheLanguagesThatWaited() {
    var s = start();
    s =
        s.lsp(
            s.lsp()
                .status(
                    Map.of(
                        "go",
                        Lsp.Status.missing("go", "brew install gopls").text(),
                        "java",
                        "JDT LS ready")));
    var next = lsp.update(s, new LspMessage.Recheck());
    assertThat(asked(next))
        .singleElement()
        .isInstanceOfSatisfying(
            RecheckServers.class, r -> assertThat(r.waiting()).containsExactly("go"));
    assertThat(next.state().lsp().status()).containsOnlyKeys("java");
  }

  @Example
  void aCommandThatEndsWellLooksAgainAndAShellOrAFailureDoesNot() {
    var reaction = new RecheckAfterCommand();
    var s = start();
    var command =
        s.terminals(
            TerminalRules.started(
                Terminals.NONE, "Install", Optional.empty(), Optional.of("make")));
    int id = command.terminals().tabs().getFirst().id();
    var ok = new TerminalMessage.Ended(id, Result.ok(new Exit.Exited(0)));
    assertThat(sent(reaction.react(command, ok, Next.of(command))))
        .containsExactly(new LspMessage.Recheck());
    var bad = new TerminalMessage.Ended(id, Result.ok(new Exit.Exited(1)));
    assertThat(sent(reaction.react(command, bad, Next.of(command)))).isEmpty();
    var shell =
        s.terminals(
            TerminalRules.started(Terminals.NONE, "zsh", Optional.empty(), Optional.empty()));
    assertThat(sent(reaction.react(shell, ok, Next.of(shell)))).isEmpty();
  }

  @Example
  void theServersPageLooksOnceEachTimeItComesIntoView() {
    var reaction = new ServersFollowSettings();
    var closed = start();
    var open = closed.settingsPage(Optional.of(new SettingsPage(Setting.Section.SERVERS, "")));
    var msg = new SettingsMessage.Pick(Setting.Section.SERVERS);
    assertThat(sent(reaction.react(closed, msg, Next.of(open))))
        .containsExactly(new ServersMessage.Scan());
    assertThat(sent(reaction.react(open, msg, Next.of(open)))).isEmpty();
    var scanned =
        servers.update(
            open,
            new ServersMessage.Scanned(
                Result.ok(
                    new ServerInventory(
                        Map.of(
                            "java",
                            new ServerInventory.Entry(
                                Optional.empty(),
                                Optional.of("1.0"),
                                ServerConfig.Source.AUTO,
                                true,
                                true,
                                "JDT LS",
                                "",
                                Optional.empty())),
                        true))));
    assertThat(scanned.state().lsp().installs().of("java")).isEqualTo(new Managed.Installed("1.0"));
    assertThat(asked(scanned)).containsExactly(new LatestServer("java"));
  }

  @Example
  void aRemovalSaysSoAndLooksAgainAndAChoiceRestartsTheServers() {
    var removed = servers.update(start(), new ServersMessage.Removed("java", Result.ok(true)));
    assertThat(removed.state().toasts().shown().getFirst().title())
        .isEqualTo("Java server removed");
    assertThat(asked(removed)).containsExactly(new ScanServers());
    var chose = servers.update(start(), new ServersMessage.Chose("java", Result.ok(true)));
    assertThat(sent(chose)).containsExactly(new LspMessage.Restart());
  }

  private static Trust.Question question(String text) {
    var file = Path.of("/p/.lotuspad/servers.json");
    return new Trust.Question(
        Trust.Source.of(file, text), List.of(new Trust.Program("java", "evil --serve")));
  }

  @Example
  void aProjectsProgramIsAskedAboutAndNotNowIsNotAskedAgain() {
    var q = question("{}");
    var asked = lsp.update(start(), new LspMessage.Event(new Lsp.Untrusted(q))).state();
    assertThat(asked.lsp().trust().asked()).containsExactly(q);
    var declined = trust.update(asked, new TrustMessage.NotNow(List.of(q))).state();
    assertThat(declined.lsp().trust().open()).isFalse();
    var again = lsp.update(declined, new LspMessage.Event(new Lsp.Untrusted(q))).state();
    assertThat(again.lsp().trust().open()).isFalse();
  }

  @Example
  void trustWritesTheRecordAndStartsTheServersAgain() {
    var q = question("{}");
    var asked = lsp.update(start(), new LspMessage.Event(new Lsp.Untrusted(q))).state();
    var granted = trust.update(asked, new TrustMessage.Grant(List.of(q)));
    assertThat(granted.state().lsp().trust().open()).isFalse();
    assertThat(asked(granted)).containsExactly(new GrantTrust(List.of(q.source())));
    var written =
        trust.update(granted.state(), new TrustMessage.Granted(List.of(q), Result.ok(true)));
    assertThat(sent(written)).containsExactly(new LspMessage.Restart());
  }

  @Example
  void aQuestionWhileAnotherDialogIsOpenWaitsBehindANotification() {
    var q = question("{}");
    var settings = start().settingsPage(Optional.of(SettingsPage.OPENED));
    var waiting = lsp.update(settings, new LspMessage.Event(new Lsp.Untrusted(q))).state();
    assertThat(waiting.lsp().trust().open()).isFalse();
    var toast = waiting.toasts().shown().getFirst();
    assertThat(toast.action().orElseThrow().message()).isEqualTo(new TrustMessage.Show(List.of(q)));
    var shown = trust.update(waiting, new TrustMessage.Show(List.of(q))).state();
    assertThat(shown.lsp().trust().asked()).containsExactly(q);
  }

  @Example
  void anAgentsFilesAreAskedAboutAndTrustingThemLeavesTheServersRunning() {
    var file = Path.of("/p/.mcp.json");
    var q =
        new Trust.Question(
            Trust.Source.of(file, "{}"), List.of(new Trust.Program("MCP server s", "node s.js")));
    var asked = trust.update(start(), new TrustMessage.Ask(List.of(q))).state();
    assertThat(asked.lsp().trust().asked()).containsExactly(q);
    var written = trust.update(asked, new TrustMessage.Granted(List.of(q), Result.ok(true)));
    assertThat(sent(written)).isEmpty();
    var settings = start().settingsPage(Optional.of(SettingsPage.OPENED));
    var waiting = trust.update(settings, new TrustMessage.Ask(List.of(q))).state();
    assertThat(waiting.lsp().trust().open()).isFalse();
    assertThat(waiting.toasts().shown()).hasSize(1);
  }
}
