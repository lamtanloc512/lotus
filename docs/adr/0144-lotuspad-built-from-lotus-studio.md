# 144. Lotuspad is built from Lotus Studio; the lotus-pad module is deprecated

> Vietnamese reader copy: [0144-lotuspad-built-from-lotus-studio.vi.md](0144-lotuspad-built-from-lotus-studio.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** Lotus Studio (ADR 0110), Lotuspad rebuilt in layers, now does what the first
  Lotuspad (`lotus-pad`) does, the last pieces being inlay hints and semantic colours (ADR 0139),
  files beside the chat (ADR 0140), Reveal Package and the servers' log. The releases still built
  `lotus-pad`, and Studio had only an ad hoc Linux folder: no AppImage, no Mac app, no Windows
  installer, and it ignored its command line, so `lotuspad ~/code` and a desktop entry's `%f`
  opened nothing.

## Decision

**The product stays Lotuspad; its code is `lotus-studio`.** What the user sees says Lotuspad: the
window's title, the empty editor's heading, every message, the packages and their files. The code
keeps its names (`lotus-studio`, `lotus.studio`, "Lotus Studio" in Javadoc), and its own folder,
`~/.lotus-studio`, whose files differ from the first Lotuspad's `~/.lotuspad`.

**It reads its command line.** `lotuspad [folder | file] [--dark | --light]` (`boot.Launch`, pure):
a folder opens in place of the one open last, a file opens its folder and then itself, the look flag
sets the system appearance; words it does not know are left alone. Quarkus hands the words to the
program's producer (`@CommandLineArguments`).

**It is packaged from `lotus-studio/packaging`:**

- `app-image.sh`, Linux and Windows (Git Bash): a jpackage app image of the Quarkus app with its
  own Java 25 runtime (keeping `bin/java`), the launcher `Lotuspad`, `lotus-agent` (a script on the
  bundled runtime over the app's `lib/main` jars), AccessKit's library in the runtime
  (`LOTUS_ACCESSKIT`, else built with cargo), and an AOT cache from one training launch
  (`train-aot.sh`, `-Dlotus.startup=exit`); on Linux also `install.sh` and `lotuspad.desktop`.
- `linux/build-appimage.sh` and `AppRun` (`agent …` or a link named `lotus-agent` runs the agent),
  `windows/build-windows.sh` and `Lotuspad.iss`, and `macos/build-app.sh` with `train-app.sh` and
  `sign-app.sh` (Temurin's JRE in `Contents/`, the Quarkus app in `Resources/app`, signed and
  notarized as before). They keep the first Lotuspad's identities, the Mac bundle id
  `dev.lotusui.lotuspad` and the installer's AppId, so a new version installs over an old one.
- A Mac app builds on a Mac of its CPU only: the Quarkus app names the jars it was built with, Skia's
  library for the building machine among them, so another's cannot be swapped in.

**The release workflow builds `lotus-studio`** (`mvn -pl lotus-studio -am install`) and publishes
`Lotuspad-<version>-…` with the same names as before.

**`lotus-pad` is deprecated:** no longer released or changed, said in its pom, its package's Javadoc
and on standard error when it starts. It stays in the build while `lotus-parity` draws it beside
Lotus Studio, and is removed once the parity list is empty.

## Consequences

- One launch of the image measured here: the first frame after 2.4 s with the AOT cache, 4.3 s
  without it.
- Laws: `LaunchTest` (no words ask nothing; the first word that is not a flag is the target, made
  absolute; the last look flag wins).
- Settings, sessions and keys of the first Lotuspad (`~/.lotuspad`) are not moved; Lotus Studio reads
  the ones it was made to read (the bots' list, Claude Code's and Codex's setup) and keeps its own.
- On Linux the window's WM_CLASS is `lotuspad` (`WindowOptions.appId`, from `lotus.studio.window.app-id`;
  a window is `lotus` unless told), the desktop entry says `StartupWMClass=lotuspad`, so the running
  window wears the entry's icon; `install.sh` refreshes the user's icon cache and writes the launcher's full path in `Exec`, since a
  desktop session's PATH often lacks `~/.local/bin` and an entry whose program it cannot find is not
  shown (`WindowOptionsTest`).
