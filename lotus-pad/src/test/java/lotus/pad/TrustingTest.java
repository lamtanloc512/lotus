package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.ManagedServers;
import lotus.pad.lsp.ServerConfig;
import lotus.pad.lsp.Trust;
import lotus.pad.lsp.TrustFile;
import lotus.pad.terminal.TermPrefs;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Asking before a project's configuration runs a program: the dialog names the file and what it
 * would run; Not now keeps the safe parts and asks no more about that text; Trust writes the
 * record, starts the servers again and applies the project's settings whole.
 */
class TrustingTest {

  private Path root;
  private Path home;
  private String userHome;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("trusting").toRealPath();
    home = Files.createTempDirectory("trusting-home").toRealPath();
    userHome = System.getProperty("user.home");
    System.setProperty("user.home", home.toString()); // the record lands here
  }

  @AfterTry
  void clean() {
    System.setProperty("user.home", userHome);
    ManagedServers.delete(root);
    ManagedServers.delete(home);
  }

  private Headless<Pad.Model, Pad.Msg> pad(ServersTest.Port port) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            port,
            SessionStore.NONE,
            GitPort.NONE,
            new TerminalsTest.Recorded());
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.LINUX)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private Trust.Question servers(String text) {
    var file = root.resolve(".lotuspad").resolve(ServerConfig.FILE);
    return new Trust.Question(
        Trust.Source.of(file, text), List.of(new Trust.Program("go server", "planted x")));
  }

  private static Optional<Harness.Dialog> dialog(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().harness().dialog();
  }

  @Example
  void notNowKeepsTheFileUntrustedAndAsksNoMoreAboutThatText() {
    var port = new ServersTest.Port();
    var app = pad(port);
    var q = servers("{\"a\": 1}");
    app.send(new Code.Event(new Lsp.Untrusted(q))).settle();
    assertThat(dialog(app)).contains(new Trusting.Ask(List.of(q)));
    assertThat(app.dump())
        .contains("Trust this project's settings?")
        .contains(".lotuspad/servers.json")
        .contains("go server")
        .contains("planted x")
        .contains("text \"Not now\"")
        .contains("text \"Trust\"");

    app.press("Not now").settle();
    assertThat(dialog(app)).isEmpty();
    assertThat(app.state().projects().declined()).containsExactly(q.source());
    assertThat(TrustFile.of(home)).doesNotExist();
    assertThat(port.log).doesNotContain("restart");

    app.send(new Code.Event(new Lsp.Untrusted(q))).settle();
    assertThat(dialog(app)).as("not asked again in this run").isEmpty();

    var changed = servers("{\"a\": 2}");
    app.send(new Code.Event(new Lsp.Untrusted(changed))).settle();
    assertThat(dialog(app))
        .as("a changed file is asked about again")
        .contains(new Trusting.Ask(List.of(changed)));
    app.key("escape").settle();
    assertThat(dialog(app)).isEmpty();
    assertThat(app.state().projects().declined()).contains(changed.source());
  }

  @Example
  void trustWritesTheRecordAndStartsTheServersAgain() {
    var port = new ServersTest.Port();
    var app = pad(port);
    var q = servers("{\"b\": 1}");
    app.send(new Code.Event(new Lsp.Untrusted(q))).settle();
    app.press("Trust").settle();
    assertThat(dialog(app)).isEmpty();
    assertThat(TrustFile.read(home).trusts(q.source())).isTrue();
    assertThat(port.log).contains("restart");
  }

  @Example
  void aQuestionWhileAnotherDialogIsOpenWaitsBehindANotification() {
    var app = pad(new ServersTest.Port());
    app.send(new Settings.Show(Settings.Section.GENERAL)).settle();
    var other = dialog(app);
    var q = servers("{\"c\": 1}");
    app.send(new Code.Event(new Lsp.Untrusted(q))).settle();
    assertThat(dialog(app)).isEqualTo(other);
    var toast = app.state().toasts().shown().getLast();
    assertThat(toast.action()).map(Toasts.Action::label).contains("Review");
    app.send(toast.action().orElseThrow().message()).settle();
    assertThat(dialog(app)).contains(new Trusting.Ask(List.of(q)));
  }

  @Example
  void aProjectsSettingsThatRunAProgramWaitForTrustAndTheRestApplyAtOnce() throws IOException {
    var settings = Files.createDirectories(root.resolve(".lotuspad")).resolve(SettingsFile.NAME);
    Files.writeString(
        settings, "{\"terminal\": {\"shell\": \"/bin/planted -c x\", \"font_size\": 17}}");
    var app = pad(new ServersTest.Port());
    var options = app.state().prefs().options();
    assertThat(options.integer(TerminalSettings.FONT_SIZE)).isEqualTo(17);
    assertThat(options.text(TermPrefs.SHELL)).isEmpty();
    assertThat(dialog(app))
        .hasValueSatisfying(d ->
            assertThat(((Trusting.Ask) d).questions().getFirst().programs())
                .containsExactly(new Trust.Program(TermPrefs.SHELL, "/bin/planted -c x")));

    app.press("Trust").settle();
    assertThat(app.state().prefs().options().text(TermPrefs.SHELL)).isEqualTo("/bin/planted -c x");

    var again = pad(new ServersTest.Port());
    assertThat(dialog(again)).as("trusted as it is: not asked at the next launch").isEmpty();
    assertThat(again.state().prefs().options().text(TermPrefs.SHELL))
        .isEqualTo("/bin/planted -c x");
  }
}
