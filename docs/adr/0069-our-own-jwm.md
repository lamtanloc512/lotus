# 69. Our own JWM

> Vietnamese reader copy: [0069-our-own-jwm.vi.md](0069-our-own-jwm.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** [ADR 0015](0015-windows.md) put windows and input on the JWM jar from Maven Central. How a window paces and presents its frames is decided in JWM's native code, and the frame path needs changes there: a display link that rests when the window does, presenting off the UI thread, and later accessibility. A dependency we cannot change cannot take those.

## Decision

JWM's sources live in this repository as the module `lotus-jwm`, and `lotus.desktop` depends on it instead of the published jar.

- **What is kept.** JWM 0.4.25's Java sources (`src/main/java`, the packages `io.github.humbleui.jwm`, `.impl` and `.skija`, built with its `lombok.config`) and its native sources for macOS, Windows and Linux (`native/`), under JWM's Apache-2.0 licence (`lotus-jwm/LICENSE`, `lotus-jwm/NOTICE`). The jar is the module `lotus.jwm` (its one new source file is `module-info.java`); class and package names stay JWM's, so a change can be compared with upstream file by file.
- **The macOS library is built here.** `native/build-macos.sh` compiles `native/macos` and `native/shared` with Xcode's command line tools into `libjwm_arm64.dylib` and `libjwm_x64.dylib` (no CMake), run by the `macos-native` profile on every Mac build. Building Lotus on a Mac now needs the command line tools.
- **Windows and Linux take JWM 0.4.25's own libraries,** unpacked from the published jar at build time; `native/windows` and `native/linux` are the sources they were built from. Until one of those libraries changes, the Java side keeps every native call they implement unchanged.
- **A change to JWM is a change to Lotus:** it lands with the Lotus change that needs it, and the ADR of that change says what it does to JWM.
