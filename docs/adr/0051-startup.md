# 51. Startup

> Vietnamese reader copy: [0051-startup.vi.md](0051-startup.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted
- **Context:** See [`startup.md`](../research/startup.md)

## Decision

a launch is timed by marks, not guessed. `lotus.core.Startup.mark(what)` writes `startup <ms> <what>` on standard error when the system property `lotus.startup` is set, timed from `lotus.startup.from` (the launching script's clock in milliseconds) or else from the process's start, which Linux knows only to the second. `lotus.startup=exit` also quits after the first frame, so a script can launch many times in a row. Lotuspad marks `main`, `preferences read`, `search path`, `services made` and `fonts open`; the desktop host marks `toolkit up`, `window made`, `program started`, `first layout` and `first frame`. With the property unset a mark costs one string check. Any change meant to speed up a launch is measured this way, as the median of several runs from a warm disk, before and after. The JDK's AOT cache (a training run writes it with `-XX:AOTCacheOutput`, a launch reads it with `-XX:AOTCache`) is the first lever: it brought the first frame from about 940 ms to about 525 ms. Generating the command table and key map at build time is not worth it now: Lotuspad's own static setup is about 40 ms of that, and it uses no reflection, scanning or proxies for a build step to remove.
