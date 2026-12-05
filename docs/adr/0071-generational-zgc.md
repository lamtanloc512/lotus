# 71. Generational ZGC

> Vietnamese reader copy: [0071-generational-zgc.vi.md](0071-generational-zgc.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** A collection pause stops every Java thread, the render thread of [ADR 0070](0070-render-thread.md) included, so a pause longer than a refresh (8.3 ms at 120 Hz) is a frame the window misses whatever the UI thread does. The packaged apps ran the JDK's default collector, G1, whose young pauses grow with the heap. The `ui-architecture` skill already asked for generational ZGC; nothing set it.

## Decision

Every packaged Lotuspad runs generational ZGC (`-XX:+UseZGC`; on JDK 25 ZGC is generational only), whose pauses stay under a millisecond whatever the heap.

- **Where.** The macOS launcher (`lotus-pad/packaging/macos/build-app.sh`) and the jpackage app image for Linux and Windows (`app-image.sh`, `--java-options -XX:+UseZGC`). The `lotus-agent` command line keeps the default: it draws nothing.
- **The AOT cache is made with the same collector.** JDK 25 refuses a cache made with another collector ("Unable to use AOT cache"), so `train-aot.sh` runs the launcher with ZGC too: on macOS the training command passes `-XX:+UseZGC`, and jpackage's launcher reads it from its configuration.
- **What it costs.** Measured on an M-series Mac with the packaged app, three launches each after a first warm one, to the first frame: G1 with its cache 478 to 575 ms, ZGC with its cache 561 to 572 ms; the ZGC cache is 31 MB against 39 MB. About 50 ms of launch is the price of pauses that never cost a frame.

- **The heap stays near what is live** (2026-12-05). With nothing but `-XX:+UseZGC` the JVM may grow the heap to a quarter of the machine's memory (12 GB on a 48 GB Mac), and ZGC keeps what it committed: Lotuspad showed 2.5 to 3.7 GB in Activity Monitor while its live objects after a full collection were 88 MB. Every launcher now also passes `-Xmx4g` (a ceiling), `-XX:SoftMaxHeapSize=768m` (ZGC collects to stay under it, and passes it only when it must) and `-XX:ZUncommitDelay=30` (memory unused for 30 s goes back to the system). Measured with a copy of a real `~/.lotuspad` and 246 scripted resizes: 3,724 MB resident with a 3,324 MB heap before, 1,089 MB with a 768 MB heap after; the AOT cache made with ZGC still loads with these flags.
