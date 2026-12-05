---
name: java-errors-concurrency
description: Rules for errors, exceptions and concurrency in lotus-ui, distilled from Effective Java (3rd ed.) chapters 10, 11 and 12 plus Java 25 virtual threads. Use when throwing or catching exceptions, choosing between exceptions and Result, writing multi-threaded code, executors or the event loop, or persisting data. Keywords - exception, error handling, thread, UI thread, virtual thread, executor, synchronization, volatile, serialization.
---

# Errors and concurrency (Effective Java ch.10, 11, 12)

> Vietnamese reader copy: [SKILL.vi.md](SKILL.vi.md). Keep both in sync in the same commit.

## Exception or Result?

| Kind of failure | Use | Example |
|---|---|---|
| Programming error (violated precondition) | Standard runtime exception | `IllegalArgumentException`, `IllegalStateException`, `NullPointerException` |
| Domain error the user can fix | `Result<T>` (see `fp-in-java`) | Form validation, malformed CSS |
| I/O failure in the shell (files, network) | Catch in the shell, turn into a `Failed(...)` message for `update` | Image failed to load |
| Unrecoverable native failure | A lotus-specific exception carrying its cause | Cannot create a GPU context |

## Exception rules

| Rule | Item |
|---|---|
| Exceptions only for exceptional conditions, never for control flow | 69 |
| Checked for recoverable, runtime for programming errors; avoid needless checked exceptions | 70–71 |
| Prefer standard exceptions | 72 |
| Translate exceptions to the right layer, **always** keep the cause | 73 |
| `@throws` Javadoc for every exception, unchecked included | 74 |
| Messages carry the failing data: which node, which size, which value | 75 |
| Failure atomicity: on failure the object keeps its previous state | 76 |
| **Never** an empty `catch (...) {}` | 77 |

## lotus-ui threading model

- **One UI thread** owns the UI tree, runtime state and every recording of a frame. Only code on the UI thread may touch them.
- **A window's render thread** (macOS, ADR 0070) only replays the `Picture` the UI thread recorded, and owns the GPU context under the layer's lock. It never reads the tree or the state; what it fails at goes back to the UI thread as a `Fault`.
- **Virtual threads** run `Cmd`s (network, files, timers). Results return to the UI thread as messages and never touch state directly.
- The pure core (`update`, `view`, `layout`, `diff`) needs no locks because it shares no state.

## Concurrency rules

| Rule | Item | How |
|---|---|---|
| Synchronise shared mutable data, reads and writes alike | 78 | Best is **no sharing**: send immutable messages through a queue |
| Never call alien code (user callbacks) inside `synchronized` | 79 | Copy the listener list, call outside the lock |
| Executors instead of `new Thread` | 80 | `Executors.newVirtualThreadPerTaskExecutor()` |
| Concurrency utilities instead of `wait`/`notify` | 81 | `ConcurrentLinkedQueue`, `CompletableFuture`, `CountDownLatch` |
| Document thread safety in Javadoc | 82 | "immutable", "thread-safe", "UI thread only" |
| Lazy initialisation with care | 83 | Holder-class idiom for static fields |
| Never depend on the thread scheduler | 84 | No `Thread.yield`, no busy-waiting |

Virtual threads: do not hold `synchronized` around long I/O (it can pin the carrier thread on some JDK versions); use `ReentrantLock` when a lock must span I/O.

## Persistence (ch.12)

Never Java serialization (Item 85). Persist state as JSON or a self-defined binary format with a version number.

## Review checklist

- [ ] No empty catch, no swallowed cause.
- [ ] Error messages contain enough data to reproduce.
- [ ] No mutable object is reached from two threads except through a queue or a lock.
- [ ] User callbacks never run inside `synchronized`.
- [ ] Javadoc states which thread may call.
