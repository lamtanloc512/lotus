package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lotus.api.Color;
import lotus.api.Drawing;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Laws of reading, laying out and drawing Mermaid Gantt and pie charts. */
class MermaidChartsLawsTest {

    private static final Mermaid.Palette PALETTE = new Mermaid.Palette(Color.rgb(0, 0, 0), Color.rgb(200, 220, 255),
            Color.rgb(40, 80, 200), Color.rgb(90, 90, 90), Color.rgb(255, 255, 255), Color.rgb(200, 200, 200),
            Color.rgb(240, 240, 240), Color.rgb(255, 240, 200), Color.rgb(200, 150, 0), Color.rgb(200, 30, 30),
            List.of(Color.rgb(40, 80, 200), Color.rgb(30, 160, 60), Color.rgb(200, 160, 0)));

    private static final long DAY = MermaidGantt.DAY;

    // ---- pie charts ------------------------------------------------------------------------------------------------

    /** A pie as written: a title, whether it shows its data, its slices. */
    record Written(String title, boolean showData, List<MermaidPie.Slice> slices) {
        String text() {
            var out = new StringBuilder("pie" + (showData ? " showData" : ""));
            out.append(title.isEmpty() ? "\n" : " title " + title + "\n");
            for (var s : slices) {
                out.append("    \"").append(s.label()).append("\" : ").append(MermaidPie.number(s.value()))
                        .append('\n');
            }
            return out.toString();
        }
    }

    @Provide
    Arbitrary<Written> pies() {
        var label = Arbitraries.strings().withCharRange('a', 'z').withChars(' ', '-', '&').ofMinLength(1)
                .ofMaxLength(16).map(String::strip).filter(s -> !s.isEmpty());
        var value = Arbitraries.integers().between(1, 100_000).map(i -> i / 100.0);
        var slice = Combinators.combine(label, value).as(MermaidPie.Slice::new);
        var title = Arbitraries.of("", "Pets adopted", "Where the time goes");
        return Combinators.combine(title, Arbitraries.of(true, false), slice.list().ofMinSize(1).ofMaxSize(14))
                .as(Written::new);
    }

    @Property
    void aWrittenPieReadsBackItsTitleDataAndSlices(@ForAll("pies") Written w) {
        assertThat(Mermaid.parse(w.text())).isEqualTo(new MermaidPie.Pie(w.title(), w.showData(), w.slices()));
    }

    @Property
    void slicesFollowOneAnotherAroundTheCircleEachAsLargeAsItsShare(@ForAll("pies") Written w) {
        var pie = (MermaidPie.Pie) Mermaid.parse(w.text());
        var turns = MermaidPie.turns(pie);
        assertThat(turns).hasSameSizeAs(pie.slices());
        assertThat(turns.getFirst().from()).isZero();
        assertThat(turns.getLast().to()).isEqualTo(1);
        for (int i = 0; i < turns.size(); i++) {
            if (i > 0) {
                assertThat(turns.get(i).from()).isEqualTo(turns.get(i - 1).to());
            }
            assertThat(turns.get(i).to() - turns.get(i).from())
                    .isCloseTo(pie.slices().get(i).value() / pie.total(), within(1e-9));
        }
    }

    @Property
    void theLegendHasARowPerSliceInsideTheDrawingBesideThePie(@ForAll("pies") Written w) {
        var pie = (MermaidPie.Pie) Mermaid.parse(w.text());
        var laid = MermaidPie.layout(pie);
        var drawing = MermaidPie.draw(pie, PALETTE);
        assertThat(laid.rows()).hasSameSizeAs(pie.slices());
        assertThat(laid.cx() - MermaidPie.RADIUS).isGreaterThanOrEqualTo(0);
        assertThat(laid.cy() + MermaidPie.RADIUS).isLessThanOrEqualTo(drawing.height());
        for (int i = 0; i < laid.rows().size(); i++) {
            var row = laid.rows().get(i);
            assertThat(row.x()).isGreaterThan(laid.cx() + MermaidPie.RADIUS);
            assertThat(row.x() + row.w()).isLessThanOrEqualTo(drawing.width());
            assertThat(row.y()).isGreaterThanOrEqualTo(0);
            assertThat(row.y() + row.h()).isLessThanOrEqualTo(drawing.height());
            if (i > 0) {
                assertThat(row.y()).isGreaterThanOrEqualTo(laid.rows().get(i - 1).y() + laid.rows().get(i - 1).h());
            }
        }
        var legends = labels(drawing).stream().map(Drawing.Label::text).toList();
        for (var s : pie.slices()) {
            assertThat(legends).contains(MermaidPie.legend(pie, s));
        }
    }

    @Example
    void piesReadEveryPartMermaidWrites() {
        var pie = (MermaidPie.Pie) Mermaid.parse("""
                pie
                    title Key elements
                    accDescr {
                      many lines
                    }
                    "Calcium" : 42.96
                    "Potassium" : 50.05
                    "Nothing" : 0
                    "Owed" : -3
                    "Iron" :  5
                """);
        assertThat(pie.title()).isEqualTo("Key elements");
        assertThat(pie.showData()).isFalse();
        assertThat(pie.slices()).extracting(MermaidPie.Slice::label).containsExactly("Calcium", "Potassium", "Iron");
        assertThat(Mermaid.parse("pie\n  \"None\" : 0")).isInstanceOf(Mermaid.Unknown.class);
        assertThat(Mermaid.drawn("pie title One\n \"All\" : 3", PALETTE)).isInstanceOf(Mermaid.Drew.class);
    }

    // ---- Gantt charts ----------------------------------------------------------------------------------------------

    /** A task as a test writes it: its section, start (a day, or after earlier tasks by index), and days. */
    record Planned(int section, long day, List<Integer> after, int days, String tag) {
    }

    /** A Gantt chart as written, and the times each task must get. */
    record Plan(List<Planned> tasks, boolean weekends) {
        String text() {
            var out = new StringBuilder("gantt\n    dateFormat YYYY-MM-DD\n");
            if (weekends) {
                out.append("    excludes weekends\n");
            }
            int section = -1;
            for (int i = 0; i < tasks.size(); i++) {
                var t = tasks.get(i);
                if (t.section() != section) {
                    section = t.section();
                    out.append("    section Part ").append(section).append('\n');
                }
                var start = t.after().isEmpty() ? LocalDate.ofEpochDay(t.day()).toString()
                        : "after " + String.join(" ", t.after().stream().map(j -> "t" + j).toList());
                out.append("    Task ").append(i).append(" :").append(t.tag().isEmpty() ? "" : t.tag() + ", ")
                        .append("t").append(i).append(", ").append(start).append(", ").append(t.days())
                        .append("d\n");
            }
            return out.toString();
        }

        /** Each task's start and end, worked out as the chart says. */
        long[][] times() {
            var days = weekends ? new MermaidGantt.Days(true, DayOfWeek.SATURDAY, java.util.Set.of(),
                    java.util.Set.of(), java.util.Set.of()) : MermaidGantt.Days.NONE;
            var out = new long[tasks.size()][2];
            for (int i = 0; i < tasks.size(); i++) {
                var t = tasks.get(i);
                long start = t.day() * DAY;
                if (!t.after().isEmpty()) {
                    start = Long.MIN_VALUE;
                    for (int j : t.after()) {
                        start = Math.max(start, out[j][1]);
                    }
                }
                long end = start + t.days() * DAY;
                out[i][0] = start;
                out[i][1] = weekends ? MermaidGantt.skipping(start, end, days) : end;
            }
            return out;
        }
    }

    @Provide
    Arbitrary<Plan> plans() {
        return Arbitraries.integers().between(1, 12).flatMap(n -> {
            var list = new ArrayList<Arbitrary<Planned>>();
            for (int i = 0; i < n; i++) {
                int index = i;
                var after = index == 0 ? Arbitraries.just(List.<Integer>of())
                        : Arbitraries.integers().between(0, index - 1).list().ofMaxSize(3).uniqueElements();
                list.add(Combinators.combine(Arbitraries.integers().between(0, 3),
                                Arbitraries.longs().between(19_000, 21_000), after, Arbitraries.integers().between(0, 30),
                                Arbitraries.of("", "", "done", "active", "crit", "crit, active"))
                        .as(Planned::new));
            }
            return Combinators.combine(combineAll(list), Arbitraries.of(true, false)).as(
                    (tasks, weekends) -> new Plan(bySection(tasks), weekends));
        });
    }

    private static Arbitrary<List<Planned>> combineAll(List<Arbitrary<Planned>> parts) {
        Arbitrary<List<Planned>> out = Arbitraries.just(List.of());
        for (var part : parts) {
            out = out.flatMap(done -> part.map(p -> {
                var next = new ArrayList<>(done);
                next.add(p);
                return List.copyOf(next);
            }));
        }
        return out;
    }

    private static List<Planned> bySection(List<Planned> tasks) {
        var out = new ArrayList<Planned>();
        for (int i = 0; i < tasks.size(); i++) {
            var t = tasks.get(i);
            out.add(new Planned(i == 0 ? t.section() : Math.max(out.get(i - 1).section(), t.section()), t.day(),
                    t.after(), t.days(), t.tag()));
        }
        return out;
    }

    @Property
    void aWrittenGanttReadsBackItsTasksSectionsAndTimes(@ForAll("plans") Plan plan) {
        var g = (MermaidGantt.Gantt) Mermaid.parse(plan.text());
        var times = plan.times();
        assertThat(g.tasks()).hasSameSizeAs(plan.tasks());
        for (int i = 0; i < times.length; i++) {
            var t = g.tasks().get(i);
            var p = plan.tasks().get(i);
            assertThat(t.id()).isEqualTo("t" + i);
            assertThat(t.name()).isEqualTo("Task " + i);
            assertThat(g.sections().get(t.section())).isEqualTo("Part " + p.section());
            assertThat(t.start()).isEqualTo(times[i][0]);
            assertThat(t.end()).isEqualTo(times[i][1]);
            assertThat(t.is(MermaidGantt.Tag.CRIT)).isEqualTo(p.tag().contains("crit"));
            assertThat(t.is(MermaidGantt.Tag.DONE)).isEqualTo(p.tag().equals("done"));
        }
    }

    @Property
    void aTaskAfterOthersStartsAtTheLatestOfTheirEnds(@ForAll("plans") Plan plan) {
        var g = (MermaidGantt.Gantt) Mermaid.parse(plan.text());
        for (int i = 0; i < plan.tasks().size(); i++) {
            var after = plan.tasks().get(i).after();
            if (!after.isEmpty()) {
                long latest = after.stream().mapToLong(j -> g.tasks().get(j).end()).max().orElseThrow();
                assertThat(g.tasks().get(i).start()).isEqualTo(latest);
            }
        }
    }

    @Property
    void withWeekendsLeftOutADurationHoldsThatManyWorkingDays(@ForAll @IntRange(min = 19_000, max = 21_000) int day,
                                                             @ForAll @IntRange(min = 0, max = 60) int days) {
        var weekends = new MermaidGantt.Days(true, DayOfWeek.SATURDAY, java.util.Set.of(), java.util.Set.of(),
                java.util.Set.of());
        var dow = LocalDate.ofEpochDay(day).getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
            return;
        }
        long start = day * DAY;
        long end = MermaidGantt.skipping(start, start + days * DAY, weekends);
        long working = 0;
        for (long d = day; d * DAY < end; d++) {
            working += weekends.excluded(d) ? 0 : 1;
        }
        assertThat(working).isEqualTo(days);
        assertThat(weekends.excluded(Math.floorDiv(end, DAY))).isFalse();
    }

    /** The date formats a test writes, and how it writes a time in each. */
    enum Written2 {
        ISO("YYYY-MM-DD"), SLASHED("DD/MM/YYYY"), US("M/D/YY"), TIME("YYYY-MM-DD HH:mm"), CLOCK("HH:mm:ss"),
        NAMED("D MMM YYYY"), HALF("YYYY-MM-DD hh:mm A"), BRACKETS("YYYY[w]MM[d]DD");

        final String format;

        Written2(String format) {
            this.format = format;
        }

        String write(LocalDateTime t) {
            int h12 = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
            return switch (this) {
                case ISO -> String.format(Locale.ROOT, "%04d-%02d-%02d", t.getYear(), t.getMonthValue(),
                        t.getDayOfMonth());
                case SLASHED -> String.format(Locale.ROOT, "%02d/%02d/%04d", t.getDayOfMonth(), t.getMonthValue(),
                        t.getYear());
                case US -> String.format(Locale.ROOT, "%d/%d/%02d", t.getMonthValue(), t.getDayOfMonth(),
                        t.getYear() % 100);
                case TIME -> String.format(Locale.ROOT, "%04d-%02d-%02d %02d:%02d", t.getYear(), t.getMonthValue(),
                        t.getDayOfMonth(), t.getHour(), t.getMinute());
                case CLOCK -> String.format(Locale.ROOT, "%02d:%02d:%02d", t.getHour(), t.getMinute(), t.getSecond());
                case NAMED -> t.getDayOfMonth() + " " + t.getMonth().getDisplayName(java.time.format.TextStyle.SHORT,
                        Locale.ENGLISH) + " " + t.getYear();
                case HALF -> String.format(Locale.ROOT, "%04d-%02d-%02d %02d:%02d %s", t.getYear(), t.getMonthValue(),
                        t.getDayOfMonth(), h12, t.getMinute(), t.getHour() < 12 ? "AM" : "PM");
                case BRACKETS -> String.format(Locale.ROOT, "%04dw%02dd%02d", t.getYear(), t.getMonthValue(),
                        t.getDayOfMonth());
            };
        }

        /** What the format keeps of {@code t}. */
        LocalDateTime kept(LocalDateTime t) {
            return switch (this) {
                case ISO, SLASHED, US, NAMED, BRACKETS -> t.toLocalDate().atStartOfDay();
                case TIME, HALF -> t.withSecond(0).withNano(0);
                case CLOCK -> LocalDate.of(1970, 1, 1).atTime(t.toLocalTime().withNano(0));
            };
        }
    }

    @Property
    void aDateWrittenInItsFormatReadsBack(@ForAll Written2 format, @ForAll @IntRange(min = 0, max = 50_000) int day,
                                          @ForAll @IntRange(min = 0, max = 86_399) int second) {
        var t = LocalDate.ofEpochDay(day).atStartOfDay().plusSeconds(second);
        if (format == Written2.US && (t.getYear() < 1969 || t.getYear() > 2068)) {
            return;
        }
        var read = MermaidGantt.date(format.write(t), format.format);
        assertThat(read).hasValue(format.kept(t).toEpochSecond(ZoneOffset.UTC) * 1000);
    }

    @Property
    void ticksAreInOrderInsideTheRangeAndOnWholeUnits(@ForAll @IntRange(min = 0, max = 20_000) int day,
                                                     @ForAll @IntRange(min = 1, max = 4000) int days,
                                                     @ForAll MermaidGantt.Unit unit, @ForAll DayOfWeek weekStart) {
        long from = day * DAY + 3_600_000;
        long to = from + days * DAY / 3;
        int count = unit.compareTo(MermaidGantt.Unit.DAY) < 0 ? 12 : 1;
        var ticks = MermaidGantt.ticks(from, to, new MermaidGantt.Step(unit, count), weekStart);
        for (int i = 0; i < ticks.size(); i++) {
            long t = ticks.get(i);
            assertThat(t).isBetween(from, to);
            if (i > 0) {
                assertThat(t).isGreaterThan(ticks.get(i - 1));
            }
            var time = LocalDateTime.ofEpochSecond(Math.floorDiv(t, 1000), 0, ZoneOffset.UTC);
            switch (unit) {
                case WEEK -> assertThat(time.getDayOfWeek()).isEqualTo(weekStart);
                case MONTH -> assertThat(time.getDayOfMonth()).isEqualTo(1);
                case YEAR -> assertThat(time.getDayOfYear()).isEqualTo(1);
                case DAY -> assertThat(time.toLocalTime().toSecondOfDay()).isZero();
                default -> {
                }
            }
        }
    }

    @Property
    void theAxisWritesItsTicksWithRoomBetweenThem(@ForAll("plans") Plan plan) {
        var g = (MermaidGantt.Gantt) Mermaid.parse(plan.text());
        var laid = MermaidGantt.layout(g);
        var ticks = MermaidGantt.axis(g, laid.plot());
        for (int i = 1; i < ticks.size(); i++) {
            float gap = laid.x(ticks.get(i)) - laid.x(ticks.get(i - 1));
            float a = Mermaid.width(MermaidGantt.format(ticks.get(i - 1), g.axisFormat()), MermaidGantt.AXIS_TEXT);
            float b = Mermaid.width(MermaidGantt.format(ticks.get(i), g.axisFormat()), MermaidGantt.AXIS_TEXT);
            assertThat(gap).isGreaterThanOrEqualTo((a + b) / 2);
        }
    }

    @Property
    void eachBarSpansItsTimesOnItsOwnRowInsideTheDrawing(@ForAll("plans") Plan plan) {
        var g = (MermaidGantt.Gantt) Mermaid.parse(plan.text());
        var laid = MermaidGantt.layout(g);
        var drawing = MermaidGantt.draw(g, PALETTE);
        var rows = g.rows();
        assertThat(laid.bars()).hasSameSizeAs(rows);
        for (int i = 0; i < rows.size(); i++) {
            var t = rows.get(i);
            var bar = laid.bars().get(i);
            assertThat(bar.x()).isCloseTo(laid.x(t.start()), within(0.01f));
            assertThat(bar.x() + bar.w()).isCloseTo(laid.x(t.end()), within(0.01f));
            assertThat(bar.x()).isGreaterThanOrEqualTo(laid.x0() - 0.01f);
            assertThat(bar.x() + bar.w()).isLessThanOrEqualTo(laid.x0() + laid.plot() + 0.01f);
            assertThat(bar.y() + bar.h()).isLessThanOrEqualTo(drawing.height());
            if (i > 0) {
                assertThat(bar.y()).isGreaterThanOrEqualTo(laid.bars().get(i - 1).y() + laid.bars().get(i - 1).h());
            }
            var name = MermaidGantt.labelBox(t, bar, laid.x0(), laid.x0() + laid.plot());
            assertThat(name.x()).isGreaterThanOrEqualTo(0);
            assertThat(name.x() + name.w()).isLessThanOrEqualTo(drawing.width());
        }
    }

    @Example
    void ganttsReadEveryPartMermaidWrites() {
        var g = (MermaidGantt.Gantt) Mermaid.parse("""
                gantt
                    title A plan
                    dateFormat DD-MM-YYYY
                    axisFormat %d %b
                    tickInterval 1week
                    weekday monday
                    excludes 2026-12-25, friday
                    inclusiveEndDates
                    topAxis
                    todayMarker off
                    Before any section :a0, 01-12-2026, 2d
                    section One
                    Start            :milestone, m1, 01-12-2026, 0d
                    Fixed            :done, crit, f1, 02-12-2026, 04-12-2026
                    Then             :2d
                    Held             :h1, after f1 m1, until z1
                    Freeze           :vert, v1, 10-12-2026, 0d
                    Later            :z1, 20-12-2026, 1w
                    click f1 call alert()
                """);
        assertThat(g.title()).isEqualTo("A plan");
        assertThat(g.sections()).containsExactly("", "One");
        assertThat(g.axisFormat()).isEqualTo("%d %b");
        assertThat(g.tick()).contains(new MermaidGantt.Step(MermaidGantt.Unit.WEEK, 1));
        assertThat(g.weekStart()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(g.topAxis()).isTrue();
        long dec1 = LocalDate.of(2026, 12, 1).toEpochDay() * DAY;
        var byName = new java.util.HashMap<String, MermaidGantt.Task>();
        g.tasks().forEach(t -> byName.put(t.name(), t));
        assertThat(byName.get("Fixed").start()).isEqualTo(dec1 + DAY);
        assertThat(byName.get("Fixed").end()).isEqualTo(dec1 + 4 * DAY);
        assertThat(byName.get("Fixed").tags()).containsExactlyInAnyOrder(MermaidGantt.Tag.DONE,
                MermaidGantt.Tag.CRIT);
        assertThat(byName.get("Then").start()).isEqualTo(dec1 + 4 * DAY);
        assertThat(byName.get("Then").end()).isEqualTo(dec1 + 6 * DAY);
        assertThat(byName.get("Held").start()).isEqualTo(dec1 + 4 * DAY);
        assertThat(byName.get("Held").end()).isEqualTo(dec1 + 19 * DAY);
        assertThat(g.rows()).extracting(MermaidGantt.Task::name).doesNotContain("Freeze");
        assertThat(byName.get("Later").end()).isEqualTo(dec1 + 27 * DAY);
        assertThat(g.days().excluded(LocalDate.of(2026, 12, 25).toEpochDay())).isTrue();
        assertThat(g.days().excluded(LocalDate.of(2026, 12, 4).toEpochDay())).isTrue();
        assertThat(Mermaid.drawn("gantt\n  Only :3d", PALETTE)).isInstanceOfSatisfying(Mermaid.Failed.class,
                f -> assertThat(f.why()).contains("needs a start date"));
        assertThat(Mermaid.drawn("gantt\n  A :a, after b, 1d\n  B :b, after a, 1d", PALETTE))
                .isInstanceOfSatisfying(Mermaid.Failed.class, f -> assertThat(f.why()).contains("depends on itself"));
        assertThat(Mermaid.drawn("gantt\n  A :a, 2026-13-40, 1d", PALETTE)).isInstanceOfSatisfying(
                Mermaid.Failed.class, f -> assertThat(f.why()).contains("does not read as YYYY-MM-DD"));
        assertThat(Mermaid.drawn("gantt\n  title Nothing", PALETTE)).isInstanceOf(Mermaid.Failed.class);
    }

    @Example
    void theAxisIsWrittenWithPercentCodes() {
        long t = LocalDateTime.of(2026, 3, 7, 14, 5, 9).toEpochSecond(ZoneOffset.UTC) * 1000 + 42;
        assertThat(MermaidGantt.format(t, "%Y-%m-%d %H:%M:%S.%L")).isEqualTo("2026-03-07 14:05:09.042");
        assertThat(MermaidGantt.format(t, "%-d %b %y, %I %p, %A %e|%j %%")).isEqualTo(
                "7 Mar 26, 02 PM, Saturday  7|066 %");
    }

    private static List<Drawing.Label> labels(Drawing d) {
        return d.shapes().stream().filter(s -> s instanceof Drawing.Label).map(s -> (Drawing.Label) s).toList();
    }
}
