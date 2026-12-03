package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.util.Set;
import lotus.core.Interaction;
import lotus.kit.Theme;
import lotus.render.SkiaText;

/**
 * What a big folder and many tabs cost, measured. Not a test: {@code mvn verify} never runs it. Needs a folder made
 * by the script in the task notes (a repository with a few thousand source files, a flat folder of 5,000 files and
 * an ignored {@code node_modules} of 50,000), given as {@code -Dbig=/tmp/stab-big}.
 *
 * <pre>
 * java --enable-native-access=ALL-UNNAMED -Dbig=/tmp/stab-big -cp "lotus-pad/target/test-classes:lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.BlockBench [walk] [git] [watch] [frames] [tabs]
 * </pre>
 */
final class BlockBench {

    private BlockBench() {
    }

    public static void main(String[] args) throws Exception {
        var which = args.length == 0 ? List.of("walk", "git", "watch", "frames", "tabs") : List.of(args);
        var big = Path.of(System.getProperty("big", "/tmp/stab-big"));
        var theme = Theme.light();
        if (which.contains("walk")) {
            walk(big);
        }
        if (which.contains("startup")) {
            for (int i = 0; i < 3; i++) {
                long t = System.nanoTime();
                var path = lotus.pad.SearchPath.ofLoginShell();
                long shell = ms(t);
                t = System.nanoTime();
                var git = Lotuspad.git(path);
                long g = ms(t);
                t = System.nanoTime();
                var login = lotus.agent.scope.ConsoleLogin.find(path);
                long c = ms(t);
                System.out.printf(Locale.ROOT, "startup (before the window): login shell PATH %d ms (%d dirs), git found and run %d ms, ant %d ms%n",
                        shell, path.size(), g, c);
            }
        }
        if (which.contains("launch")) {
            launch(big);
        }
        if (which.contains("quick")) {
            quick(big);
        }
        if (which.contains("term")) {
            term();
        }
        if (which.contains("lang")) {
            lang(big);
        }
        if (which.contains("git")) {
            git(big);
        }
        if (which.contains("watch")) {
            watch(big);
        }
        try (var skia = SkiaText.of(theme.fonts().sans())) {
            if (which.contains("frames")) {
                frames(big, theme, skia);
            }
            if (which.contains("tabs")) {
                tabs(big, theme, skia);
            }
        }
    }

    private static long ms(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }

    private static void walk(Path big) throws IOException {
        for (int i = 0; i < 3; i++) {
            long t = System.nanoTime();
            var top = Disk.list(big);
            long listTop = ms(t);
            t = System.nanoTime();
            var assets = Disk.list(big.resolve("assets"));
            long listAssets = ms(t);
            t = System.nanoTime();
            var index = Disk.index(big, Pad.INDEX_LIMIT);
            long idx = ms(t);
            System.out.printf(Locale.ROOT, "walk run %d: list root %d entries %d ms; list assets %d entries %d ms; index %d files %d ms%n",
                    i, top.size(), listTop, assets.size(), listAssets, index.size(), idx);
        }
    }

    private static void launch(Path big) throws Exception {
        var theme = Theme.light();
        try (var skia = SkiaText.of(theme.fonts().sans())) {
            var path = lotus.pad.SearchPath.immediate();
            var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new FrameBench.ReadyAgent(), p -> { }, Pad.Watcher.NONE,
                    new DesktopShell(lotus.api.Platform.current()), List::of, LanguagePort.NONE, SessionFiles.home(), Lotuspad.git(path),
                    lotus.process.Processes.local(), HotExit.Backups.NONE);
            for (int i = 0; i < 3; i++) {
                long t = System.nanoTime();
                var program = Lotuspad.program(big, theme, Optional.empty(), env, PadView.Chrome.MAC);
                long built = ms(t);
                t = System.nanoTime();
                var h = lotus.core.Headless.start(program, lotus.core.Size.of(1200, 800), skia, lotus.api.Platform.MAC);
                long started = ms(t);
                t = System.nanoTime();
                h.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
                System.out.printf(Locale.ROOT, "launch on the big project: program built %d ms, first frame and every launch command %d ms, then editor view %d ms%n",
                        built, started, ms(t));
            }
        }
    }

    private static void quick(Path big) throws IOException {
        var all = new ArrayList<Path>();
        try (var s = Files.walk(big.resolve("node_modules"))) {
            s.filter(Files::isRegularFile).limit(Pad.INDEX_LIMIT).forEach(all::add);
        }
        for (var q : List.of("", "f", "file1", "pkg1x", "zzz")) {
            for (int round = 0; round < 4; round++) {
                long t = System.nanoTime();
                var hits = Search.files(big, all, q, 12);
                if (round == 3) {
                    System.out.printf(Locale.ROOT, "quick open: %,d paths, query '%s': %.1f ms (%d hits)%n", all.size(), q,
                            (System.nanoTime() - t) / 1e6, hits.size());
                }
            }
        }
    }

    private static void term() {
        var line = "\u001b[32mfile\u001b[0m /tmp/stab-big/node_modules/pkg12/lib/sub1/file7.js:42: const value = compute(a, b) + 1; // x\r\n";
        var chunk = new byte[65536];
        var bytes = line.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (int i = 0; i < chunk.length; i++) {
            chunk[i] = bytes[i % bytes.length];
        }
        var term = lotus.core.vt.Terminal.of(Terminals.COLUMNS, Terminals.ROWS);
        for (int round = 0; round < 6; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < 16; i++) {
                term = term.feed(chunk);
            }
            System.out.printf(Locale.ROOT, "terminal: feed of 1 MB in 64 KB chunks: %.1f ms (%.1f ms per chunk)%n",
                    (System.nanoTime() - t) / 1e6, (System.nanoTime() - t) / 1e6 / 16);
        }
    }

    private static void lang(Path big) {
        var path = lotus.pad.SearchPath.ofLoginShell();
        var languages = new LspClients(path);
        var file = big.resolve("src/pkg0/lib/sub0/file0.java");
        for (var f : List.of(file, big.resolve("src/pkg0/lib/sub0/x.rs"), big.resolve("README.md"))) {
            for (int round = 0; round < 3; round++) {
                long t = System.nanoTime();
                int n = 2000;
                for (int i = 0; i < n; i++) {
                    languages.language(f);
                }
                System.out.printf(Locale.ROOT, "LspClients.language(%s): %.1f us per call (PATH of %d dirs)%n", f.getFileName(),
                        (System.nanoTime() - t) / 1e3 / n, path.size());
            }
        }
    }

    private static void git(Path big) throws IOException {
        var git = Lotuspad.git(lotus.pad.SearchPath.ofLoginShell());
        for (int i = 0; i < 3; i++) {
            long t = System.nanoTime();
            var repo = Changes.read(git, big);
            System.out.printf(Locale.ROOT, "git: Changes.read %d ms (%s)%n", ms(t), repo.isPresent() ? "repo" : "none");
        }
        long t = System.nanoTime();
        var status = git.status(big, false);
        System.out.printf(Locale.ROOT, "git: status without ignored %d ms%n", ms(t));
        for (var folder : List.of(big, Path.of(System.getProperty("big2", "/tmp/stab-big2")))) {
            for (int i = 0; i < 2; i++) {
                t = System.nanoTime();
                var s = lotus.agent.scope.FolderSnapshot.take(folder);
                long take = ms(t);
                t = System.nanoTime();
                var changes = s.since();
                System.out.printf(Locale.ROOT, "FolderSnapshot on %s: take %d ms, since (nothing changed) %d ms, %d files%n", folder,
                        take, ms(t), changes.files().size());
            }
        }
    }

    private static void watch(Path big) throws Exception {
        try (var watcher = new FolderWatcher()) {
            var folders = new java.util.TreeSet<Path>();
            folders.add(big);
            folders.add(big.resolve("assets"));
            folders.add(big.resolve("src"));
            folders.add(big.resolve(".git"));
            long t = System.nanoTime();
            watcher.watch(folders);
            System.out.printf(Locale.ROOT, "watch: %d folders registered in %d ms%n", folders.size(), ms(t));
        }
    }

    private static void frames(Path big, Theme theme, SkiaText skia) throws IOException {
        var rig = FrameBench.Rig.start(big, theme, skia, h -> {
            h.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
            h.send(new Pad.Toggle(big.resolve("assets"))).settle();
        });
        rig.warm(20);
        var open = new FrameBench.Stats("big folder, assets open: toggle");
        for (int i = 0; i < 40; i++) {
            rig.now += 1.0 / 60;
            rig.queue.add(new Pad.ToggleSidebar());
            open.add(rig.frame());
        }
        open.print();
        var scroll = new FrameBench.Stats("big folder, assets open: scroll");
        for (int i = 0; i < 120; i++) {
            rig.now += 1.0 / 60;
            rig.feed(new Interaction.Wheel(lotus.core.Point.of(100, 400), 0, (i / 30) % 2 == 0 ? 60 : -60));
            scroll.add(rig.frame());
        }
        scroll.print();
    }

    private static void tabs(Path big, Theme theme, SkiaText skia) throws IOException {
        var files = new ArrayList<Path>();
        try (var s = Files.walk(big.resolve("src"))) {
            s.filter(Files::isRegularFile).limit(60).forEach(files::add);
        }
        var rig = FrameBench.Rig.start(big, theme, skia, h -> {
            h.send(new Harness.ShowView(Harness.View.EDITOR));
            for (var f : files) {
                h.send(new Pad.Open(f, true)).settle();
            }
        });
        rig.warm(20);
        System.out.printf(Locale.ROOT, "tabs: %d open%n", rig.state.docs().size());
        var real = new Pad.Env(() -> { }, Optional::empty, p -> { }, new FrameBench.ReadyAgent(), p -> { }, Pad.Watcher.NONE,
                new DesktopShell(lotus.api.Platform.current()), List::of, new LspClients(SearchPath.immediate()),
                SessionFiles.home(), lotus.git.GitPort.NONE);
        lotus.api.Next<Pad.Model, Pad.Msg> base = lotus.api.Next.of(rig.state);
        for (int round = 0; round < 4; round++) {
            long t = System.nanoTime();
            int n = 500;
            for (int i = 0; i < n; i++) {
                Code.follow(rig.state, new Toasts.Close(0), base, real);
            }
            System.out.printf(Locale.ROOT, "60 tabs: Code.follow with the real language port, per message: %.2f ms%n",
                    (System.nanoTime() - t) / 1e6 / n);
        }
        var typing = new FrameBench.Stats("60 tabs: typing");
        for (int i = 0; i < 100; i++) {
            rig.now += 0.1;
            rig.feed(Interaction.TextInput.of("x"));
            typing.add(rig.frame());
        }
        typing.print();
        var blink = new FrameBench.Stats("60 tabs: idle blink");
        for (int i = 0; i < 40; i++) {
            rig.now += 0.5;
            blink.add(rig.frame());
        }
        blink.print();
        var hover = new FrameBench.Stats("60 tabs: pointer moves over the strip");
        for (int i = 0; i < 100; i++) {
            rig.now += 1.0 / 60;
            rig.feed(new Interaction.PointerInput(new lotus.core.Pointer.Move(lotus.core.Point.of(300 + i * 7 % 600, 20))));
            hover.add(rig.frame());
        }
        hover.print();
        var switching = new FrameBench.Stats("60 tabs: switch tab");
        for (int i = 0; i < 60; i++) {
            rig.now += 1.0 / 30;
            rig.queue.add(new Pad.Show(i % files.size()));
            switching.add(rig.frame());
        }
        switching.print();
    }
}
