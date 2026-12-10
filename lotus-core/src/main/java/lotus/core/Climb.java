package lotus.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Rope;
import lotus.api.SelectionRanges;
import lotus.api.TextRange;

/**
 * Expand Selection and Shrink Selection, a pure state machine over an editor's selections. For each
 * selection it keeps the chain of ranges it grew through, from the selection it started from
 * outwards, so a further expand walks up the chain and asks nothing, and a shrink walks back down
 * to the very selection it started from, caret and direction included.
 *
 * <p>The chain holds while the editor shows the text and the selections it left: any edit or caret
 * move makes them differ, and the next expand starts again. A chain's ranges come from the
 * program's {@link SelectionRanges} (a language server's), each kept only if it holds the range
 * before it and is larger, and grow on by {@link Structural#grow} past the last one; with no
 * answer, or no program to ask, they come from {@link Structural#grow} alone.
 *
 * <p>Laws ({@code ClimbLawsTest}): every selection after an expand holds the one before it;
 * shrinking as many times as one expanded gives back the selections expanding started from,
 * whatever ranges the answer held; an answer to another question, or to a question whose text or
 * selections changed since, changes nothing.
 */
public final class Climb {

  private Climb() {}

  /** How long, in seconds, an expand waits for the program's answer before it grows by itself. */
  static final double WAIT = 1.0;

  /** Where Expand Selection is. */
  public sealed interface State permits Idle, Asking, Climbing {}

  /** No chain: the next expand starts one. */
  record Idle() implements State {}

  /** The state of an editor that never expanded. */
  static final State IDLE = new Idle();

  /**
   * Waiting for the program's answer to {@code ask}, asked at {@code since} about {@code from} in
   * {@code text}.
   */
  record Asking(Rope text, Selections from, SelectionRanges.Ask ask, double since)
      implements State {
    Asking {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(from, "from");
      Objects.requireNonNull(ask, "ask");
    }
  }

  /** Climbing: in {@code text}, the selections it left are {@code selected}, one chain for each. */
  record Climbing(Rope text, Selections selected, List<Chain> chains) implements State {
    Climbing {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(selected, "selected");
      chains = List.copyOf(chains);
    }
  }

  /**
   * One selection's chain.
   *
   * @param origin the selection it started from
   * @param levels the ranges it grew through, the first {@code origin}'s own, each holding the one
   *     before it and larger
   * @param at the level it is at
   */
  record Chain(Selections.Range origin, List<TextRange> levels, int at) {
    Chain {
      levels = List.copyOf(levels);
      Objects.checkIndex(at, levels.size());
    }

    /** The selection at its level: the origin itself at the bottom, else forwards. */
    Selections.Range current() {
      if (at == 0) {
        return origin;
      }
      var r = levels.get(at);
      return new Selections.Range(r.start(), r.end());
    }

    /** One level up, grown by {@link Structural#grow} past the last; the same at the top. */
    Chain up(Rope text) {
      if (at + 1 < levels.size()) {
        return new Chain(origin, levels, at + 1);
      }
      var top = levels.get(at);
      var next = Structural.grow(text, top);
      if (next.equals(top)) {
        return this;
      }
      var more = new ArrayList<>(levels);
      more.add(next);
      return new Chain(origin, more, at + 1);
    }

    /** One level down; the same at the bottom. */
    Chain down() {
      return at == 0 ? this : new Chain(origin, levels, at - 1);
    }

    static Chain of(Selections.Range origin) {
      return new Chain(origin, List.of(new TextRange(origin.start(), origin.end())), 0);
    }

    /**
     * A chain from {@code origin} through those of {@code ranges} that each hold the one before and
     * are larger, smallest first, within a text of {@code length}.
     */
    static Chain of(Selections.Range origin, List<TextRange> ranges, int length) {
      var sorted = new ArrayList<>(ranges);
      sorted.sort(Comparator.comparingInt(TextRange::length));
      var levels = new ArrayList<TextRange>();
      var last = new TextRange(origin.start(), origin.end());
      levels.add(last);
      for (var r : sorted) {
        if (r.end() <= length
            && r.start() <= last.start()
            && r.end() >= last.end()
            && r.length() > last.length()) {
          levels.add(r);
          last = r;
        }
      }
      return new Chain(origin, levels, 0);
    }
  }

  /**
   * What a step did.
   *
   * @param state the state after it
   * @param select the selections to show, when they change
   * @param ask the question to send the program, when there is one
   */
  record Step(State state, Optional<Selections> select, Optional<SelectionRanges.Ask> ask) {
    static Step stay(State state) {
      return new Step(state, Optional.empty(), Optional.empty());
    }
  }

  /** Whether {@code state} is a chain for {@code selections} in {@code text}. */
  static boolean holds(State state, Rope text, Selections selections) {
    return switch (state) {
      case Idle _ -> false;
      case Asking a -> same(a.text(), text) && a.from().equals(selections);
      case Climbing c -> same(c.text(), text) && c.selected().equals(selections);
    };
  }

  private static boolean same(Rope a, Rope b) {
    return a == b || a.equals(b);
  }

  /**
   * Expand Selection on {@code selections} in {@code text} at {@code now}: up the chain when it
   * holds; else, when {@code asks}, a question to the program (once, then nothing until it answers
   * or {@link #WAIT} passes); else, or after that wait, each selection grown by {@link
   * Structural#grow}.
   */
  static Step expand(State state, Rope text, Selections selections, boolean asks, double now) {
    if (state instanceof Climbing c && holds(c, text, selections)) {
      return climbed(text, selections, c.chains(), up(c.chains(), text));
    }
    boolean waited = state instanceof Asking a && holds(a, text, selections);
    if (waited && now - ((Asking) state).since() < WAIT) {
      return Step.stay(state);
    }
    if (asks && !waited) {
      var at = new ArrayList<Integer>(selections.ranges().size());
      for (var r : selections.ranges()) {
        at.add(r.start());
      }
      var ask = new SelectionRanges.Ask(text, at);
      return new Step(new Asking(text, selections, ask, now), Optional.empty(), Optional.of(ask));
    }
    var chains = new ArrayList<Chain>(selections.ranges().size());
    for (var r : selections.ranges()) {
      chains.add(Chain.of(r));
    }
    return climbed(text, selections, chains, up(chains, text));
  }

  /**
   * The program's {@code answer}: when it answers the question {@code state} waits for, and the
   * text and selections are still those it asked about, each selection grows one step through its
   * chain; else nothing changes.
   */
  static Step answered(State state, Rope text, Selections selections, SelectionRanges answer) {
    if (!(state instanceof Asking a)
        || !holds(a, text, selections)
        || !a.ask().equals(answer.ask())) {
      return Step.stay(state);
    }
    var chains = new ArrayList<Chain>(selections.ranges().size());
    for (int i = 0; i < selections.ranges().size(); i++) {
      var given = i < answer.chains().size() ? answer.chains().get(i) : List.<TextRange>of();
      chains.add(Chain.of(selections.ranges().get(i), given, text.length()));
    }
    return climbed(text, selections, chains, up(chains, text));
  }

  /** Shrink Selection: down the chain when it holds and is above its bottom; else nothing. */
  static Step shrink(State state, Rope text, Selections selections) {
    if (!(state instanceof Climbing c) || !holds(c, text, selections)) {
      return Step.stay(state);
    }
    var down = new ArrayList<Chain>(c.chains().size());
    for (var chain : c.chains()) {
      down.add(chain.down());
    }
    return climbed(text, selections, c.chains(), down);
  }

  private static List<Chain> up(List<Chain> chains, Rope text) {
    var out = new ArrayList<Chain>(chains.size());
    for (var chain : chains) {
      out.add(chain.up(text));
    }
    return out;
  }

  /**
   * The step from {@code was} to {@code now}: the selections at the chains' levels, the primary
   * where it was. Selections that meet are made one, and then the chains no longer match them one
   * for one: they are dropped.
   */
  private static Step climbed(Rope text, Selections selections, List<Chain> was, List<Chain> now) {
    if (now.equals(was)) {
      return Step.stay(new Climbing(text, selections, now));
    }
    var ranges = new ArrayList<Selections.Range>(now.size());
    for (var chain : now) {
      ranges.add(chain.current());
    }
    var next = Selections.of(ranges, selections.primary());
    State state = next.ranges().size() == now.size() ? new Climbing(text, next, now) : IDLE;
    return new Step(state, Optional.of(next), Optional.empty());
  }
}
