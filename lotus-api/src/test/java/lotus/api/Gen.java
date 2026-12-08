package lotus.api;

import java.util.List;
import java.util.function.Function;
import lotus.motion.Spring;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

/** Shared jqwik generators for lotus.api values. */
final class Gen {

  private Gen() {}

  /** Edges on the 1/64 px grid, 0..{@link Insets#MAX}. */
  static Arbitrary<Float> gridEdges() {
    return Arbitraries.integers().between(0, (int) Insets.MAX * 64).map(i -> i / 64f);
  }

  /** Any finite non-negative float, including values far above {@link Insets#MAX}. */
  static Arbitrary<Float> anyEdges() {
    return Arbitraries.floats().between(0f, 1e9f);
  }

  static Arbitrary<Insets> insets(Arbitrary<Float> edges) {
    return Combinators.combine(edges, edges, edges, edges).as(Insets::new);
  }

  static Arbitrary<Color> colors() {
    return Arbitraries.integers().map(Color::new);
  }

  static Arbitrary<Style> styles() {
    var padding = insets(gridEdges()).injectNull(0.5);
    var gap = Arbitraries.integers().between(0, 1000).map(i -> (float) i).injectNull(0.5);
    var background = colors().injectNull(0.5);
    var radius = Arbitraries.integers().between(0, 64).map(i -> (float) i).injectNull(0.5);
    var align = Arbitraries.of(Align.class).injectNull(0.5);
    var color = colors().injectNull(0.5);
    var fontSize = Arbitraries.integers().between(1, 96).map(i -> (float) i).injectNull(0.5);
    var weight = Arbitraries.of(FontWeight.class).injectNull(0.5);
    var italic = Arbitraries.of(Boolean.TRUE, Boolean.FALSE).injectNull(0.5);
    return Combinators.combine(padding, gap, background, radius, align, color, fontSize, weight)
        .as((p, g, b, r, a, c, fs, fw) -> {
          var s = Style.empty();
          if (p != null) s = s.padding(p);
          if (g != null) s = s.gap(g);
          if (b != null) s = s.background(b);
          if (r != null) s = s.radius(r);
          if (a != null) s = s.align(a);
          if (c != null) s = s.color(c);
          if (fs != null) s = s.fontSize(fs);
          if (fw != null) s = s.fontWeight(fw);
          return s;
        })
        .flatMap(s -> italic.map(i -> i == null ? s : s.italic(i)));
  }

  /** Styles with every property, sizing included. */
  static Arbitrary<Style> fullStyles() {
    var side = Arbitraries.integers().between(0, 500).map(i -> (float) i).injectNull(0.5);
    var grow = Arbitraries.integers().between(0, 4).map(i -> (float) i).injectNull(0.5);
    return Combinators.combine(styles(), side, side, grow)
        .as((s, w, h, g) -> {
          var out = s;
          if (w != null) out = out.width(w);
          if (h != null) out = out.height(h);
          if (g != null) out = out.grow(g);
          return out;
        })
        .flatMap(s -> extras().map(s::combine));
  }

  /** Borders, shadows, text properties and scrolling, each set half the time. */
  static Arbitrary<Style> extras() {
    var border =
        Combinators.combine(Arbitraries.integers().between(0, 4), colors())
            .as((w, c) -> Border.of(w, c))
            .injectNull(0.5);
    var shadow =
        Combinators.combine(
                Arbitraries.integers().between(-8, 8),
                Arbitraries.integers().between(0, 30),
                colors())
            .as((y, blur, c) -> Shadow.of(y, blur, c))
            .injectNull(0.5);
    var lineHeight = Arbitraries.of(1.2f, 1.4f, 1.5f, 2f).injectNull(0.5);
    var spacing = Arbitraries.integers().between(-2, 4).map(i -> i * 0.5f).injectNull(0.5);
    var maxLines = Arbitraries.integers().between(1, 5).injectNull(0.5);
    var maxWidth = Arbitraries.integers().between(0, 800).map(i -> (float) i).injectNull(0.5);
    var family = Arbitraries.of("Recursive", "Cascadia Code", "Inter").injectNull(0.5);
    return Combinators.combine(border, shadow, lineHeight, spacing, maxLines, maxWidth, family)
        .as((b, sh, lh, ls, ml, mw, ff) -> {
          var s = Style.empty();
          if (b != null) s = s.border(b);
          if (sh != null) s = s.shadow(sh);
          if (lh != null) s = s.lineHeight(lh);
          if (ls != null) s = s.letterSpacing(ls);
          if (ml != null) s = s.maxLines(ml);
          if (mw != null) s = s.maxWidth(mw);
          if (ff != null) s = s.fontFamily(ff);
          return s;
        })
        .flatMap(s ->
            Arbitraries.of(ScrollAnchor.class)
                .injectNull(0.5)
                .map(anchor -> anchor == null ? s : s.scrollY(anchor)))
        .flatMap(s ->
            Arbitraries.of(Spring.smooth(), Spring.snappy())
                .injectNull(0.5)
                .map(spring -> spring == null ? s : s.transition(spring)))
        .flatMap(
            s -> Arbitraries.of(true, false).injectNull(0.5).map(c -> c == null ? s : s.clip(c)))
        .flatMap(s ->
            Arbitraries.of(true, false).injectNull(0.7).map(c -> c == null ? s : s.passThrough(c)))
        .flatMap(
            s -> Arbitraries.of(true, false).injectNull(0.7).map(c -> c == null ? s : s.noWrap(c)))
        .flatMap(s ->
            Arbitraries.of("link-1", "link-2")
                .injectNull(0.7)
                .map(g -> g == null ? s : s.hoverGroup(g)))
        .flatMap(s ->
            Arbitraries.integers()
                .between(0, 6)
                .injectNull(0.7)
                .map(r -> r == null ? s : s.giveUp(r)))
        .flatMap(
            s -> Arbitraries.of(true, false).injectNull(0.7).map(c -> c == null ? s : s.keepEnd(c)))
        .flatMap(s ->
            Arbitraries.of(0f, 0.5f, 1f).injectNull(0.7).map(o -> o == null ? s : s.opacity(o)))
        .flatMap(s -> offstages().injectNull(0.7).map(o -> o == null ? s : s.enter(o)))
        .flatMap(s -> offstages().injectNull(0.7).map(o -> o == null ? s : s.exit(o)))
        .flatMap(s ->
            Arbitraries.<Cycle>of(
                    new Cycle.Spin(0.8),
                    new Cycle.Pulse(0.4f, 1, 1.2),
                    new Cycle.Shimmer(Color.WHITE, 40, 1.5),
                    new Cycle.Frames(
                        List.of(new Drawing(16, 16, List.of()), new Drawing(16, 16, List.of())),
                        0.8))
                .injectNull(0.7)
                .map(c -> c == null ? s : s.cycle(c)))
        .flatMap(
            s -> Arbitraries.of(Cursor.class).injectNull(0.7).map(c -> c == null ? s : s.cursor(c)))
        .flatMap(s ->
            Arbitraries.of(true, false).injectNull(0.7).map(c -> c == null ? s : s.selectable(c)))
        .flatMap(
            s -> Arbitraries.of(true, false).injectNull(0.8).map(c -> c == null ? s : s.pans(c)))
        .flatMap(s -> hovers().injectNull(0.6).map(h -> h == null ? s : s.hover(h)))
        .flatMap(s -> hovers().injectNull(0.7).map(h -> h == null ? s : s.active(h)))
        .flatMap(s -> accesses().injectNull(0.6).map(a -> a == null ? s : s.access(a)));
  }

  /** What a reader is told, each property set or not. */
  static Arbitrary<Access> accesses() {
    var role = Arbitraries.of(Role.class).injectNull(0.5);
    var text = Arbitraries.of("Save", "Open file", " padded ", "", "x").injectNull(0.5);
    var checked = Arbitraries.of(Access.Checked.class).injectNull(0.6);
    var flag = Arbitraries.of(true, false).injectNull(0.6);
    var level = Arbitraries.integers().between(1, 6).injectNull(0.6);
    var live = Arbitraries.of(Access.Politeness.class).injectNull(0.7);
    return Combinators.combine(role, text, text, text, checked, flag, flag, flag)
        .as((r, l, d, v, c, e, sel, dis) -> {
          var a = Access.empty();
          if (r != null) a = a.role(r);
          if (l != null) a = a.label(l);
          if (d != null) a = a.description(d);
          if (v != null) a = a.value(v);
          if (c != null) a = a.checked(c);
          if (e != null) a = a.expanded(e);
          if (sel != null) a = a.selected(sel);
          if (dis != null) a = a.disabled(dis);
          return a;
        })
        .flatMap(a ->
            Combinators.combine(level, live, flag)
                .as((lv, li, h) -> {
                  var b = a;
                  if (lv != null) b = b.level(lv);
                  if (li != null) b = b.live(li);
                  if (h != null) b = b.hidden(h);
                  return b;
                }));
  }

  /** A few ways to come in or go out. */
  static Arbitrary<Offstage> offstages() {
    return Arbitraries.of(
        Offstage.fade(Spring.smooth()),
        Offstage.fade(Spring.snappy()).shifted(0, 4),
        Offstage.fade(Spring.smooth()).scaled(0.96f));
  }

  /** Small hover styles: a background, a colour or a border. */
  static Arbitrary<Style> hovers() {
    return Arbitraries.oneOf(
        colors().map(c -> Style.empty().background(c)),
        colors().map(c -> Style.empty().color(c)),
        colors().map(c -> Style.empty().border(Border.of(1, c))));
  }

  /** A fixed pool of leaf commands, so equality by identity of their functions is meaningful. */
  static final List<Cmd.Leaf<String>> LEAVES =
      List.of(
          new Cmd.Perform<Integer, String>(() -> 1, r -> "a" + r),
          new Cmd.Perform<Integer, String>(() -> 2, r -> "b" + r),
          new Cmd.Perform<String, String>(() -> "x", r -> "c" + r),
          new Cmd.Perform<Long, String>(() -> 3L, r -> "d" + r),
          new Cmd.Perform<Boolean, String>(() -> true, r -> "e" + r),
          new Cmd.Stream<String>(emit -> emit.accept("f"), r -> "g" + r));

  /** Every shape of command: none, one leaf, or a batch. */
  static Arbitrary<Cmd<String>> cmds() {
    return Arbitraries.of(LEAVES)
        .list()
        .ofMaxSize(4)
        .map(leaves ->
            switch (leaves.size()) {
              case 0 -> Cmd.none();
              case 1 -> leaves.getFirst();
              default -> new Cmd.Batch<>(leaves);
            });
  }

  static Arbitrary<Result<Integer>> results() {
    return Arbitraries.oneOf(
        Arbitraries.integers().map(Result::ok),
        Arbitraries.strings().alpha().ofMaxLength(8).map(Result::err));
  }

  static Arbitrary<Function<Integer, Integer>> intFunctions() {
    return Arbitraries.of(List.of(x -> x + 1, x -> x * 2, x -> x - 3, x -> -x, x -> x / 3));
  }

  static Arbitrary<Function<Integer, Result<Integer>>> resultFunctions() {
    return Arbitraries.of(
        List.of(
            x -> Result.ok(x + 1),
            x -> x % 2 == 0 ? Result.ok(x / 2) : Result.err("odd " + x),
            x -> Result.err("never"),
            x -> x > 0 ? Result.ok(x) : Result.err("not positive")));
  }
}
