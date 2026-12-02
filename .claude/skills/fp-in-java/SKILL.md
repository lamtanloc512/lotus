---
name: fp-in-java
description: Functional programming in Java 25 for lotus-ui, distilled from Functional Programming in Scala (the Red Book) parts 1 and 4. Use when writing ADTs, pure functions, Result/Option, error handling without exceptions, laziness, pure state, effects as data (Cmd), or the Model-Update-View loop. Keywords - pure function, referential transparency, ADT, sealed record, Result, Optional, immutability, lazy, State, Cmd, effect, update view.
---

# FP in Java (Red Book parts 1 and 4)

> Vietnamese reader copy: [SKILL.vi.md](SKILL.vi.md). Keep both in sync in the same commit.

A program = pure functions + descriptions of effects as data. Effects run only in the shell.

## 1. Pure functions (ch.1)

An expression is **referentially transparent** if replacing it with its value does not change the program.

A pure function in lotus-ui:
- Never reads or writes mutable `static` fields, reads the clock, draws random numbers, logs or does I/O.
- Never mutates its arguments; returns new values.
- Same input always gives the same output.

`update`, `view`, `layout`, `diff` and `measure` **must** be pure. If they need time or randomness, pass it in as a parameter or request it through a `Cmd`.

## 2. Follow the types (ch.2)

Write the signature first; the more general the signature, the fewer wrong implementations exist. Use the standard `Function`, `BiFunction`, `Supplier`, `UnaryOperator` (Effective Java Item 44).

## 3. ADTs and immutable structures (ch.3)

ADT = `sealed interface` + `record` (syntax details in `java-types-generics`). A new tree **shares** unchanged branches with the old one; records are immutable so sharing is safe, and `diff` can skip a branch when `old == new`.

Fold is the universal loop: write `fold` once for the tree, then build `count`, `find`, `collect` on top of it.

## 4. Errors as values (ch.4)

```java
public sealed interface Result<T> {
    record Ok<T>(T value) implements Result<T> {}
    record Err<T>(String message) implements Result<T> {}

    static <T> Result<T> ok(T value)          { return new Ok<>(value); }
    static <T> Result<T> err(String message)  { return new Err<>(message); }

    default <R> Result<R> map(Function<? super T, ? extends R> f) {
        return switch (this) {
            case Ok<T>(var v)  -> ok(f.apply(v));
            case Err<T>(var m) -> err(m);
        };
    }
    default <R> Result<R> flatMap(Function<? super T, ? extends Result<? extends R>> f) {
        return switch (this) {
            case Ok<T>(var v)  -> narrow(f.apply(v));
            case Err<T>(var m) -> err(m);
        };
    }
    @SuppressWarnings("unchecked") // Result is immutable and only produces T, so the upcast is safe
    private static <R> Result<R> narrow(Result<? extends R> r) { return (Result<R>) r; }
}
```
- `Optional<T>`: only when "absent" needs no reason, and only as a return type.
- `Result<T>`: when the failure needs a reason.
- Collecting **many** independent errors (form validation): use an applicative, see `fp-algebraic-design`.

## 5. Laziness (ch.5)

Separate *description* from *execution*. Use `Supplier<T>` or `Stream` for possibly infinite sequences. In lotus-ui: virtualised lists build nodes only for what is on screen.

## 6. Pure state (ch.6)

State is never mutated, only replaced. Two forms (see `ui-architecture` §1):
```java
s -> s.withCount(s.count() + 1)                       // small apps: Update<S>, an S -> S function
static Next<Model, Msg> update(Model m, Msg msg)       // large apps: (S, M) -> Next<S, M>
```
Modes and phases (hover delay, drag, retries) are state machines with a pure `step`: see `ui-architecture` §4.
Randomness threads its seed through state: `record Rng(long seed) { Pair<Integer, Rng> next() }`.

## 7. Effects as data (ch.13)

```java
// Next<S, M>(S state, Cmd<M> cmd): update returns both
static Next<Model, Msg> update(Model m, Msg msg) {
    return switch (msg) {
        case Load l   -> Next.of(m.loading(), Cmd.perform(() -> http.get(l.url()), Loaded::new));
        case Loaded r -> Next.of(m.withData(r.body()));   // Loaded(Result<String> body)
    };
}
```
`update` only **describes** commands; the runtime (the OOP shell) runs them on virtual threads and sends results back as `Msg`.

## 8. Local mutation (ch.14)

Mutating inside a function (buffers, `StringBuilder`, scratch arrays) is allowed **if** no reference escapes. From outside the function is still pure. This is how the renderer and layout stay fast without breaking the FP core.

## 9. Event streams (ch.15)

Mouse, keyboard and resize events are streams of values; process them with pure `(State, Event) -> State` functions that fold them into messages before they reach `update`.

## Do not

- Do not build abstract `Monad<F>` or `Functor<F>`: Java has no higher-kinded types.
- Do not chain hard-to-read nested streams: a clear `for` loop is better (Effective Java Item 45).
- Do not pull a heavy FP library (Vavr) into the core; a few small hand-written types are enough.

## Review checklist

- [ ] `update`, `view`, `layout`, `diff` do no I/O, read no clock, mutate no argument.
- [ ] Domain errors are `Result`, not exceptions.
- [ ] Every `Cmd` is executed by the runtime and nowhere else.
- [ ] Any mutation stays inside the function or object that owns it.
