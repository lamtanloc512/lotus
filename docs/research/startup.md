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

## The packaged app

The jpackage image for Linux, launched by its own launcher, from another folder than the one it was made in (as an AppImage is mounted), seven runs, medians:

| Image | main | first frame |
|---|---|---|
| jpackage's runtime as it was (no class data archive) | 227 | 1167 |
| with the JDK's class data archive (`--generate-cds-archive`) | 186 | 1071 |
| with Lotuspad's AOT cache, moved | 246 | 650 |
| the AppDir with its AOT cache, moved | 247 | 594 |

With the cache, 4,775 classes come from it and about 90 do not (pattern-switch classes made at run time). Moving the folder does not void it. Making the cache adds a few seconds to the build and 39 MB to the image.

## Options weighed

- **Ship the AOT cache (done).** It is the largest saving for the least change. The packaging scripts run a training launch of the finished app on the build machine (`train-aot.sh`; it needs a display, as the release runners have, or Xvfb on Linux) and add `-XX:AOTCache` to the launcher. The cache is tied to the JDK build and the class path, so it is made after jpackage has laid out the runtime and the jars. A cache that cannot be read is reported as an error on standard error, and the app still starts without it.
- **Generate the command table, key map and menus at build time.** Frameworks that do their work at build time gain most by removing reflection, class-path scanning and proxies at launch. Lotuspad has none of these: its registries are plain code already. Generated code would still run at launch. Data read from a file would save the parsing but add a reader. Either way the upper bound is about 40 ms, less once the cache has linked those classes.
- **Native image.** Its obstacles are JNI and FFM upcalls in the toolkit and Skia, reflection in the JSON and LSP libraries, managed language servers that need `java.home/bin/java`, and no class loading at run time, which a plugin system needs. Not now.
- **Take work off the critical path (done).** See below.

## Off the critical path

Finer marks (not kept) split the phases after `main`, with the AOT cache, seven runs, medians:

| Work | Before | After | Change |
|---|---|---|---|
| Reading the user's key map (`loadKeys`) | 49 ms | under 1 ms | a file with no rules is not checked against the defaults: the check compared the whole registry twice |
| Making the language clients (`new LspClients`) | 37 ms | under 1 ms | the HTTPS client, which sets up TLS, is built at its first request |
| The login shell's `PATH` | 24 ms here, 1.3 s measured on a Mac | 2 ms | the kept `PATH` is used at once; the shell's answer is kept for the next launch |
| The first layout | 59–72 ms | about 28 ms | the fonts are opened and a few words shaped on another thread while settings and services are read |
| **First frame** | **507 ms** | **450 ms** | |

The login shell's time depends on the user's shell setup: on the machine where it was measured it took 1.3 s, and a launch waited for it. That is now gone from every launch but the first. What is left: the JVM and the cache before `main` (about 170 ms), the agent settings (about 20 ms, which the first view shows), the window toolkit (about 35 ms), the first `view` and layout (about 50 ms), and the first paint (about 40 ms).
