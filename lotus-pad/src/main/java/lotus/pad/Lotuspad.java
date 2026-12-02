package lotus.pad;

import lotus.agent.scope.ConsoleLogin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.api.Program;
import lotus.core.Size;
import lotus.desktop.Desktop;
import lotus.desktop.WindowOptions;
import lotus.kit.Fonts;
import lotus.kit.Theme;
import lotus.render.SkiaText;

/**
 * Lotuspad, a Notepad++-style text editor:
 * {@code java --enable-native-access=ALL-UNNAMED -cp ... lotus.pad.Lotuspad [folder] [--dark] [--syntax theme]}.
 * It opens {@code folder} (default: the current directory) in its folder panel; {@code --syntax} colours code
 * with a TextMate {@code .tmTheme} or a VS Code theme {@code .json} (⌘⇧T does the same for the theme file
 * open in the current tab).
 */
public final class Lotuspad {

    private Lotuspad() {
    }

    /** The editor on {@code root}, in {@code theme}, that never quits (for tests). */
    public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme) {
        return program(root, theme, () -> { });
    }

    /** The editor on {@code root}, in {@code theme}; {@code quit} ends the app. */
    public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme, Runnable quit) {
        return program(root, theme, java.util.Optional.empty(), quit);
    }

    /** The editor on {@code root}, in {@code theme}, code coloured by {@code syntax} if given. */
    public static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme,
                                                      java.util.Optional<lotus.kit.SyntaxTheme> syntax, Runnable quit) {
        return program(root, theme, syntax, Pad.Env.quitting(quit), PadView.Chrome.PLAIN);
    }

    /** The editor with its effects in {@code env} and its title bar drawn as {@code chrome} says. */
    static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme, java.util.Optional<lotus.kit.SyntaxTheme> syntax,
                                               Pad.Env env, PadView.Chrome chrome) {
        return program(root, theme, syntax, env, chrome, Prefs.DEFAULT);
    }

    /** The editor starting with the user's {@code prefs}. */
    static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme, java.util.Optional<lotus.kit.SyntaxTheme> syntax,
                                               Pad.Env env, PadView.Chrome chrome, Prefs prefs) {
        var dir = root.toAbsolutePath().normalize();
        var start = Pad.initial(dir, syntax).prefs(prefs)
                .harness(Harness.State.initial(env.agent().ready(), env.agent().model(), prefs.defaultMode())
                        .model(env.agent().model(), env.agent().settings().effort()));
        var kept = new java.util.ArrayList<Path>();
        for (var p : prefs.projects()) {
            if (Files.isDirectory(p)) { // a project deleted since: not shown, and dropped at the next save
                kept.add(p);
            }
        }
        var projects = Projects.State.of(kept);
        if (projects.owner(dir).isEmpty()) {
            projects = projects.with(dir);
        }
        start = start.projects(projects);
        var begin = env.watcher() == Pad.Watcher.NONE ? Pad.start(dir) : Pad.start(dir).combine(Pad.watch(env, dir));
        begin = begin.combine(Projects.readAll(projects, env)).combine(Harness.listStored(env));
        if (env.languages() != LanguagePort.NONE) {
            begin = begin.combine(Code.events(env));
        }
        return Program.of(start, begin, (m, ui) -> PadView.view(m, ui, theme, chrome),
                (m, msg) -> Pad.update(m, msg, env));
    }

    public static void main(String[] args) {
        var flags = List.of(args);
        int at = flags.indexOf("--syntax");
        java.util.Optional<lotus.kit.SyntaxTheme> syntax = java.util.Optional.empty();
        if (at >= 0) {
            if (at + 1 >= flags.size()) {
                System.err.println("lotuspad: --syntax needs a .tmTheme or .json theme file");
                System.exit(2);
            }
            try {
                var file = Path.of(flags.get(at + 1));
                var parsed = lotus.kit.SyntaxTheme.parse(Files.readString(file), Pad.baseName(file.getFileName().toString()));
                syntax = parsed.fold(java.util.Optional::of, err -> {
                    System.err.println("lotuspad: " + flags.get(at + 1) + ": " + err);
                    return java.util.Optional.empty();
                });
            } catch (java.io.IOException e) {
                System.err.println("lotuspad: cannot read " + flags.get(at + 1) + ": " + e.getMessage());
            }
        }
        var themeFile = at >= 0 && at + 1 < flags.size() ? flags.get(at + 1) : null;
        // the folder given, else the one open last time, else the home folder: never a question at launch
        var folder = flags.stream().filter(a -> !a.startsWith("--") && !a.equals(themeFile)).findFirst().map(Path::of)
                .or(Lotuspad::lastFolder).orElse(Path.of(System.getProperty("user.home")));
        if (!Files.isDirectory(folder)) {
            System.err.println("lotuspad: " + folder + " is not a folder");
            System.exit(2);
        }
        remember(folder.toAbsolutePath().normalize());
        var theme = flags.contains("--dark") ? Theme.dark() : Theme.light();
        if (flags.contains("--auvyx-fonts")) {
            theme = theme.withFonts(Fonts.auvyx());
        }
        boolean mac = lotus.api.Platform.current() == lotus.api.Platform.MAC;
        var prefs = loadPrefs();
        var languages = LspClients.ofLoginShell();
        Runtime.getRuntime().addShutdownHook(new Thread(languages::close, "lotuspad-lsp-shutdown"));
        Pad.Watcher watcher;
        try {
            watcher = new FolderWatcher();
        } catch (java.io.IOException e) {
            System.err.println("lotuspad: cannot follow changes on disk: " + e.getMessage());
            watcher = Pad.Watcher.NONE;
        }
        var path = LspClients.searchPath(); // where ant and codex are, as the login shell sees it
        var env = new Pad.Env(Desktop::quit, Lotuspad::chooseFolder, Lotuspad::remember, new ScopeAgents(prefs.agent(), ConsoleLogin.find(path).map(ConsoleLogin::new),
                lotus.agent.codex.Codex.find(path).map(lotus.agent.codex.Codex::new)),
                Lotuspad::savePrefs, watcher, new DesktopShell(lotus.api.Platform.current()), Lotuspad::chooseFiles,
                languages, SessionFiles.home());
        var options = WindowOptions.of("Lotuspad", Size.of(1200, 800))
                .colors(theme.background(), theme.foreground(), theme.ring())
                .titlebar(WindowOptions.Titlebar.DRAWN).menus(MENUS);
        try (var text = SkiaText.of(theme.fonts().sans())) {
            Desktop.run(program(folder, theme, syntax, env, mac ? PadView.Chrome.MAC : PadView.Chrome.PLAIN, prefs), options,
                    text, new Pad.Quit());
        }
    }

    /** The menu bar: each item presses the shortcut the editor already binds. */
    static final List<lotus.api.Menu> MENUS = List.of(
            lotus.api.Menu.of("Agent", lotus.api.Menu.item("New Session", "mod-n"), lotus.api.Menu.item("Stop", "mod-period"),
                    lotus.api.Menu.separator(), lotus.api.Menu.item("Show Agent", "mod-shift-a"),
                    lotus.api.Menu.item("Show Editor", "mod-shift-e")),
            lotus.api.Menu.of("File", lotus.api.Menu.item("New (Session or File)", "mod-n"),
                    lotus.api.Menu.item("Open Folder…", "mod-o"), lotus.api.Menu.item("Go to File…", "mod-p"),
                    lotus.api.Menu.separator(), lotus.api.Menu.item("Save", "mod-s"),
                    lotus.api.Menu.item("Save As…", "mod-shift-s"), lotus.api.Menu.separator(),
                    lotus.api.Menu.item("Close Tab", "mod-w")),
            lotus.api.Menu.edit(),
            lotus.api.Menu.of("Find", lotus.api.Menu.item("Find and Replace…", "mod-f"),
                    lotus.api.Menu.item("Find Next", "mod-g"), lotus.api.Menu.item("Find Previous", "mod-shift-g"),
                    lotus.api.Menu.separator(), lotus.api.Menu.item("Match Case", "mod-alt-c"),
                    lotus.api.Menu.item("Whole Word", "mod-alt-w"), lotus.api.Menu.item("Regular Expression", "mod-alt-r"),
                    lotus.api.Menu.item("In Selection", "mod-alt-l")),
            lotus.api.Menu.of("View", lotus.api.Menu.item("Folder Panel", "mod-b"), lotus.api.Menu.separator(),
                    lotus.api.Menu.item("Next Tab", "ctrl-tab"), lotus.api.Menu.item("Previous Tab", "ctrl-shift-tab"),
                    lotus.api.Menu.separator(), lotus.api.Menu.item("Use Tab's Theme for Syntax Colours", "mod-shift-t")));

    /** Where the settings are kept. */
    private static Path prefsFile() {
        return Path.of(System.getProperty("user.home"), ".lotuspad", "settings.properties");
    }

    private static Prefs loadPrefs() {
        try {
            return Prefs.parse(Files.readString(prefsFile()));
        } catch (java.io.IOException e) {
            return Prefs.DEFAULT;
        }
    }

    private static void savePrefs(Prefs prefs) {
        try {
            Files.createDirectories(prefsFile().getParent());
            Files.writeString(prefsFile(), prefs.print());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Where the folder open last time is written. */
    private static Path stateFile() {
        return Path.of(System.getProperty("user.home"), ".lotuspad", "last-folder");
    }

    private static java.util.Optional<Path> lastFolder() {
        try {
            var saved = Path.of(Files.readString(stateFile()).strip());
            return Files.isDirectory(saved) ? java.util.Optional.of(saved) : java.util.Optional.empty();
        } catch (java.io.IOException | RuntimeException e) {
            return java.util.Optional.empty();
        }
    }

    private static void remember(Path folder) {
        try {
            Files.createDirectories(stateFile().getParent());
            Files.writeString(stateFile(), folder.toString());
        } catch (java.io.IOException e) {
            System.err.println("lotuspad: could not remember " + folder + ": " + e.getMessage());
        }
    }

    /**
     * The system's folder dialog: AppleScript's {@code choose folder} on macOS, zenity on Linux desktops;
     * empty when the user cancels or there is none.
     */
    private static java.util.Optional<Path> chooseFolder() throws java.io.IOException, InterruptedException {
        List<String> command = switch (lotus.api.Platform.current()) {
            case MAC -> List.of("osascript", "-e", "POSIX path of (choose folder with prompt \"Open a folder in Lotuspad\")");
            case LINUX -> List.of("zenity", "--file-selection", "--directory", "--title=Open a folder in Lotuspad");
            default -> List.of();
        };
        if (command.isEmpty()) {
            return java.util.Optional.empty();
        }
        var process = new ProcessBuilder(command).redirectErrorStream(false).start();
        var out = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip();
        return process.waitFor() == 0 && !out.isEmpty() ? java.util.Optional.of(Path.of(out)) : java.util.Optional.empty();
    }

    /** The system's dialog for choosing files; empty when the user cancels or there is none. */
    private static List<Path> chooseFiles() throws java.io.IOException, InterruptedException {
        List<String> command = switch (lotus.api.Platform.current()) {
            case MAC -> List.of("osascript", "-e", "set fs to choose file with prompt \"Add files for the agent\" with multiple"
                    + " selections allowed", "-e", "set out to \"\"", "-e", "repeat with f in fs", "-e",
                    "set out to out & POSIX path of f & linefeed", "-e", "end repeat", "-e", "return out");
            case LINUX -> List.of("zenity", "--file-selection", "--multiple", "--separator=\n",
                    "--title=Add files for the agent");
            default -> List.of();
        };
        if (command.isEmpty()) {
            return List.of();
        }
        var process = new ProcessBuilder(command).start();
        var out = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            return List.of();
        }
        return out.lines().map(String::strip).filter(l -> !l.isEmpty()).map(Path::of).toList();
    }
}
