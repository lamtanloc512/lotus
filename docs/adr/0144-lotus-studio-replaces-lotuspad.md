# 144. Lotus Studio replaces Lotuspad in the releases

> Vietnamese reader copy: [0144-lotus-studio-replaces-lotuspad.vi.md](0144-lotus-studio-replaces-lotuspad.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** Lotus Studio (ADR 0110) now does what Lotuspad does, the last pieces being inlay hints
  and semantic colours (ADR 0139), files beside the chat (ADR 0140), Reveal Package and the servers'
  log. The releases still built Lotuspad, and Studio had only an ad hoc Linux folder: no AppImage,
  no Mac app, no Windows installer, and it ignored its command line, so `lotus-studio ~/code` and a
  desktop entry's `%f` opened nothing.

## Decision

**Studio reads its command line.** `lotus-studio [folder | file] [--dark | --light]` (`boot.Launch`,
pure): a folder opens in place of the one open last, a file opens its folder and then itself, the
look flag sets the system appearance; words it does not know are left alone. Quarkus hands the
words to the program's producer (`@CommandLineArguments`).

**Studio has its own packages, in `lotus-studio/packaging`:**

- `app-image.sh`, Linux and Windows (Git Bash): a jpackage app image of the Quarkus app with its
  own Java 25 runtime (keeping `bin/java`), the launcher `LotusStudio`, `lotus-agent` (a script on
  the bundled runtime over the app's `lib/main` jars), AccessKit's library in the runtime
  (`LOTUS_ACCESSKIT`, else built with cargo), and an AOT cache from one training launch
  (`train-aot.sh`, `-Dlotus.startup=exit`); on Linux also `install.sh` and a desktop entry.
- `linux/build-appimage.sh` and `AppRun` (`agent …` or a link named `lotus-agent` runs the agent),
  `windows/build-windows.sh` and `LotusStudio.iss` (Inno Setup, an AppId of its own, so it installs
  beside Lotuspad), and `macos/build-app.sh` with `train-app.sh` and `sign-app.sh` (Temurin's JRE in
  `Contents/`, the Quarkus app in `Resources/app`, signed and notarized as before).
- A Mac app builds on a Mac of its CPU only: the Quarkus app names the jars it was built with, Skia's
  library for the building machine among them, so another's cannot be swapped in.

**The release workflow builds Lotus Studio** (`LotusStudio-<version>-…`, the same suffixes, so the
site's download buttons still find them) from `mvn -pl lotus-studio -am install`.

**Lotuspad is retired:** no longer released or changed. Its module stays in the build while
`lotus-parity` draws it beside Studio; it is removed once the parity list is empty.

## Consequences

- One launch of the image measured here: the first frame after 2.4 s with the AOT cache, 4.3 s
  without it.
- Laws: `LaunchTest` (no words ask nothing; the first word that is not a flag is the target, made
  absolute; the last look flag wins).
- The site's text and the product's icon still say Lotuspad; they change with the site.
