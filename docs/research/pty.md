# Pseudo-terminals for Lotuspad: the Foreign Function API, not pty4j

> Vietnamese reader copy: [pty.vi.md](pty.vi.md).

Decision for task 4.6 of the Lotuspad plan, 2026-12-02. The built-in terminal (4.8, 4.9) and the agent's
background commands (3.11) need to start processes, feed them input, read their output, resize their
terminal and stop them. This document decides how Lotuspad gets a pseudo-terminal (pty), records what a
spike showed on real machines, and describes the process port the next tasks build on.

## The decision

Lotuspad opens pseudo-terminals through the Java Foreign Function and Memory API (FFM), with no native
library of its own and no new dependency. On macOS and Linux it calls `posix_openpt` and `posix_spawnp`
from the C library. On Windows it will call ConPTY in `kernel32.dll`. The code lives in a new module,
`lotus.process`, behind the `ProcessPort` interface. pty4j is rejected.

The reasons, in order of weight:

1. The FFM code is small and proven on both POSIX systems. The spike's pty code is about 350 lines without
   blanks and comments (90 for the bindings, 264 for the engine). One source file serves macOS and Linux
   with six constants that differ. It gave the same report on macOS 27.2.1 (arm64) and on Linux (glibc
   2.43, aarch64, in Docker).
2. pty4j brings files we would have to ship, sign and trust. They include a `libpty.dylib`, a
   `pty4j-unix-spawn-helper` executable, and Windows binaries. It also adds JNA and jna-platform, and it
   asks for a newer Kotlin standard library than the one AgentScope brings. At run time it copies the dylib and the helper into a new folder under
   `$TMPDIR` and never deletes the folder.
3. The repository already calls native code this way. `Objc` and `MacApp` in `lotus.desktop` call AppKit
   through FFM, and `Lotuspad.app` already starts with `--enable-native-access=ALL-UNNAMED`.
4. A first start through FFM takes 9 to 15 ms. A cold first start through pty4j took 250 to 500 ms. A
   second start in the same JVM took 8 ms, so the extra time is paid once per launch of the app.

What we give up is pty4j's Windows support, which works today and has years of IntelliJ behind it. The
FFM ConPTY code does not exist yet, and I could not test any Windows code here. That is the main risk.
The port limits it. If ConPTY through FFM goes badly, pty4j can sit behind `ProcessPort` on Windows
alone.

## What the spike showed

The spike is `lotus-process/src/test/java/lotus/process/spike/PtySpike.java`. It is throwaway code, not
the implementation. `PtySpikeTest` runs it in every build on macOS or Linux and asserts what follows. I
ran that test through Maven on macOS only. On Linux I ran the report below and read it. To print the
report yourself, run this from `lotus-process/` after `mvn -q -pl lotus-process -am verify`:

```bash
java --enable-native-access=ALL-UNNAMED -cp target/classes:target/test-classes lotus.process.spike.PtySpike 100
```

It starts `/bin/bash --noprofile --norc -i` on a pty of 80 by 24 and does the following:

1. It writes commands and reads the answers.
2. It resizes the pty to 132 by 40.
3. It interrupts a `sleep 30` with Ctrl-C.
4. It prints UTF-8 text and exits with code 7.
5. It stops a second shell from outside while that shell has a background job.
6. It closes a third pty while a disowned job still holds the terminal open.
7. It runs 100 short sessions of `sh -c 'echo hi; exit 3'` and counts open descriptors, threads and child
   processes before and after.

The macOS run:

```text
os: Mac OS X 27.2.1 aarch64, java 25.0.5.1+2-LTS
posix_spawn: 8.9 ms, first command echoed: 15.9 ms
resize -> SIGWINCH trap ran: 0.2 ms
^C interrupted the foreground sleep: 5.4 ms
stop: shell Killed[signal=1] in 1.7 ms; descendants were [91402:/bin/sleep, 91394:/bin/sleep]; background job 91394 alive 100 ms later: false
shell Exited[code=0]; disowned job 91404 alive: true; reader still blocked after the shell exited: false; close() returned in 0.1 ms
100 short sessions (sh -c 'echo hi; exit 3'): 14.61 ms each
open fds: 6 before, 6 after; threads: 6 before, 6 after; live children after: 0
tty /dev/ttys006, size 24 80 then 40 132, SIGWINCH true, ^C true, exit Exited[code=7]
```

The Linux run, in `eclipse-temurin:25-jdk` under Docker:

```text
ldd (Ubuntu GLIBC 2.43-2ubuntu2.7) 2.43
os: Linux 7.0.14-linuxkit aarch64, java 25.0.5.1+2-LTS
posix_spawn: 14.7 ms, first command echoed: 20.7 ms
resize -> SIGWINCH trap ran: 0.1 ms
^C interrupted the foreground sleep: 5.6 ms
stop: shell Killed[signal=1] in 1.4 ms; descendants were [71:/usr/lib/cargo/bin/coreutils/sleep, 72:/usr/lib/cargo/bin/coreutils/sleep]; background job 71 alive 100 ms later: false
shell Exited[code=0]; disowned job 76 alive: true; reader still blocked after the shell exited: true; close() returned in 301.2 ms
100 short sessions (sh -c 'echo hi; exit 3'): 0.59 ms each
open fds: 6 before, 6 after; threads: 6 before, 6 after; live children after: 0
tty /dev/pts/0, size 24 80 then 40 132, SIGWINCH true, ^C true, exit Exited[code=7]
processes left in the container:
    PID    PPID STAT COMMAND
      1       0 Rs   ps
```

The part of the macOS transcript that matters (`\r` is the carriage return the terminal adds):

```text
$ printf 'TTY=%s SIZE=%s\n' "$(tty)" "$(stty size)"; echo DONE1\r
TTY=/dev/ttys006 SIZE=24 80\r
$ \r\e[K$ WINCH-SEEN\r
SIZE2=40 132\r
$ sleep 30\r
^Cecho SLEEP-STATUS=$?\r
$ echo SLEEP-STATUS=$?\r
SLEEP-STATUS=130\r
$ printf 'caf\xc3\xa9 \xe2\x9c\x93\n'; exit 7\r
café ✓\r
```

### The recipe that works

1. `posix_openpt(O_RDWR | O_NOCTTY)`, then `grantpt`, `unlockpt` and `ptsname_r`. The master gets
   close-on-exec.
2. The parent opens the slave once with `O_NOCTTY | O_CLOEXEC`, sets the size with
   `ioctl(TIOCSWINSZ)`, and closes the slave after the spawn. macOS answers `ENOTTY` (errno 25) to
   `TIOCSWINSZ` on a master whose slave was never opened. A probe showed it before and after.
3. `posix_spawnp` sets `POSIX_SPAWN_SETSID`, an empty signal mask (`SETSIGMASK`) and default handlers
   for every signal (`SETSIGDEF`). On macOS it also sets `POSIX_SPAWN_CLOEXEC_DEFAULT`, so the child
   inherits no other descriptor. On Linux, `posix_spawn_file_actions_addclosefrom_np(3)` does the same
   where glibc has it (2.34 and later). The file actions open the slave by path as descriptor 0, copy it
   to 1 and 2, and change to the working folder. The child is a new session leader that opens a terminal,
   so the terminal becomes its controlling terminal. The proof is that Ctrl-C reached the foreground
   `sleep`. The child's signal mask was 0 on both systems.
4. One platform thread reads the master with `poll` on two descriptors, the master and a wake pipe.
   Another platform thread waits in `waitpid`. Both calls block in native code, and a native call pins
   a virtual thread to its carrier, so these two cannot be virtual threads.
5. To stop a process, the engine takes a snapshot of its descendants (`ProcessHandle.descendants()`),
   sends `SIGHUP` to the process group and to each descendant, waits a grace period, then sends
   `SIGKILL`.

The JVM never calls `fork`. A forked JVM child holds a copy of every lock the other threads held, and
it can deadlock before `exec`. `posix_spawn` runs no Java code in the child. pty4j ships a
`pty4j-unix-spawn-helper` executable for macOS, which suggests it steps around the same trap. I did not
read its source.

### Facts the probes turned up

- `ioctl` and `fcntl` are variadic. On arm64 the variadic arguments travel on the stack. Without
  `Linker.Option.firstVariadicArg(2)`, `ioctl(TIOCSWINSZ)` failed with `EFAULT` (errno 14). With the
  option it worked.
- The `poll` man page on macOS says "The poll() system call currently does not support devices."
  `poll` on a pty master works on macOS 27.2.1 all the same. It reported `POLLIN` when there was
  output, and `POLLIN | POLLHUP` (17) after the slave closed. Older macOS versions are not tested.
- On macOS, `close(master)` from one thread while another thread is blocked in `read(master)` hung the
  probe until it was killed after 60 s. A reader must therefore be woken through the pipe, never by
  closing its descriptor.
- macOS revokes the terminal when the session leader exits. The reader saw end of file even while a
  disowned `sleep` still held the terminal open. Linux does not revoke it, so the reader stayed blocked
  until the wake pipe released it after the 300 ms grace. Without the pipe, every such terminal would
  keep a thread and a descriptor until the stray job dies.
- `posix_spawn_file_actions_addchdir_np` is deprecated in the macOS 26 SDK in favour of
  `posix_spawn_file_actions_addchdir`. glibc 2.43 still has only the `_np` name. The spike looks up
  both.
- Inside Docker the first runs ended with three unreaped children. The JVM was PID 1 there, so the
  orphans became its children and nobody reaped them. With a shell as PID 1 they disappear. This is a container artefact, and the real port does
  not need to reap orphans.

## The rejected alternative: pty4j

I measured pty4j 0.14.0, the newest release on Maven Central (2026-10-02), with a throwaway probe that
ran the same shell scenario. It is not committed. To repeat it, put the six jars below on a class path
and drive a shell through `PtyProcessBuilder`.

| | pty4j 0.14.0 | FFM |
|---|---|---|
| Licence | EPL-1.0 | ours |
| Jars added | pty4j 2.8 MB, jna 1.9 MB, jna-platform 1.4 MB, kotlin-stdlib 2.4.20 1.9 MB, slf4j-api, annotations: 8.1 MB | none |
| Native files | macOS `libpty.dylib` and `pty4j-unix-spawn-helper` (universal, signed by Team ID 2ZEFAR8TH3, 2024-06-27); `libpty.so` for 7 Linux and 2 FreeBSD architectures; `winpty.dll`, `winpty-agent.exe`, `conpty.dll`, `OpenConsole.exe`, `win-helper.dll` for 3 Windows architectures. The jar holds 7.8 MB unpacked. | none |
| JPMS | no `module-info`, no `Automatic-Module-Name` | `lotus.process`, `requires java.base` only |
| First start, cold JVM, macOS | 249 to 506 ms | 8.9 ms spawn, 15.9 ms to the first echoed command |
| Second start | 8.2 to 8.8 ms | same as the first |
| Files left behind | a new `$TMPDIR/pty4j-darwin-<random>/` with the dylib and the helper after every run | none |
| Open descriptors | 6 before, 14 after one session with its streams closed (not traced) | 6 before, 6 after 103 sessions |
| Windows | works today, with winpty and ConPTY | to be written |

Lotuspad already gets `kotlin-stdlib` 2.2.21 and `slf4j-api` 2.0.17 through AgentScope (`mvn
dependency:tree` on `lotus-pad`). pty4j asks for 2.4.20 and 2.0.19, and Maven would pick one version of
each for both libraries. Without `--enable-native-access`, JDK 25 printed a warning for JNA's
`System::load`. That flag is harmless because Lotuspad passes it already.

The signed native files matter most for task 7.2. Under the hardened runtime, Apple's library validation
refuses a dylib signed by another team unless the app has the
`com.apple.security.cs.disable-library-validation` entitlement. The other way out is to re-sign pty4j's
files and point pty4j at them. I did not try either, because the FFM route needs neither.

## What Windows and Linux need

**Linux.** It needs the same code with the Linux constants, which are `O_NOCTTY` 0x100, `O_CLOEXEC` 0x80000,
`TIOCSWINSZ` 0x5414, `POSIX_SPAWN_SETSID` 0x80 and `EAGAIN` 11. The spike used them on aarch64. As far as
I know they are the same on x86-64. MIPS, PowerPC and SPARC differ, and Lotuspad does not target them. The reader treats `EIO` like end of
file, because Linux answers `EIO` once no slave is open. As far as I remember, glibc added `POSIX_SPAWN_SETSID` in 2.26, `addchdir_np` in 2.29 and
`addclosefrom_np` in 2.34. Check those versions before 7.1 sets a minimum. `addclosefrom_np` is optional,
because the master is opened with `O_CLOEXEC`. musl is not tested, and x86-64 is not tested either.
Running `PtySpikeTest` in the Linux CI of task 7.1 covers both.

**Windows.** ConPTY, in `kernel32.dll` since Windows 10 1809 (build 17763), all through FFM:

- `CreatePipe` twice. `CreatePseudoConsole(COORD size, input, output, 0, &hpc)` takes `COORD` by value,
  which FFM supports.
- `InitializeProcThreadAttributeList` and `UpdateProcThreadAttribute` with
  `PROC_THREAD_ATTRIBUTE_PSEUDOCONSOLE`. Then `CreateProcessW` with `EXTENDED_STARTUPINFO_PRESENT`.
- `ResizePseudoConsole` to resize. `WaitForSingleObject` and `GetExitCodeProcess` give the exit code.
  `Exit.Exited` takes any `int`, because Windows exit codes are 32-bit.
- A Job Object with `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE` to stop the whole tree. Windows has no process
  groups or `SIGHUP`.
- `CreateProcessW` takes one command line, not an argument list. Quoting is a pure function and should
  get a round-trip property test against `CommandLineToArgvW`'s rules.
- `ClosePseudoConsole` can block until the output pipe is drained, so the reader must keep reading while
  the pseudo-console closes.

pty4j 0.14.0 carries a `conpty.dll` and an `OpenConsole.exe` of its own, so JetBrains did not rely on
the pseudo-console that ships with Windows alone. If the built-in one misbehaves, we can load such a
`conpty.dll` through FFM, provided its `CreatePseudoConsole` has the same signature. That is a later
decision. None of the Windows plan is tested.

## The process port

`lotus.process` requires only `java.base`. `lotus.agent` (for 3.11) and `lotus.pad` (for 4.9) can both
depend on it, which they could not do with a port inside `lotus.pad`. Nothing depends on it yet.

The values (FP, records and sealed types):

- `ProcessId`: the caller's name for a process, like a session id in `AgentPort`. The model creates it,
  so views never hold a handle to a live object.
- `Launch(command, directory, environment, io)` describes what to start. `environment` holds what is
  added to or replaced in the app's own environment. `environmentOver(inherited)` is the pure merge.
- `Io` is either `Terminal(WindowSize)` or `Pipes()`. Pipes give a background command's output as plain
  text, without a terminal. They also work on Windows today, through `ProcessBuilder`, before ConPTY
  exists.
- `WindowSize(columns, rows)`, each 1 to 65535, the range of the kernel's `winsize`.
- `ProcessEvent` is `Started(id, pid)`, `Output(id, bytes)` or `Ended(id, exit)`. Output is raw bytes,
  so the VT parser of 4.7 gets them as they come. A UTF-8 character or an escape sequence may be split
  across two events.
- `Exit` is `Exited(code)`, `Killed(signal)` or `NotStarted(reason)`. `Exit.ofWaitStatus` decodes a
  POSIX wait status. The spike uses it.
- `OutputTail` keeps the last *n* bytes and the count of all bytes. `since(offset)` returns what a reader
  has not seen yet. 3.11 needs this to give the agent "the output since you last looked".
- `ProcessState` is one process as the app follows it. Its phase is `Starting`, `Running(pid)` or
  `Ended(exit)`, and it carries an `OutputTail`. `step(event)` folds the events and throws on an event
  that breaks the protocol.

The engine (OOP) is `ProcessPort`:

```java
void run(ProcessId id, Launch launch, Consumer<? super ProcessEvent> emit); // blocks until Ended
void write(ProcessId id, byte[] bytes) throws IOException;                    // a terminal's keys
void resize(ProcessId id, WindowSize size);
void stop(ProcessId id);                                                       // hang up, kill after a grace
List<Running> running();                                                       // the registry
```

`run` fits `Cmd.stream` as `AgentPort.run` does:

```java
Cmd.stream(emit -> port.run(id, launch, e -> emit.accept(new Proc(e))), end -> new ProcDone(id, end))
```

`write`, `resize` and `stop` are `Cmd.perform`s. `running()` is the registry that the terminal panel and
the agent's background-command tools share. `ProcessPort.NONE` runs nothing.

### Laws, each a property test in `lotus-process/src/test/java/lotus/process/`

- The protocol is `Started Output* Ended(Exited | Killed)`, or `Ended(NotStarted)` alone. Folding a
  sequence through `ProcessState.step` never throws while the sequence is a prefix of one of these, and
  it throws as soon as it leaves them. The result is `ended()` exactly when the whole run matches.
  `Output` never changes the phase.
- `OutputTail` stays bounded (`bytes().length == min(capacity, total())`). It keeps a suffix of
  everything appended. Chunking does not matter, so `t.append(a).append(b)` equals `t.append(a ++ b)`. An
  empty append changes nothing. `since` returns the right suffix for every offset. Chunking matters most
  here, because the kernel splits output wherever it likes.
- `Exit.ofWaitStatus` decodes every exit code from 0 to 255 and every signal from 1 to 126, with and
  without the core-dump bit. It rejects a stopped status.
- `Launch.environmentOver` is a right-biased merge. `Launch`, `WindowSize` and `ProcessId` reject bad
  input with messages that name it.
- The port has three laws. A run's events fold to `ended()`. An id is in `running()` exactly between
  its `Started` and its `Ended`. `stop` is idempotent and ignores unknown ids. The tests check them on
  `NONE`, and the real implementation must pass the same tests.

## Risks

- **A wrong layout crashes instead of throwing.** A wrong struct size or constant in FFM corrupts memory
  or kills the JVM. The spike gives the opaque `posix_spawnattr_t` and `posix_spawn_file_actions_t` 1 KB
  each, far more than glibc's structs or macOS's pointers need. The constants need one table per
  operating system, tested in CI on each.
- **Windows is unproven.** See above. The fallback is pty4j behind the same port, on Windows only.
- **Output can flood the UI.** A command like `yes` writes as fast as the reader reads, up to 64 KB per
  `Output` in the spike. `Loop` queues every emitted message in a `ConcurrentLinkedQueue` without a bound, so 4.8 must merge pending output once per frame, or the port must hold the
  reader until the previous chunk is taken.
- **`poll` on older macOS.** It is tested only on 27.2.1. The fallback is `select`, with its limit of
  1024 descriptors, or `kqueue`.
- **Stray processes.** `stop` kills the descendants it sees at that moment. A process that double-forks
  between the snapshot and the signal escapes. On Linux, a disowned job keeps running after its terminal
  closes.
- **Signing is untested.** FFM adds no binary. The JVM's own entitlements should cover the downcall
  stubs, but nobody has checked this with a signed and notarised build (7.2).

## Not done here

- ConPTY: `Processes.local()` on Windows answers every run with `NotStarted`.
- Done since: the POSIX engine as `PtyProcesses` (4.6b), pipes as `PipeProcesses` (3.11), the VT parser (4.7),
  the grid (4.8), Lotuspad's terminal panel (4.9) and task runner (4.12).
- The panel does not yet warn on quit about running terminals, draws the cursor the same focused or not, and
  "Open in Terminal" still opens the system's terminal.
