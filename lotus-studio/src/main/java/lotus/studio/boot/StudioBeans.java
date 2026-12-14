package lotus.studio.boot;

import io.quarkus.arc.All;
import io.quarkus.runtime.annotations.CommandLineArguments;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Size;
import lotus.desktop.WindowOptions;
import lotus.studio.application.Dispatcher;
import lotus.studio.application.Handler;
import lotus.studio.application.Performer;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.application.theme.ReadTheme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.agent.Working;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.pickers.Pickers;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.domain.workspace.WorkspaceMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.agent.AgentPort;
import lotus.studio.infrastructure.agent.Backends;
import lotus.studio.infrastructure.agent.KeyFile;
import lotus.studio.infrastructure.agent.SessionStore;
import lotus.studio.infrastructure.bots.CrewDesk;
import lotus.studio.infrastructure.lsp.LanguagePort;
import lotus.studio.infrastructure.lsp.LspClients;
import lotus.studio.infrastructure.lsp.SearchPath;
import lotus.studio.infrastructure.pickers.ProjectsFile;
import lotus.studio.infrastructure.settings.SettingsFile;
import lotus.studio.ui.StudioView;

/**
 * What the container cannot find by itself, made from {@link StudioConfig}: the folder, the {@link
 * Dispatcher} of every {@link Handler}, {@link Reaction} and {@link Performer} bean it found, the
 * program and its window. A new feature adds beans; nothing here changes.
 *
 * <p>Engine (OOP shell): producers, called by the container.
 */
@Singleton
final class StudioBeans {

  @Produces
  @Singleton
  StudioHome home(StudioConfig config) {
    return new StudioHome(config.home());
  }

  /** The clock the sessions are kept by and the sidebar's ages count from. A test gives its own. */
  @Produces
  @Singleton
  InstantSource clock() {
    return InstantSource.system();
  }

  /**
   * The language servers: those found on the login shell's search path (waiting three seconds at
   * most for the shell, then the path kept last time), set up by {@code servers.json} in the
   * studio's folder and in each project. A test gives its own port instead.
   */
  @Produces
  @Singleton
  LanguagePort languages(StudioHome home) {
    var path =
        SearchPath.startup(
            home.root().resolve("search-path"),
            SearchPath::printedByLoginShell,
            Duration.ofSeconds(3));
    return new LspClients(path, Path.of(System.getProperty("user.home")), home.root());
  }

  /**
   * The coding agent: AgentScope for a key's services, or Claude Code, Codex or OpenCode on this
   * machine, the provider, model and how the agent works read off the settings file at each run,
   * the keys off {@code agent.properties}, every provider given the crew's tools (ADR 0076). A test
   * gives its own {@code AgentPort}, which this producer then leaves alone.
   */
  @Produces
  @Singleton
  AgentPort agent(StudioHome home, SettingsFile settings, SessionStore sessions, CrewDesk crew) {
    var made =
        new Backends(
            new KeyFile(home.root()),
            () -> Model.of(settings.load()),
            () -> Working.of(settings.load()).options(),
            SearchPath.immediate(),
            home.root(),
            sessions::transcript);
    made.crew(crew);
    return made;
  }

  /** Stops the agent when the container closes, and the language servers. */
  void close(@Disposes AgentPort port) throws Exception {
    if (port instanceof AutoCloseable c) {
      c.close();
    }
  }

  /** Stops the servers when the container closes. */
  void close(@Disposes LanguagePort port) throws Exception {
    if (port instanceof AutoCloseable c) {
      c.close();
    }
  }

  @Produces
  @Singleton
  Dispatcher dispatcher(
      @All List<Handler<?>> handlers,
      @All List<Reaction> reactions,
      @All List<Performer<?>> performers) {
    return Dispatcher.of(handlers, reactions, performers);
  }

  /**
   * A program from the settings on disk now; a new one each time it is asked for. The folder open
   * last is opened again by sending {@link FilesMessage.Open} through the dispatcher before the
   * first frame, which brings back what was kept for it; with no folder, what was kept for none. A
   * folder named on the command line ({@link Launch}) is opened in its place, a file named there
   * opens its folder and then itself.
   */
  @Produces
  @Dependent
  Program<Studio, Message> program(
      StudioConfig config,
      Dispatcher dispatcher,
      SettingsFile settings,
      ProjectsFile projects,
      AgentPort agent,
      @CommandLineArguments String[] args) {
    var launch = Launch.parse(args, Path.of("").toAbsolutePath());
    var file = launch.target().filter(Files::isRegularFile);
    var named = launch.target().filter(Files::isDirectory).or(() -> file.map(Path::getParent));
    var loaded =
        Studio.initial(settings.load(), launch.dark().orElse(config.dark()), Platform.current());
    var model = Model.of(loaded.settings());
    loaded = loaded.agent(loaded.agent().model(model.model(), model.effort()).ready(agent.ready()));
    var home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
    var initial = loaded.pickers(Pickers.of(home, projects.load(loaded.settings().folder())));
    var start =
        Next.<Studio, Message>of(
            initial, theme(initial).combine(Requests.send(new BotsMessage.Load())));
    for (var folder : named.or(() -> initial.settings().folder()).stream().toList()) {
      var opened = dispatcher.update(start.state(), new FilesMessage.Open(folder));
      start = Next.of(opened.state(), start.cmd().combine(opened.cmd()));
    }
    for (var f : file.stream().toList()) {
      start =
          Next.of(start.state(), start.cmd().combine(Requests.send(new FilesMessage.Select(f))));
    }
    if (named.isEmpty() && initial.settings().folder().isEmpty()) {
      start =
          Next.of(
              start.state(),
              start.cmd().combine(Requests.send(new WorkspaceMessage.Load(Optional.empty()))));
    }
    return Program.of(
        start.state(), dispatcher.bind(start.cmd()), StudioView::view, dispatcher::run);
  }

  /**
   * The window's title, size and colours; on macOS and Linux the view draws the title bar — the
   * window buttons over its left end on macOS, the caption buttons in it on Linux, where the window
   * manager's decorations are gone.
   */
  @Produces
  @Dependent
  WindowOptions window(StudioConfig config, Program<Studio, Message> program) {
    var w = config.window();
    var theme = program.init().look().theme();
    var options =
        WindowOptions.of(w.title(), Size.of(w.width(), w.height()))
            .appId(w.appId())
            .colors(theme.background(), theme.foreground(), theme.ring());
    return Platform.current() != Platform.WINDOWS
        ? options.titlebar(WindowOptions.Titlebar.DRAWN)
        : options;
  }

  private static Cmd<Message> theme(Studio start) {
    return start.settings().theme() instanceof ThemeChoice.Imported(var file)
        ? Requests.ask(new ReadTheme(file), r -> new ThemeMessage.Read(start.settings().theme(), r))
        : Cmd.none();
  }
}
