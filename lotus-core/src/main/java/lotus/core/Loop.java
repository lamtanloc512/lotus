package lotus.core;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import lotus.api.Cmd;
import lotus.api.Fault;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Result;
import lotus.api.Ui;

/**
 * The Model-Update-View loop every host runs, with or without a window.
 *
 * <p>One {@link #frame()}:
 *
 * <ol>
 *   <li>apply every message queued before the frame began, in order, through {@code update}; two in
 *       a row that the program joins ({@link Program#joins}) are applied as the one it joins them
 *       into, so pieces of a stream that came within one frame are one step;
 *   <li>start the commands those updates returned;
 *   <li>render and lay out the new state, the layout taking over what the last one found for the
 *       nodes the new tree shares with it ({@link Layout#measure(Node, Size, TextMeasurer,
 *       Measured)}).
 * </ol>
 *
 * A frame with no queued message does nothing: an idle host does no work. Nor does a frame whose
 * messages all give back the same state (the same instance): the view would be the same.
 *
 * <p>Commands run in one of two ways, chosen at creation:
 *
 * <ul>
 *   <li>{@link #inline}: on the calling thread during the frame, their messages queued for the next
 *       frame. Deterministic: for tests, agents and the headless host.
 *   <li>{@link #background}: each on its own virtual thread; when one finishes its message is
 *       queued and {@code wake} is called (from that thread), so the host can schedule a frame.
 * </ul>
 *
 * A command that throws an exception produces a {@link Result.Err} carrying the exception's
 * message.
 *
 * <p>Nothing that throws stops the loop. A message whose {@code update} throws changes nothing (the
 * state before it stays) and its work is not started; a view or layout that throws leaves the last
 * good tree in place (a plain error tree if there was none yet), and the next state is drawn as
 * usual; a command or stream that throws past its {@code Result} (an {@link Error}, its outcome
 * turned into a message, a null message) ends with nothing sent. Each of these becomes a {@link
 * Fault} that the host takes with {@link #faults()}, logs, and may hand the program with {@link
 * #tell}.
 *
 * <p>Engine (OOP): owns the state, the queue and, in background mode, an executor; close it when
 * done. {@link #send} may be called from any thread; everything else only from the host's UI
 * thread.
 *
 * @param <S> the state type
 * @param <M> the message type
 */
public final class Loop<S, M> implements AutoCloseable {

  private final Program<S, M> program;
  private final TextMeasurer text;
  private final ConcurrentLinkedQueue<M> queue = new ConcurrentLinkedQueue<>();
  private final ExecutorService executor; // null when commands run inline
  private final Runnable wake;
  private final PriorityQueue<Timer<M>> timers = new PriorityQueue<>(); // inline mode only
  private double clock; // inline mode: virtual seconds, moved by advance()
  private long timersMade;
  private S state;
  private Size viewport;
  private Measured<M> measured;
  private Binds.Table binds = Binds.Table.EMPTY; // what the last view's binds drew, by place

  /** The last tree the view gave, laid out again when the windows move past what it placed. */
  private Node<M> tree;

  private Windows windows = Windows.NONE;
  private final ConcurrentLinkedQueue<Fault> faults = new ConcurrentLinkedQueue<>();
  private final Set<Object> telling = Collections.newSetFromMap(new IdentityHashMap<>());
  private final Set<Fault> quiet = Collections.newSetFromMap(new IdentityHashMap<>());
  private volatile Probe probe = Probe.NONE;
  private String last = "init";
  private volatile Fault stale;
  private Announcement announcement = Announcement.NONE;
  private Consumer<String> copier = text -> {};

  private Loop(
      Program<S, M> program,
      Size viewport,
      TextMeasurer text,
      ExecutorService executor,
      Runnable wake) {
    this.program = Objects.requireNonNull(program, "program");
    this.viewport = Objects.requireNonNull(viewport, "viewport");
    this.text = Objects.requireNonNull(text, "text");
    this.executor = executor;
    this.wake = wake;
    this.state = program.init();
    start(program.initCmd());
    this.measured = draw().orElseGet(() -> surface(stale, viewport, text));
  }

  /** A loop whose commands run on the calling thread during {@link #frame()}. */
  public static <S, M> Loop<S, M> inline(Program<S, M> program, Size viewport, TextMeasurer text) {
    return new Loop<>(program, viewport, text, null, () -> {});
  }

  /**
   * A loop whose commands run on virtual threads; {@code wake} runs on a command's thread once its
   * message is queued.
   */
  public static <S, M> Loop<S, M> background(
      Program<S, M> program, Size viewport, TextMeasurer text, Runnable wake) {
    return new Loop<>(
        program,
        viewport,
        text,
        Executors.newVirtualThreadPerTaskExecutor(),
        Objects.requireNonNull(wake, "wake"));
  }

  /** The current state. */
  public S state() {
    return state;
  }

  /** The placed tree for the current state and viewport. */
  public Measured<M> measured() {
    return measured;
  }

  /**
   * Has {@code copier} put the text of each {@link Cmd#copy} on the system clipboard, on the UI
   * thread as the command starts; a loop with none drops them. Set by the host.
   */
  public void onCopy(Consumer<String> copier) {
    this.copier = Objects.requireNonNull(copier, "copier");
  }

  /**
   * The last thing the program had screen readers say ({@link Cmd#announce}), or {@link
   * Announcement#NONE}. UI thread only.
   */
  public Announcement announcement() {
    return announcement;
  }

  /** The viewport the tree is laid out in. */
  public Size viewport() {
    return viewport;
  }

  /** Messages waiting for the next frame. */
  public int pending() {
    return queue.size();
  }

  /** The next message {@link #frame()} would apply, if any. */
  public Optional<M> peek() {
    return Optional.ofNullable(queue.peek());
  }

  /**
   * The faults since the last call, oldest first; each is taken once. The host logs them and hands
   * the program the ones worth telling with {@link #tell}. Safe from any thread.
   */
  public List<Fault> faults() {
    var out = new ArrayList<Fault>();
    for (Fault f; (f = faults.poll()) != null; ) {
      out.add(f);
    }
    return out;
  }

  /**
   * Queues the message the program makes of {@code fault} ({@link Program#withFaults}), if it wants
   * one and the fault was not thrown handling such a message. UI thread only.
   */
  public void tell(Fault fault) {
    if (quiet.remove(fault)) {
      return;
    }
    Optional<M> told;
    try {
      told = program.told(fault);
    } catch (RuntimeException e) {
      faults.add(Fault.of(Fault.Phase.UPDATE, "faults", e));
      return;
    }
    told.ifPresent(m -> {
      telling.add(m);
      queue.add(m);
    });
  }

  /**
   * Reports each phase of every frame, and each command's time, to {@code probe}. UI thread only.
   */
  public void probe(Probe probe) {
    this.probe = Objects.requireNonNull(probe, "probe");
  }

  /** Queues {@code message} for the next frame. Safe from any thread. */
  public void send(M message) {
    queue.add(Objects.requireNonNull(message, "message"));
  }

  /**
   * Lays the last tree out again, without running the view, when its windowed columns ({@link
   * lotus.api.Style#windowed}) did not give boxes to every child {@code windows} shows; later
   * frames are laid out for {@code windows} too. The host calls it after each step of the {@link
   * Interaction} machine with {@link Interaction#windows}, and refreshes the machine when it
   * returns {@code true}. UI thread only.
   *
   * @return whether the tree was laid out again
   */
  public boolean window(Windows windows) {
    this.windows = Objects.requireNonNull(windows, "windows");
    if (tree == null || stale != null || measured.covers(windows)) {
      return false;
    }
    probe.begin("layout", "window");
    try {
      measured = Layout.measure(tree, viewport, text, measured, windows);
      return true;
    } catch (RuntimeException | Error e) {
      failed(Fault.of(Fault.Phase.LAYOUT, "window", e));
      return false;
    } finally {
      probe.end();
    }
  }

  /** Lays the current state out again in {@code size}, now. */
  public void resize(Size size) {
    if (!Objects.requireNonNull(size, "size").equals(viewport)) {
      viewport = size;
      draw().ifPresent(m -> measured = m);
    }
  }

  /**
   * Runs one frame; see the class description.
   *
   * @return {@code true} if a message changed the state (or failed) and the tree was laid out
   *     again; a frame whose messages all gave back the same state draws nothing new, since the
   *     view is a function of the state
   */
  public boolean frame() {
    int n = queue.size();
    if (n == 0) {
      return false;
    }
    Cmd<M> work = Cmd.none();
    var before = state;
    boolean failed = false;
    for (int i = 0; i < n; i++) {
      var message = queue.poll();
      while (i + 1 < n) {
        var joined = join(message, queue.peek());
        if (joined.isEmpty()) {
          break;
        }
        queue.poll();
        i++;
        message = joined.get();
      }
      boolean fromFault = telling.remove(message);
      last = Fault.nameOf(message);
      probe.begin("update", last);
      try {
        var next = program.step(state, message);
        state = next.state();
        work = work.combine(next.cmd());
      } catch (RuntimeException
          | Error e) { // the state before the message stays; its work never starts
        var fault = Fault.of(Fault.Phase.UPDATE, last, e);
        if (fromFault) {
          quiet.add(fault);
        }
        faults.add(fault);
        failed = true;
      } finally {
        probe.end();
      }
    }
    start(work);
    if (state == before && !failed && stale == null) {
      return false;
    }
    draw().ifPresent(m -> measured = m);
    return true;
  }

  /**
   * The one message that does what {@code first} then {@code second} do, if the program has one;
   * never for a message that tells of a fault. A join that throws joins nothing.
   */
  private Optional<M> join(M first, M second) {
    if (second == null || telling.contains(first) || telling.contains(second)) {
      return Optional.empty();
    }
    try {
      return program.joined(first, second);
    } catch (RuntimeException | Error e) {
      faults.add(Fault.of(Fault.Phase.UPDATE, Fault.nameOf(first), e));
      return Optional.empty();
    }
  }

  /**
   * The fault that keeps the current state from being shown (its view or layout threw, so the tree
   * is an older state's), or nothing when the tree is the current state's.
   */
  public Optional<Fault> stale() {
    return Optional.ofNullable(stale);
  }

  /** The current state laid out, or nothing (and a fault) if its view or layout throws. */
  private Optional<Measured<M>> draw() {
    Node<M> tree;
    probe.begin("view", last);
    try {
      var resolved = Binds.resolve(program.render(state), binds);
      tree = resolved.tree();
      binds = resolved.table();
    } catch (RuntimeException | Error e) {
      return failed(Fault.of(Fault.Phase.VIEW, last, e));
    } finally {
      probe.end();
    }
    probe.begin("layout", last);
    try {
      var laid = Layout.measure(tree, viewport, text, measured, windows);
      stale = null;
      this.tree = tree;
      return Optional.of(laid);
    } catch (RuntimeException | Error e) {
      return failed(Fault.of(Fault.Phase.LAYOUT, last, e));
    } finally {
      probe.end();
    }
  }

  private Optional<Measured<M>> failed(Fault fault) {
    faults.add(fault);
    stale = fault;
    return Optional.empty();
  }

  /**
   * What a host draws when it has nothing good to draw (the first view failed, or drawing itself
   * fails): the fault in plain text, in {@code size}.
   */
  public static <M> Measured<M> surface(Fault fault, Size size, TextMeasurer text) {
    Ui<M> ui = Ui.of();
    return Layout.measure(
        ui.column(
                ui.text("This window could not be drawn."),
                ui.text(fault == null ? "" : fault.summary()),
                ui.text("The details are in the log."))
            .gap(8)
            .padding(24),
        size,
        text);
  }

  /** Stops accepting command results and shuts the command threads down. */
  @Override
  public void close() {
    if (executor != null) {
      executor.shutdownNow();
    }
  }

  /** A delayed message waiting for the virtual clock, in order of time, then of creation. */
  private record Timer<M>(double due, long order, M message) implements Comparable<Timer<M>> {
    @Override
    public int compareTo(Timer<M> o) {
      return due != o.due ? Double.compare(due, o.due) : Long.compare(order, o.order);
    }
  }

  /**
   * Moves an inline loop's virtual clock on by {@code time}, queuing the delayed messages that come
   * due, in order. Background loops keep real time and ignore this.
   */
  public void advance(Duration time) {
    clock += time.toNanos() / 1e9;
    while (!timers.isEmpty() && timers.peek().due() <= clock + 1e-9) {
      queue.add(timers.poll().message());
    }
  }

  private void start(Cmd<M> cmd) {
    for (var leaf : cmd.leaves()) {
      if (leaf instanceof Cmd.Announce<M>(var text, var how)) {
        announcement = announcement.then(text, how);
        continue;
      }
      if (leaf instanceof Cmd.Copy<M>(var text)) {
        copier.accept(text);
        continue;
      }
      if (leaf instanceof Cmd.After<M>(var delay, var message)) {
        if (executor == null) {
          timers.add(new Timer<>(clock + delay.toNanos() / 1e9, timersMade++, message));
        } else {
          executor.execute(() -> {
            try {
              Thread.sleep(delay);
              queue.add(message);
              wake.run();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt(); // the loop is closing
            }
          });
        }
        continue;
      }
      if (executor == null) {
        guarded(leaf, queue::add);
      } else {
        executor.execute(() ->
            guarded(
                leaf,
                m -> {
                  queue.add(m);
                  wake.run();
                }));
      }
    }
  }

  /** Runs one leaf; whatever escapes it becomes a fault, and the host is woken to take it. */
  private void guarded(Cmd.Leaf<M> leaf, Consumer<M> out) {
    try {
      run(leaf, out, probe);
    } catch (RuntimeException | Error e) {
      faults.add(
          Fault.of(
              Fault.Phase.COMMAND,
              leaf instanceof Cmd.Perform<?, M> p
                  ? Fault.nameOf(p.work())
                  : leaf instanceof Cmd.Stream<M> st ? Fault.nameOf(st.work()) : Fault.nameOf(leaf),
              e));
      wake.run();
    }
  }

  /** Runs one leaf, handing each message it produces to {@code out}, in order. */
  private static <M> void run(Cmd.Leaf<M> leaf, Consumer<M> out, Probe probe) {
    switch (leaf) {
      case Cmd.Perform<?, M> p -> {
        long began = System.nanoTime();
        var message = perform(p);
        probe.command(Fault.nameOf(message), System.nanoTime() - began);
        out.accept(message);
      }
      case Cmd.After<M> _ -> throw new IllegalStateException("delays are started by start()");
      case Cmd.Announce<M> _ ->
          throw new IllegalStateException("announcements are kept by start()");
      case Cmd.Copy<M> _ -> throw new IllegalStateException("copies are made by start()");
      case Cmd.Stream<M>(var work, var done) -> {
        Result<Void> outcome;
        try {
          work.run(m -> out.accept(Objects.requireNonNull(m, "a stream emitted a null message")));
          outcome = Result.ok(null);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          outcome = Result.err("interrupted");
        } catch (Exception e) {
          outcome =
              Result.err(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
        out.accept(
            Objects.requireNonNull(done.apply(outcome), "a stream's end produced a null message"));
      }
    }
  }

  private static <T, M> M perform(Cmd.Perform<T, M> p) {
    Result<T> outcome;
    try {
      outcome = Result.ok(p.work().call());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      outcome = Result.err("interrupted");
    } catch (Exception e) {
      outcome = Result.err(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
    }
    return Objects.requireNonNull(p.toMessage().apply(outcome), "command produced a null message");
  }
}
