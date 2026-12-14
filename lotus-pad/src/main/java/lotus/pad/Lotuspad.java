package lotus.pad;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import lotus.agent.AtomicFile;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.opencode.OpenCode;
import lotus.agent.scope.ConsoleLogin;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Menu;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Report;
import lotus.core.Size;
import lotus.core.Startup;
import lotus.core.TextSpec;
import lotus.desktop.Desktop;
import lotus.desktop.WindowOptions;
import lotus.git.GitCli;
import lotus.git.GitPort;
import lotus.kit.Fonts;
import lotus.kit.Look;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.ScopeAgents;
import lotus.pad.agent.SessionFiles;
import lotus.pad.commands.Keymap;
import lotus.pad.look.Appearance;
import lotus.pad.look.ThemeChoice;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.LspClients;
import lotus.pad.lsp.SearchPath;
import lotus.process.Processes;
import lotus.process.Programs;
import lotus.render.SkiaText;

/**
 * Lotuspad, a Notepad++-style text editor: {@code java --enable-native-access=ALL-UNNAMED -cp ...
 * lotus.pad.Lotuspad [folder] [--dark] [--syntax theme] [--fresh]}. It opens {@code folder}
 * (default: the one open last time, unless that is the home folder; with neither, the {@link
 * Welcome welcome screen}, which opens nothing until a folder is chosen) in its folder panel;
 * {@code --syntax} colours code with a TextMate {@code .tmTheme} or a VS Code theme {@code .json}
 * (⌘⇧T does the same for the theme file open in the current tab). It brings back the folder's last
 * window (session tabs, open files with their carets and scroll, panes, panels) unless {@code
 * --fresh} is given or Settings turn that off.
 */
public final class Lotuspad {

  private Lotuspad() {}

  /** The editor on {@code root}, in {@code theme}, that never quits (for tests). */
  public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme) {
    return program(root, theme, () -> {});
  }

  /** The editor on {@code root}, in {@code theme}; {@code quit} ends the app. */
  public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme, Runnable quit) {
    return program(root, theme, Optional.empty(), quit);
  }

  /** The editor on {@code root}, in {@code theme}, code coloured by {@code syntax} if given. */
  public static Program<Pad.Model, Pad.Msg> program(
      Path root, Theme theme, Optional<SyntaxTheme> syntax, Runnable quit) {
    return program(root, theme, syntax, Pad.Env.quitting(quit), PadView.Chrome.PLAIN);
  }

  /** The editor with its effects in {@code env} and its title bar drawn as {@code chrome} says. */
  static Program<Pad.Model, Pad.Msg> program(
      Path root, Theme theme, Optional<SyntaxTheme> syntax, Pad.Env env, PadView.Chrome chrome) {
    return program(root, theme, syntax, env, chrome, Prefs.DEFAULT);
  }

  /** The editor starting with the user's {@code prefs}. */
  static Program<Pad.Model, Pad.Msg> program(
      Path root,
      Theme theme,
      Optional<SyntaxTheme> syntax,
      Pad.Env env,
      PadView.Chrome chrome,
      Prefs prefs) {
    return program(root, theme, syntax, env, chrome, prefs, UserKeys.NONE);
  }

  /** The harness at launch: the agent's model, effort and service as its settings say. */
  private static Harness.State start(AgentPort agent, Prefs prefs) {
    var h =
        Harness.State.initial(agent.ready(), agent.model(), prefs.defaultMode())
            .model(agent.model(), agent.settings().effort());
    return Harness.landed(
        h.layout(
            h.layout().chat(h.layout().chat().running(ModelMenu.Backend.of(agent.settings())))));
  }

  /**
   * The editor starting with the user's {@code prefs} and key map, bringing back the folder's last
   * window.
   */
  static Program<Pad.Model, Pad.Msg> program(
      Path root,
      Theme theme,
      Optional<SyntaxTheme> syntax,
      Pad.Env env,
      PadView.Chrome chrome,
      Prefs prefs,
      UserKeys keys) {
    return program(root, theme, syntax, env, chrome, prefs, keys, false);
  }

  /**
   * The editor starting with the user's {@code prefs} and key map. The folder's last window ({@link
   * Workspace}) is brought back unless {@code fresh} or the setting says not to; a fresh start is
   * written over it as it changes.
   */
  static Program<Pad.Model, Pad.Msg> program(
      Path root,
      Theme theme,
      Optional<SyntaxTheme> syntax,
      Pad.Env env,
      PadView.Chrome chrome,
      Prefs prefs,
      UserKeys keys,
      boolean fresh) {
    var dir = root.toAbsolutePath().normalize();
    var opened =
        opened(
            launching(Pad.initial(dir, syntax), env, prefs, keys, Optional.of(dir)),
            dir,
            env,
            fresh);
    return program(opened.state(), services(env, prefs).combine(opened.cmd()), theme, env, chrome);
  }

  /**
   * The editor with no folder open: the {@link Welcome welcome screen}, the projects kept in {@code
   * prefs} as its recent folders. Only what belongs to no folder starts (the agent's models and
   * limits, the look, the sessions' list); a folder chosen there opens as {@link #opened a launch
   * opens it}.
   */
  static Program<Pad.Model, Pad.Msg> welcome(
      Path home,
      Theme theme,
      Optional<SyntaxTheme> syntax,
      Pad.Env env,
      PadView.Chrome chrome,
      Prefs prefs,
      UserKeys keys) {
    var dir = home.toAbsolutePath().normalize();
    var start =
        launching(Pad.initial(dir, syntax), env, prefs, keys, Optional.empty()).welcome(true);
    return program(start, services(env, prefs), theme, env, chrome);
  }

  private static Program<Pad.Model, Pad.Msg> program(
      Pad.Model start, Cmd<Pad.Msg> begin, Theme theme, Pad.Env env, PadView.Chrome chrome) {
    return Program.of(
            start,
            begin,
            (m, ui) -> PadView.view(m, ui, theme, chrome),
            (m, msg) -> Workspace.follow(Panes.step(m, msg, env), env))
        .withFaults(Diagnostics.Faulted::new)
        .withJoins(Harness::join);
  }

  /**
   * The model at launch: the user's settings, keys and agent, and the projects kept in {@code
   * prefs} that still exist. The home folder is left out unless it is the folder {@code asked} for:
   * it is never a project by itself.
   */
  private static Pad.Model launching(
      Pad.Model initial, Pad.Env env, Prefs prefs, UserKeys keys, Optional<Path> asked) {
    var home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
    var kept = new ArrayList<Path>();
    for (var p : prefs.projects()) {
      if (Files.isDirectory(p)
          && (!p.equals(home)
              || asked.equals(
                  Optional.of(
                      p)))) { // a project deleted since: not shown, and dropped at the next save
        kept.add(p);
      }
    }
    return initial
        .prefs(prefs)
        .keys(keys)
        .harness(start(env.agent(), prefs))
        .projects(Projects.State.of(kept));
  }

  /**
   * What every launch starts, a folder open or not: the agent's models, bots and limits, the look,
   * the sessions kept.
   */
  private static Cmd<Pad.Msg> services(Pad.Env env, Prefs prefs) {
    var agent = env.agent();
    Cmd<Pad.Msg> models = Cmd.perform(agent::keptModels, Harness.ModelsKept::new);
    return models
        .combine(Crews.start(env))
        .combine(Harness.startLimits(env))
        .combine(Settings.loadTheme(prefs, env))
        .combine(Harness.listStored(env));
  }

  /**
   * {@code m} opened on the folder {@code dir} as a launch opens it: listed and indexed, followed
   * on disk, its git, projects, agent setup, language servers' events and unsaved files read, and
   * its last window brought back unless {@code fresh} or the setting says not to. Used at launch
   * and when the welcome screen opens a folder.
   */
  static Next<Pad.Model, Pad.Msg> opened(Pad.Model m, Path dir, Pad.Env env, boolean fresh) {
    var projects = m.projects();
    if (projects.owner(dir).isEmpty()) {
      projects = projects.with(dir);
    }
    var start = m.projects(projects);
    start = start.harness(Harness.landed(start.harness()));
    boolean restoring = !fresh && Workspace.restores(env, start.prefs());
    start = Workspace.starting(start, env, restoring);
    var status = Changes.started(start, env);
    start = status.state();
    var begin =
        env.watcher() == Pad.Watcher.NONE
            ? Pad.start(dir)
            : Pad.start(dir).combine(Pad.watch(env, dir));
    begin =
        begin
            .combine(Projects.readAll(projects, env))
            .combine(status.cmd())
            .combine(Customize.read(start, env))
            .combine(Customize.importAll(start, env));
    if (env.languages() != LanguagePort.NONE) {
      begin = begin.combine(Code.events(env));
    }
    if (env.backups() != HotExit.Backups.NONE) {
      begin = begin.combine(HotExit.restore(env, dir));
    }
    if (restoring) {
      begin = begin.combine(Workspace.restore(env, dir));
    } else {
      begin = begin.combine(Terminals.startOpen(start, env));
    }
    return Next.of(start, begin);
  }

  /**
   * The folder a launch opens: the one {@code given} on the command line, whatever it is, else the
   * one open {@code last} time unless it is the home folder, else none: the welcome screen. Never a
   * question at launch.
   */
  static Optional<Path> launchFolder(Optional<Path> given, Optional<Path> last, Path home) {
    var h = home.toAbsolutePath().normalize();
    return given.or(() -> last.filter(p -> !p.toAbsolutePath().normalize().equals(h)));
  }

  public static void main(String[] args) {
    System.err.println(
        "lotus-pad is deprecated (ADR 0144): Lotuspad is now built from lotus-studio,"
            + " java -jar lotus-studio/target/quarkus-app/quarkus-run.jar [folder]");
    LogFile.attachIfPackaged();
    Startup.mark("main");
    Report.catchUncaught();
    Report.line(
        "Lotuspad starts: Java "
            + Runtime.version()
            + ", "
            + System.getProperty("os.name")
            + " "
            + System.getProperty("os.version")
            + ", "
            + (Runtime.getRuntime().maxMemory() >> 20)
            + " MB heap");
    var flags = List.of(args);
    int at = flags.indexOf("--syntax");
    Optional<SyntaxTheme> syntax = Optional.empty();
    if (at >= 0) {
      if (at + 1 >= flags.size()) {
        System.err.println("lotuspad: --syntax needs a .tmTheme or .json theme file");
        System.exit(2);
      }
      try {
        var file = Path.of(flags.get(at + 1));
        var parsed =
            SyntaxTheme.parse(Files.readString(file), Pad.baseName(file.getFileName().toString()));
        syntax =
            parsed.fold(
                Optional::of,
                err -> {
                  System.err.println("lotuspad: " + flags.get(at + 1) + ": " + err);
                  return Optional.empty();
                });
      } catch (IOException e) {
        System.err.println("lotuspad: cannot read " + flags.get(at + 1) + ": " + e.getMessage());
      }
    }
    var themeFile = at >= 0 && at + 1 < flags.size() ? flags.get(at + 1) : null;
    var home = Path.of(System.getProperty("user.home"));
    var folder =
        launchFolder(
            flags.stream()
                .filter(a -> !a.startsWith("--") && !a.equals(themeFile))
                .findFirst()
                .map(Path::of),
            lastFolder(),
            home);
    if (folder.isPresent() && !Files.isDirectory(folder.get())) {
      System.err.println("lotuspad: " + folder.get() + " is not a folder");
      System.exit(2);
    }
    folder.ifPresent(f -> remember(f.toAbsolutePath().normalize()));
    boolean fresh = flags.contains("--fresh");
    // the system's appearance, unless told: --dark or --light, else the desktop's own setting
    boolean dark =
        flags.contains("--dark")
            || !flags.contains("--light") && Appearance.dark(Platform.current());
    var theme = dark ? Theme.dark() : Theme.light();
    if (flags.contains("--auvyx-fonts")) {
      theme = theme.withFonts(Fonts.auvyx());
    }
    boolean mac = Platform.current() == Platform.MAC;
    var fonts = warmText(theme.fonts());
    var prefs = loadPrefs();
    var launch =
        prefs.look(theme, launchImport(prefs)).theme(); // what the window is first drawn in
    var keys = loadKeys();
    Startup.mark("preferences read");
    // where servers, git, ant, codex and claude are, as a terminal finds them; a shell whose setup
    // hangs makes
    // the window wait three seconds at most, then the PATH the last launch kept is used
    var path =
        SearchPath.startup(
            Path.of(System.getProperty("user.home"), ".lotuspad", "search-path"),
            SearchPath::printedByLoginShell,
            Duration.ofSeconds(3));
    Startup.mark("search path");
    var languages = new LspClients(path);
    Runtime.getRuntime().addShutdownHook(new Thread(languages::close, "lotuspad-lsp-shutdown"));
    Pad.Watcher watcher;
    try {
      watcher = new FolderWatcher();
    } catch (IOException e) {
      System.err.println("lotuspad: cannot follow changes on disk: " + e.getMessage());
      watcher = Pad.Watcher.NONE;
    }
    var agents =
        new ScopeAgents(
                GitAiSettings.agent(prefs),
                () -> {
                  var dirs = SearchPath.refreshed(path);
                  return ConsoleLogin.find(dirs).map(ConsoleLogin::new);
                },
                () -> {
                  var dirs = SearchPath.refreshed(path);
                  return Codex.find(dirs).map(c -> new Codex(c, dirs));
                },
                () -> {
                  var dirs = SearchPath.refreshed(path);
                  return ClaudeCode.find(dirs).map(c -> new ClaudeCode(c, dirs));
                })
            .openCode(() -> {
              var dirs = SearchPath.refreshed(path);
              return OpenCode.find(dirs).map(o -> new OpenCode(o, dirs));
            })
            .serveCrew();
    agents.languages(languages); // the agent hears the servers' problems after its edits
    var sessions = SessionFiles.home();
    agents.transcripts(sessions::where);
    agents.mcpEnvironment(Map.of("PATH", SearchPath.join(path))); // MCP servers find npx and uvx
    agents
        .setupStore()
        .ifPresent(store ->
            Thread.ofVirtual()
                .name("lotuspad-sweep")
                .start(() -> store.sweep(Duration.ofMinutes(1), Instant.now())));
    var processes = Processes.local();
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  agents.close();
                  processes.close();
                },
                "lotuspad-processes-shutdown"));
    var env =
        new Pad.Env(
            Desktop::quit,
            Lotuspad::chooseFolder,
            Lotuspad::remember,
            agents,
            Lotuspad::savePrefs,
            watcher,
            new DesktopShell(Platform.current()),
            Lotuspad::chooseFiles,
            languages,
            sessions,
            git(path),
            processes,
            HotExit.FileBackups.home(),
            new Consoles(processes, Consoles.FRAME),
            HotExit.FileBackups.workspaces(),
            Extensions.Folder.home(),
            Gallery.OpenVsx.standard());
    Startup.mark("services made");
    var options =
        WindowOptions.of("Lotuspad", Size.of(1200, 800))
            .colors(launch.background(), launch.foreground(), launch.ring())
            // on Linux the window manager's bar stays above Lotuspad's own (Chrome.PLAIN), as made
            .titlebar(
                Platform.current() == Platform.LINUX
                    ? WindowOptions.Titlebar.SYSTEM
                    : WindowOptions.Titlebar.DRAWN)
            .menus(PadCommands.REGISTRY.menus(PadCommands.MENU_BAR, keys.merged()));
    try (var text = fonts.join()) {
      Startup.mark("fonts open");
      // a drawn bar on macOS (the window buttons over it) and on Windows (the caption buttons in
      // it);
      // on Linux the window manager's bar stays above Lotuspad's own
      var chrome =
          switch (Platform.current()) {
            case MAC -> PadView.Chrome.MAC;
            case WINDOWS -> PadView.Chrome.WINDOWS;
            case LINUX -> PadView.Chrome.PLAIN;
          };
      Desktop.run(
          folder.isPresent()
              ? program(folder.get(), theme, syntax, env, chrome, prefs, keys, fresh)
              : welcome(home, theme, syntax, env, chrome, prefs, keys),
          options,
          text,
          new Pad.Quit());
    }
  }

  /**
   * Git as found in {@code dirs}, the login shell's {@code PATH} and the usual places, since an app
   * started from the Finder has a short one: the same search the language servers, {@code ant} and
   * {@code codex} get. Without a git that runs (none installed, older than 2.36, or the macOS stub
   * that opens the install dialog when run), {@link lotus.git.GitPort#NONE}: Lotuspad then shows
   * nothing of git. Asked once, at launch.
   */
  static GitPort git(List<Path> dirs) {
    var cli = Programs.find(dirs, "git").map(GitCli::at).orElseGet(GitCli::onPath);
    return cli.available() ? cli : GitPort.NONE;
  }

  /** The menu bar: each item presses the shortcut the editor already binds. */
  static final List<Menu> MENUS =
      PadCommands.REGISTRY.menus(PadCommands.MENU_BAR, PadCommands.KEYS);

  /**
   * The imported theme the settings name, read now so the window opens in its colours; empty if
   * none or unreadable.
   */
  private static Optional<Look> launchImport(Prefs prefs) {
    try {
      return switch (prefs.theme()) {
        case ThemeChoice.Imported(var file) -> Optional.of(Themes.read(file));
        case ThemeChoice.Installed(var id, var label) ->
            Optional.of(Extensions.Folder.home().theme(id, label));
        case ThemeChoice.Auto a -> Optional.empty();
        case ThemeChoice.Bundled b -> Optional.empty();
      };
    } catch (IOException e) {
      System.err.println("lotuspad: " + prefs.theme().print() + ": " + e.getMessage());
      return Optional.empty();
    }
  }

  /**
   * The text system for {@code fonts}, opened on another thread while the launch reads its settings
   * and starts its services: finding the faces and shaping the first words is most of the first
   * layout's time.
   */
  private static CompletableFuture<SkiaText> warmText(Fonts fonts) {
    var ready = new CompletableFuture<SkiaText>();
    Thread.ofPlatform()
        .daemon()
        .name("lotuspad-fonts")
        .start(() -> {
          try {
            var text = SkiaText.of(fonts.sans());
            for (var family : List.of(fonts.sans(), fonts.mono())) {
              for (var weight : List.of(FontWeight.REGULAR, FontWeight.SEMI_BOLD)) {
                text.measure(
                    "Lotuspad 0123456789", new TextSpec(13, weight, 0, 0, 0, family, false), 200);
              }
            }
            ready.complete(text);
          } catch (RuntimeException | Error e) {
            ready.completeExceptionally(e);
          }
        });
    return ready;
  }

  /**
   * The user's key map, read once at launch; a file that does not read leaves the defaults alone.
   */
  private static UserKeys loadKeys() {
    var file = UserKeys.home();
    try {
      var text = Files.isRegularFile(file) ? Files.readString(file) : "";
      var keys = UserKeys.read(Optional.of(file), text, Platform.current());
      keys.problems().forEach(p -> System.err.println("lotuspad: " + file + ": " + p));
      return keys;
    } catch (IOException e) {
      System.err.println("lotuspad: cannot read " + file + ": " + e.getMessage());
      return new UserKeys(Optional.of(file), Keymap.empty(), List.of(e.getMessage()));
    }
  }

  /** Where the settings are kept. */
  private static Path prefsFile() {
    return Path.of(System.getProperty("user.home"), ".lotuspad", "settings.properties");
  }

  /** The settings as kept, with the user's {@code settings.json} over them when there is one. */
  static Prefs loadPrefs() {
    Prefs prefs;
    try {
      prefs = Prefs.parse(Files.readString(prefsFile()));
    } catch (IOException e) {
      prefs = Prefs.DEFAULT;
    }
    var json = SettingsFile.user(Path.of(System.getProperty("user.home")));
    try {
      return Files.exists(json)
          ? SettingsFile.apply(prefs, SettingsFile.read(Files.readString(json)))
          : prefs;
    } catch (IOException e) {
      return prefs;
    }
  }

  /**
   * Keeps {@code prefs}, and writes the user's {@code settings.json} unless it already says what
   * they say (so a file the user saved keeps its comments and layout).
   */
  private static void savePrefs(Prefs prefs) {
    try {
      AtomicFile.privateFolders(prefsFile().getParent());
      AtomicFile.writeString(prefsFile(), prefs.print());
      var json = SettingsFile.user(Path.of(System.getProperty("user.home")));
      var text = SettingsFile.print(prefs);
      if (!Files.exists(json)
          || !SettingsFile.read(Files.readString(json))
              .values()
              .equals(SettingsFile.read(text).values())) {
        AtomicFile.writeString(json, text);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Where the folder open last time is written. */
  private static Path stateFile() {
    return Path.of(System.getProperty("user.home"), ".lotuspad", "last-folder");
  }

  private static Optional<Path> lastFolder() {
    try {
      var saved = Path.of(Files.readString(stateFile()).strip());
      return Files.isDirectory(saved) ? Optional.of(saved) : Optional.empty();
    } catch (IOException | RuntimeException e) {
      return Optional.empty();
    }
  }

  private static void remember(Path folder) {
    try {
      AtomicFile.privateFolders(stateFile().getParent());
      AtomicFile.writeString(stateFile(), folder.toString());
    } catch (IOException e) {
      System.err.println("lotuspad: could not remember " + folder + ": " + e.getMessage());
    }
  }

  /**
   * The system's folder dialog: AppleScript's {@code choose folder} on macOS, zenity on Linux
   * desktops, and PowerShell asking Windows' own picker; empty where the platform has none. Pure.
   */
  static List<String> folderDialog(Platform platform) {
    return switch (platform) {
      case MAC ->
          List.of(
              "osascript",
              "-e",
              "POSIX path of (choose folder with prompt \"Open a folder in Lotuspad\")");
      case LINUX ->
          List.of("zenity", "--file-selection", "--directory", "--title=Open a folder in Lotuspad");
      case WINDOWS ->
          powershell(
              """
              Add-Type -AssemblyName System.Windows.Forms
              $dialog = New-Object System.Windows.Forms.FolderBrowserDialog
              $dialog.Description = 'Open a folder in Lotuspad'
              $dialog.ShowNewFolderButton = $true
              if ($dialog.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { $dialog.SelectedPath }
              else { exit 1 }
              """);
    };
  }

  /** The system's dialog for choosing files; empty where the platform has none. Pure. */
  static List<String> fileDialog(Platform platform) {
    return switch (platform) {
      case MAC ->
          List.of(
              "osascript",
              "-e",
              "set fs to choose file with prompt \"Add files for the agent\" with multiple"
                  + " selections allowed",
              "-e",
              "set out to \"\"",
              "-e",
              "repeat with f in fs",
              "-e",
              "set out to out & POSIX path of f & linefeed",
              "-e",
              "end repeat",
              "-e",
              "return out");
      case LINUX ->
          List.of(
              "zenity",
              "--file-selection",
              "--multiple",
              "--separator=\n",
              "--title=Add files for the agent");
      case WINDOWS ->
          powershell(
              """
              Add-Type -AssemblyName System.Windows.Forms
              $dialog = New-Object System.Windows.Forms.OpenFileDialog
              $dialog.Title = 'Add files for the agent'
              $dialog.Multiselect = $true
              $dialog.CheckFileExists = $true
              $dialog.Filter = 'All files (*.*)|*.*'
              if ($dialog.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { $dialog.FileNames }
              else { exit 1 }
              """);
    };
  }

  /**
   * The word a Windows script prints before why it failed, so failure is not taken for a
   * cancellation.
   */
  private static final String POWERSHELL_FAILED = "LOTUSPAD-ERROR ";

  /**
   * {@code script} run by Windows PowerShell on a single-threaded apartment, which WinForms needs,
   * its console hidden and its text written as UTF-8, so a path outside ASCII comes back whole. It
   * reports its own failure on standard output, since PowerShell writes progress records on
   * standard error even on a plain cancellation. Pure.
   */
  private static List<String> powershell(String script) {
    var wrapped =
        """
        $ProgressPreference = 'SilentlyContinue'
        $ErrorActionPreference = 'Stop'
        [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
        try {
        """
            + script
            + """
            } catch {
                Write-Output ('LOTUSPAD-ERROR ' + $_.Exception.Message)
                exit 2
            }
            """;
    return List.of(
        "powershell", "-NoProfile", "-STA", "-WindowStyle", "Hidden", "-Command", wrapped);
  }

  /**
   * The system's folder dialog; empty when the user cancels or the platform has none. Windows'
   * answer arrives in UTF-8 from {@link #powershell}.
   */
  private static Optional<Path> chooseFolder() throws IOException, InterruptedException {
    var platform = Platform.current();
    return ask(platform, folderDialog(platform)).map(Path::of);
  }

  /**
   * The system's dialog for choosing files; empty when the user cancels or the platform has none.
   */
  private static List<Path> chooseFiles() throws IOException, InterruptedException {
    var platform = Platform.current();
    return ask(platform, fileDialog(platform))
        .map(out -> out.lines().map(String::strip).filter(l -> !l.isEmpty()).map(Path::of).toList())
        .orElse(List.of());
  }

  /**
   * What {@code command}, a dialog for {@code platform}, printed on its standard output, one answer
   * per line; empty when the user cancelled it or the platform has none. A Windows script that
   * failed wrote {@link #POWERSHELL_FAILED} first and why, which becomes the exception's message;
   * {@code osascript} writes its own cancellations to standard error, so a non-zero exit without
   * that marker is a cancellation there too.
   */
  private static Optional<String> ask(Platform platform, List<String> command)
      throws IOException, InterruptedException {
    if (command.isEmpty()) {
      return Optional.empty();
    }
    var process =
        new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    var out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    if (process.waitFor() != 0) {
      var said = out.lines().filter(line -> line.startsWith(POWERSHELL_FAILED)).findFirst();
      if (platform == Platform.WINDOWS && said.isPresent()) {
        throw new IOException(said.get().substring(POWERSHELL_FAILED.length()).strip());
      }
      return Optional.empty();
    }
    return out.isEmpty() ? Optional.empty() : Optional.of(out);
  }
}
