# Startup: where a launch's time goes (2026-12-04)

> Vietnamese reader copy: [startup.vi.md](startup.vi.md). Keep both in sync in the same commit.

The aim is to find out how long Lotuspad takes from launch to its first frame, where that time goes, and what shortens it. Two levers were weighed: the JDK's AOT cache, and generating classes or data at build time so that less runs at launch.

## Method

The `Startup` marks (see [ADR 0051](../adr/0051-startup.md)) give each mark's time from the launch. Each configuration was launched seven times under Xvfb (OpenGL through Mesa, 1440×900) with `-Dlotus.startup=exit --fresh --light` on the lotus-ui folder, from a warm disk, with an empty home, and the median of each mark is reported. JDK 25.0.5 (Temurin), Linux, 88 jars on the class path (76 MB). The first launch after a cold disk took about 4 s and is not in the table.

## Results

Milliseconds from launch, medians of seven runs:

| Mark | Classes from directories | Jars | Jars + AOT cache | Unsigned LSP4J + AOT cache |
|---|---|---|---|---|
| main | 176 | 170 | 170 | 120 |
| preferences read | 300 | 296 | 256 | 215 |
| search path | 333 | 336 | 280 | 243 |
| services made | 545 | 517 | 326 | 304 |
| fonts open | 582 | 552 | 339 | 317 |
| toolkit up | 663 | 624 | 368 | 349 |
| program started | 821 | 762 | 441 | 417 |
| first layout | 891 | 821 | 471 | 457 |
| first frame | 1005 | 944 | 525 | 522 |

1. **The AOT cache cuts the launch by about 45%.** One training run (`-XX:AOTCacheOutput=lotus.aot`, the same class path, quitting after the first frame) writes a 35 MB cache of about 4,200 loaded and linked classes, lambdas included. A launch with `-XX:AOTCache=lotus.aot` then loads nearly every class from it. The cache holds only classes read from jars, never from directories, and it must be used with the class path it was trained on.
2. **Signed jars stay out of the cache, and verifying them costs about 50 ms before `main`.** LSP4J's two jars are signed. Loading `Lotuspad` reaches into them, which reads their certificates (RSA key factories, disabled-algorithm checks) before `main` runs. With the signatures stripped, `main` comes 50 ms sooner, but the first frame is no sooner, because later phases wait on other work.
3. **Lotuspad's own static setup is small.** With the cache, `Lotuspad`'s class initialiser starts at about 130 ms and `main` follows about 40 ms later. Most of that is `ZedKeys` (about 100 rows of key strings), `PadCommands` (the registry, the key map, the menu bar) and `Lotuspad.MENUS`. Run a second time in the same JVM, building the rows takes 2 ms and the key map under 1 ms. The cost of the first run is first execution: the interpreter, lambda and pattern-switch bootstraps. It is not the work itself.
4. **A hello world reaches `main` in 23 ms, or 27 ms with Lotuspad's whole class path.** The class path's length is not the cost.
5. **Phases after `main`, with the cache:** preferences and the log about 95 ms, the login shell's `PATH` about 28 ms, services (LSP clients, git, agents, processes) about 60 ms, fonts 13 ms, the window toolkit 32 ms, starting the program (first `init` and `view`) about 67 ms, the first layout 40 ms, and the first frame about 65 ms.

## Options weighed

- **Ship the AOT cache.** It is the largest saving for the least change. The packaging scripts would run a training launch on the build machine (it needs a display, as the release runners have, or Xvfb on Linux) and add `-XX:AOTCache` to the launcher. The cache is tied to the JDK build and the class path, so it is built after jpackage has laid out the runtime and the jars. A cache that does not match is ignored with a warning, and the app still starts.
- **Generate the command table, key map and menus at build time.** Frameworks that do their work at build time gain most by removing reflection, class-path scanning and proxies at launch. Lotuspad has none of these: its registries are plain code already. Generated code would still run at launch. Data read from a file would save the parsing but add a reader. Either way the upper bound is about 40 ms, less once the cache has linked those classes.
- **Native image.** Its obstacles are JNI and FFM upcalls in the toolkit and Skia, reflection in the JSON and LSP libraries, managed language servers that need `java.home/bin/java`, and no class loading at run time, which a plugin system needs. Not now.
- **Take work off the critical path.** The next targets are the 95 ms before preferences are read, the services phase, and the first `view` and layout. These are changes to Lotuspad itself, each measured with the marks.
