package lotus.pad;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Pattern;
import lotus.api.Color;
import lotus.api.Drawing;
import lotus.api.Drawing.Anchor;
import lotus.api.Drawing.Label;
import lotus.api.Drawing.Path;
import lotus.api.FontWeight;
import lotus.pad.Mermaid.Box;
import lotus.pad.Mermaid.Palette;

import static lotus.pad.Mermaid.f;

/**
 * Mermaid Gantt charts ({@code gantt}): a title, {@code dateFormat} (dates read by its tokens, {@code YYYY-MM-DD} when
 * it says none), {@code axisFormat} (the axis written with {@code %} codes, {@code %Y-%m-%d} when it says none),
 * {@code tickInterval}, {@code excludes} and {@code includes} (weekends, weekdays, dates), {@code weekend},
 * {@code weekday}, {@code inclusiveEndDates}, {@code topAxis}, sections, and tasks
 * {@code Name : [done|active|crit|milestone|vert, …] [id,] [start,] end}: a start is a date, {@code after id …} (the
 * latest end of those tasks) or nothing (the end of the task before); an end is a date, a duration
 * ({@code 3d}, {@code 2w}, {@code 5h}, {@code 30m}, {@code 10s}, {@code 250ms}, {@code 1M}, {@code 1y}) or
 * {@code until id …} (the earliest start of those tasks). A duration that crosses excluded days is made longer by
 * them. Times are milliseconds from 1970 on a clock with no time zone. There is no today marker, since the chart is a
 * function of its text. Pure.
 */
final class MermaidGantt {

    private MermaidGantt() {
    }

    /** What a task is marked as. */
    enum Tag {
        DONE, ACTIVE, CRIT, MILESTONE, VERT
    }

    /**
     * A task: its id, name, the index of its section, when it starts and ends (milliseconds, the end not before the
     * start) and its tags. A {@link Tag#VERT} task is a line across the chart at its start and takes no row.
     */
    record Task(String id, String name, int section, long start, long end, Set<Tag> tags) {
        Task {
            tags = tags.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(tags));
        }

        boolean is(Tag t) {
            return tags.contains(t);
        }
    }

    /** Which days are left out: weekends (which two days), weekdays, and dates, unless a date is included. */
    record Days(boolean weekends, DayOfWeek weekendStart, Set<DayOfWeek> weekdays, Set<Long> dates,
                Set<Long> included) {
        Days {
            weekdays = Set.copyOf(weekdays);
            dates = Set.copyOf(dates);
            included = Set.copyOf(included);
        }

        static final Days NONE = new Days(false, DayOfWeek.SATURDAY, Set.of(), Set.of(), Set.of());

        boolean any() {
            return weekends || !weekdays.isEmpty() || !dates.isEmpty();
        }

        /** Whether the day {@code epochDay} is left out. */
        boolean excluded(long epochDay) {
            if (included.contains(epochDay)) {
                return false;
            }
            var day = LocalDate.ofEpochDay(epochDay).getDayOfWeek();
            return dates.contains(epochDay) || weekdays.contains(day)
                    || weekends && (day == weekendStart || day == weekendStart.plus(1));
        }
    }

    /** A step between the axis's ticks. */
    enum Unit {
        MILLISECOND, SECOND, MINUTE, HOUR, DAY, WEEK, MONTH, YEAR
    }

    /** {@code count} of {@code unit}. */
    record Step(Unit unit, int count) {
    }

    /**
     * A Gantt chart: its title (empty for none), its sections (the first empty when tasks come before any), its tasks
     * in order, how the axis writes a time, the step it asked for between ticks, its left-out days, the first day of a
     * week, and whether the axis is also on top.
     */
    record Gantt(String title, List<String> sections, List<Task> tasks, String axisFormat, Optional<Step> tick,
                 Days days, DayOfWeek weekStart, boolean topAxis) implements Mermaid.Diagram {
        Gantt {
            sections = List.copyOf(sections);
            tasks = List.copyOf(tasks);
        }

        /** The tasks that take a row, in order. */
        List<Task> rows() {
            return tasks.stream().filter(t -> !t.is(Tag.VERT)).toList();
        }

        long from() {
            return tasks.stream().mapToLong(Task::start).min().orElse(0);
        }

        long to() {
            long to = tasks.stream().mapToLong(Task::end).max().orElse(0);
            return to > from() ? to : from() + DAY;
        }
    }

    static final long SECOND = 1000, MINUTE = 60 * SECOND, HOUR = 60 * MINUTE, DAY = 24 * HOUR, WEEK = 7 * DAY;

    // ---- reading ---------------------------------------------------------------------------------------------------

    /** Why a chart does not read; caught where it is read and never seen outside this class. */
    private static final class Unreadable extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Unreadable(String why) {
            super(why, null, false, false);
        }
    }

    /** A task as written, before its times are worked out. */
    private record Raw(String id, String name, int section, Set<Tag> tags, String start, String end) {
    }

    private static final Pattern TICK = Pattern.compile(
            "^([1-9][0-9]{0,5})(millisecond|second|minute|hour|day|week|month|year)$");

    /** The Gantt chart {@code lines} (after the {@code gantt} line) say. */
    static Mermaid.Diagram parse(List<String> lines) {
        try {
            return read(lines);
        } catch (Unreadable e) {
            return new Mermaid.Unknown(e.getMessage());
        }
    }

    private static Mermaid.Diagram read(List<String> lines) {
        String title = "";
        String dateFormat = "YYYY-MM-DD";
        String axisFormat = "%Y-%m-%d";
        Optional<Step> tick = Optional.empty();
        boolean inclusive = false;
        boolean topAxis = false;
        var weekStart = DayOfWeek.SUNDAY;
        var weekendStart = DayOfWeek.SATURDAY;
        var excludes = new ArrayList<String>();
        var includes = new ArrayList<String>();
        var sections = new ArrayList<String>();
        var raws = new ArrayList<Raw>();
        boolean described = false;
        for (var line : lines) {
            if (described) {
                described = !line.endsWith("}");
                continue;
            }
            var word = line.split("\\s+", 2);
            var rest = word.length > 1 ? word[1].strip() : "";
            switch (word[0]) {
                case "title" -> title = rest;
                case "dateFormat" -> dateFormat = rest.isEmpty() ? dateFormat : rest;
                case "axisFormat" -> axisFormat = rest.isEmpty() ? axisFormat : rest;
                case "tickInterval" -> {
                    var m = TICK.matcher(rest);
                    if (m.matches()) {
                        tick = Optional.of(new Step(Unit.valueOf(m.group(2).toUpperCase(Locale.ROOT)),
                                Integer.parseInt(m.group(1))));
                    }
                }
                case "excludes" -> excludes.addAll(List.of(rest.split("[,\\s]+")));
                case "includes" -> includes.addAll(List.of(rest.split("[,\\s]+")));
                case "weekend" -> weekendStart = rest.equalsIgnoreCase("friday") ? DayOfWeek.FRIDAY
                        : DayOfWeek.SATURDAY;
                case "weekday" -> weekStart = weekday(rest).orElse(weekStart);
                case "inclusiveEndDates" -> inclusive = true;
                case "topAxis" -> topAxis = true;
                case "section" -> sections.add(rest);
                case "todayMarker", "click", "displayMode", "accTitle", "accTitle:", "accDescr:" -> {
                }
                case "accDescr" -> described = rest.endsWith("{") || rest.equals("{");
                default -> {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        if (sections.isEmpty()) {
                            sections.add("");
                        }
                        raws.add(raw(line.substring(0, colon).strip(), line.substring(colon + 1), sections.size() - 1,
                                raws.size()));
                    }
                }
            }
        }
        if (raws.isEmpty()) {
            throw new Unreadable("The Gantt chart has no tasks.");
        }
        var days = days(excludes, includes, weekendStart, dateFormat);
        var tasks = new Resolver(raws, dateFormat, inclusive, days).all();
        return new Gantt(title, sections, tasks, axisFormat, tick, days, weekStart, topAxis);
    }

    private static Optional<DayOfWeek> weekday(String name) {
        for (var d : DayOfWeek.values()) {
            if (d.name().equalsIgnoreCase(name.strip())) {
                return Optional.of(d);
            }
        }
        return Optional.empty();
    }

    private static Days days(List<String> excludes, List<String> includes, DayOfWeek weekendStart, String format) {
        boolean weekends = false;
        var weekdays = EnumSet.noneOf(DayOfWeek.class);
        var dates = new HashSet<Long>();
        for (var e : excludes) {
            if (e.isBlank()) {
                continue;
            }
            if (e.equalsIgnoreCase("weekends")) {
                weekends = true;
            } else {
                weekday(e).ifPresentOrElse(weekdays::add,
                        () -> date(e, format).ifPresent(t -> dates.add(Math.floorDiv(t, DAY))));
            }
        }
        var included = new HashSet<Long>();
        for (var i : includes) {
            date(i, format).ifPresent(t -> included.add(Math.floorDiv(t, DAY)));
        }
        return new Days(weekends, weekendStart, weekdays, dates, included);
    }

    private static Raw raw(String name, String meta, int section, int index) {
        var items = new ArrayList<String>();
        for (var item : meta.split(",")) {
            if (!item.isBlank()) {
                items.add(item.strip());
            }
        }
        var tags = EnumSet.noneOf(Tag.class);
        while (!items.isEmpty() && tag(items.getFirst()).isPresent()) {
            tags.add(tag(items.removeFirst()).orElseThrow());
        }
        String auto = "task" + (index + 1);
        return switch (items.size()) {
            case 0 -> throw new Unreadable("The task “" + name + "” says neither when it starts nor when it ends.");
            case 1 -> new Raw(auto, name, section, tags, "", items.getFirst());
            case 2 -> new Raw(auto, name, section, tags, items.get(0), items.get(1));
            default -> new Raw(items.get(0), name, section, tags, items.get(1), items.get(2));
        };
    }

    private static Optional<Tag> tag(String word) {
        return switch (word) {
            case "done" -> Optional.of(Tag.DONE);
            case "active" -> Optional.of(Tag.ACTIVE);
            case "crit" -> Optional.of(Tag.CRIT);
            case "milestone" -> Optional.of(Tag.MILESTONE);
            case "vert" -> Optional.of(Tag.VERT);
            default -> Optional.empty();
        };
    }

    /** Works out each task's times, following {@code after} and {@code until} in any order and refusing a cycle. */
    private static final class Resolver {
        private final List<Raw> raws;
        private final String format;
        private final boolean inclusive;
        private final Days days;
        private final Map<String, Integer> byId = new HashMap<>();
        private final long[] starts;
        private final long[] ends;
        private final int[] state;

        Resolver(List<Raw> raws, String format, boolean inclusive, Days days) {
            this.raws = raws;
            this.format = format;
            this.inclusive = inclusive;
            this.days = days;
            for (int i = 0; i < raws.size(); i++) {
                byId.putIfAbsent(raws.get(i).id(), i);
            }
            starts = new long[raws.size()];
            ends = new long[raws.size()];
            state = new int[raws.size()];
        }

        List<Task> all() {
            var out = new ArrayList<Task>();
            for (int i = 0; i < raws.size(); i++) {
                resolve(i);
                var r = raws.get(i);
                out.add(new Task(r.id(), r.name(), r.section(), starts[i], ends[i], r.tags()));
            }
            return out;
        }

        private void resolve(int i) {
            if (state[i] == 2) {
                return;
            }
            var r = raws.get(i);
            if (state[i] == 1) {
                throw new Unreadable("The task “" + r.name() + "” depends on itself.");
            }
            state[i] = 1;
            long start = start(i, r);
            starts[i] = start;
            ends[i] = Math.max(start, end(r, start));
            state[i] = 2;
        }

        private long start(int i, Raw r) {
            if (r.start().isEmpty()) {
                if (i == 0) {
                    throw new Unreadable("The first task, “" + r.name() + "”, needs a start date.");
                }
                resolve(i - 1);
                return ends[i - 1];
            }
            if (r.start().startsWith("after ")) {
                long latest = Long.MIN_VALUE;
                for (var id : r.start().substring(6).strip().split("\\s+")) {
                    var j = byId.get(id);
                    if (j != null) {
                        resolve(j);
                        latest = Math.max(latest, ends[j]);
                    }
                }
                if (latest == Long.MIN_VALUE) {
                    throw new Unreadable("The task “" + r.name() + "” starts " + r.start() + ", which is no task.");
                }
                return latest;
            }
            return date(r.start(), format).orElseThrow(() -> new Unreadable("The start of “" + r.name() + "”, "
                    + r.start() + ", does not read as " + format + "."));
        }

        private long end(Raw r, long start) {
            if (r.end().startsWith("until ")) {
                long earliest = Long.MAX_VALUE;
                for (var id : r.end().substring(6).strip().split("\\s+")) {
                    var j = byId.get(id);
                    if (j != null) {
                        resolve(j);
                        earliest = Math.min(earliest, starts[j]);
                    }
                }
                if (earliest == Long.MAX_VALUE) {
                    throw new Unreadable("The task “" + r.name() + "” lasts " + r.end() + ", which is no task.");
                }
                return earliest;
            }
            var asDate = date(r.end(), format);
            if (asDate.isPresent()) {
                return asDate.getAsLong() + (inclusive ? DAY : 0);
            }
            var end = after(start, r.end()).orElseThrow(() -> new Unreadable("The end of “" + r.name() + "”, "
                    + r.end() + ", is neither a date in " + format + " nor a duration."));
            return days.any() ? skipping(start, end, days) : end;
        }
    }

    private static final Pattern DURATION = Pattern.compile("^(\\d+(?:\\.\\d+)?|\\.\\d+)\\s*(ms|s|m|h|d|w|M|y)$");

    /** {@code start} plus the duration {@code text}, if it is one. */
    static OptionalLong after(long start, String text) {
        var m = DURATION.matcher(text.strip());
        if (!m.matches()) {
            return OptionalLong.empty();
        }
        double n = Double.parseDouble(m.group(1));
        String unit = m.group(2);
        if ((unit.equals("M") || unit.equals("y")) && n == Math.rint(n) && n < 100_000) {
            var t = time(start);
            return OptionalLong.of(millis(unit.equals("M") ? t.plusMonths((long) n) : t.plusYears((long) n)));
        }
        double ms = switch (unit) {
            case "ms" -> 1;
            case "s" -> SECOND;
            case "m" -> MINUTE;
            case "h" -> HOUR;
            case "d" -> DAY;
            case "w" -> WEEK;
            case "M" -> 30 * DAY;
            default -> 365 * DAY;
        };
        double end = start + n * ms;
        return Math.abs(end) < 1e17 ? OptionalLong.of((long) end) : OptionalLong.empty();
    }

    /** {@code end} pushed one day later for every left-out day from the day after {@code start} up to it. */
    static long skipping(long start, long end, Days days) {
        long day = start + DAY;
        for (int guard = 0; day <= end && guard < 100_000; guard++) {
            if (days.excluded(Math.floorDiv(day, DAY))) {
                end += DAY;
            }
            day += DAY;
        }
        return end;
    }

    private static LocalDateTime time(long t) {
        return LocalDateTime.ofEpochSecond(Math.floorDiv(t, 1000), Math.floorMod(t, 1000) * 1_000_000,
                ZoneOffset.UTC);
    }

    private static long millis(LocalDateTime t) {
        return t.toEpochSecond(ZoneOffset.UTC) * 1000 + t.getNano() / 1_000_000;
    }

    // ---- dates -----------------------------------------------------------------------------------------------------

    private static final String[] TOKENS = {"YYYY", "YY", "MMMM", "MMM", "MM", "M", "Do", "DD", "D", "HH", "H", "hh",
            "h", "mm", "m", "ss", "s", "SSS", "SS", "S", "A", "a", "X", "x", "ZZ", "Z"};


    /** The pattern a date format's tokens make, with one group per token and the tokens in order. */
    private record Format(Pattern pattern, List<String> tokens) {
    }

    private static final Map<String, Format> MADE = new java.util.concurrent.ConcurrentHashMap<>();

    private static Format format(String format) {
        if (MADE.size() > 64) {
            MADE.clear();
        }
        return MADE.computeIfAbsent(format, MermaidGantt::compile);
    }

    private static Format compile(String format) {
        var regex = new StringBuilder("^");
        var tokens = new ArrayList<String>();
        for (int i = 0; i < format.length(); ) {
            if (format.charAt(i) == '[') {
                int close = format.indexOf(']', i);
                int end = close < 0 ? format.length() : close;
                regex.append(Pattern.quote(format.substring(i + 1, end)));
                i = end + 1;
                continue;
            }
            String token = null;
            for (var t : TOKENS) {
                if (format.startsWith(t, i)) {
                    token = t;
                    break;
                }
            }
            if (token == null) {
                regex.append(Pattern.quote(String.valueOf(format.charAt(i))));
                i++;
                continue;
            }
            regex.append(switch (token) {
                case "YYYY" -> "([+-]?\\d{4,6})";
                case "MMMM", "MMM" -> "(\\p{L}+)";
                case "YY", "MM", "DD", "HH", "hh", "mm", "ss", "SS" -> "(\\d{2})";
                case "SSS" -> "(\\d{3})";
                case "S" -> "(\\d)";
                case "Do" -> "(\\d{1,2})(?:st|nd|rd|th)";
                case "A", "a" -> "([AaPp][Mm])";
                case "X" -> "(-?\\d+(?:\\.\\d+)?)";
                case "x" -> "(-?\\d+)";
                case "ZZ", "Z" -> "(Z|[+-]\\d{2}:?\\d{2})";
                default -> "(\\d{1,2})";
            });
            tokens.add(token);
            i += token.length();
        }
        return new Format(Pattern.compile(regex.append('$').toString()), tokens);
    }

    /**
     * {@code text} read as a time in {@code format}'s tokens ({@code YYYY YY MMMM MMM MM M Do DD D HH H hh h mm m ss s
     * SSS SS S A a X x ZZ Z}, text in brackets as it is), else as an ISO date or date and time. A field the format
     * lacks is that of 1970-01-01 00:00. Empty when it does not read or names no real day.
     */
    static OptionalLong date(String text, String format) {
        var t = text.strip();
        var f = format(format.strip());
        var m = f.pattern().matcher(t);
        if (m.matches()) {
            var read = fields(m, f.tokens());
            if (read.isPresent()) {
                return read;
            }
        }
        return iso(t);
    }

    private static final Pattern ISO = Pattern.compile(
            "^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[T ](\\d{1,2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,3}))?)?)?$");

    private static OptionalLong iso(String t) {
        var m = ISO.matcher(t);
        if (!m.matches()) {
            return OptionalLong.empty();
        }
        try {
            var time = LocalDateTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)), m.group(4) == null ? 0 : Integer.parseInt(m.group(4)),
                    m.group(5) == null ? 0 : Integer.parseInt(m.group(5)),
                    m.group(6) == null ? 0 : Integer.parseInt(m.group(6)));
            long ms = m.group(7) == null ? 0 : Long.parseLong((m.group(7) + "00").substring(0, 3));
            return OptionalLong.of(millis(time) + ms);
        } catch (DateTimeException e) {
            return OptionalLong.empty();
        }
    }

    private static OptionalLong fields(java.util.regex.Matcher m, List<String> tokens) {
        int year = 1970;
        int month = 1;
        int day = 1;
        int hour = 0;
        int minute = 0;
        int second = 0;
        int ms = 0;
        int half = -1;
        long offset = 0;
        for (int i = 0; i < tokens.size(); i++) {
            var v = m.group(i + 1);
            switch (tokens.get(i)) {
                case "YYYY" -> year = Integer.parseInt(v);
                case "YY" -> {
                    int y = Integer.parseInt(v);
                    year = y <= 68 ? 2000 + y : 1900 + y;
                }
                case "MMMM", "MMM" -> {
                    var named = month(v);
                    if (named.isEmpty()) {
                        return OptionalLong.empty();
                    }
                    month = named.get();
                }
                case "MM", "M" -> month = Integer.parseInt(v);
                case "DD", "D", "Do" -> day = Integer.parseInt(v);
                case "HH", "H", "hh", "h" -> hour = Integer.parseInt(v);
                case "mm", "m" -> minute = Integer.parseInt(v);
                case "ss", "s" -> second = Integer.parseInt(v);
                case "SSS" -> ms = Integer.parseInt(v);
                case "SS" -> ms = Integer.parseInt(v) * 10;
                case "S" -> ms = Integer.parseInt(v) * 100;
                case "A", "a" -> half = v.equalsIgnoreCase("pm") ? 1 : 0;
                case "X" -> {
                    double s = Double.parseDouble(v);
                    return Math.abs(s) < 1e13 ? OptionalLong.of(Math.round(s * 1000)) : OptionalLong.empty();
                }
                case "x" -> {
                    return v.length() < 17 ? OptionalLong.of(Long.parseLong(v)) : OptionalLong.empty();
                }
                default -> offset = zone(v);
            }
        }
        if (half >= 0) {
            if (hour < 1 || hour > 12) {
                return OptionalLong.empty();
            }
            hour = hour % 12 + half * 12;
        }
        try {
            return OptionalLong.of(millis(LocalDateTime.of(year, month, day, hour, minute, second)) + ms - offset);
        } catch (DateTimeException e) {
            return OptionalLong.empty();
        }
    }

    private static long zone(String v) {
        if (v.equals("Z")) {
            return 0;
        }
        var digits = v.replace(":", "");
        long minutes = Integer.parseInt(digits.substring(1, 3)) * 60L + Integer.parseInt(digits.substring(3, 5));
        return (digits.charAt(0) == '-' ? -1 : 1) * minutes * MINUTE;
    }

    private static Optional<Integer> month(String name) {
        for (var mo : java.time.Month.values()) {
            var full = mo.getDisplayName(TextStyle.FULL, Locale.ENGLISH);
            if (full.equalsIgnoreCase(name) || full.substring(0, 3).equalsIgnoreCase(name)) {
                return Optional.of(mo.getValue());
            }
        }
        return Optional.empty();
    }

    /**
     * {@code t} written in {@code format}'s {@code %} codes ({@code %Y %y %m %d %e %b %B %a %A %H %I %M %S %L %p %j
     * %%}, each with an optional {@code -} for no padding, {@code _} for spaces or {@code 0} for zeros); any other
     * character as it is.
     */
    static String format(long t, String format) {
        var time = time(t);
        var out = new StringBuilder();
        for (int i = 0; i < format.length(); i++) {
            char c = format.charAt(i);
            if (c != '%' || i + 1 >= format.length()) {
                out.append(c);
                continue;
            }
            char pad = '0';
            char code = format.charAt(++i);
            if ((code == '-' || code == '_' || code == '0') && i + 1 < format.length()) {
                pad = code == '-' ? 0 : code == '_' ? ' ' : '0';
                code = format.charAt(++i);
            }
            out.append(switch (code) {
                case 'Y' -> Integer.toString(time.getYear());
                case 'y' -> padded(Math.floorMod(time.getYear(), 100), 2, pad);
                case 'm' -> padded(time.getMonthValue(), 2, pad);
                case 'd' -> padded(time.getDayOfMonth(), 2, pad);
                case 'e' -> padded(time.getDayOfMonth(), 2, pad == '0' ? ' ' : pad);
                case 'b' -> time.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
                case 'B' -> time.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
                case 'a' -> time.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
                case 'A' -> time.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
                case 'H' -> padded(time.getHour(), 2, pad);
                case 'I' -> padded(time.getHour() % 12 == 0 ? 12 : time.getHour() % 12, 2, pad);
                case 'M' -> padded(time.getMinute(), 2, pad);
                case 'S' -> padded(time.getSecond(), 2, pad);
                case 'L' -> padded(time.getNano() / 1_000_000, 3, pad);
                case 'p' -> time.getHour() < 12 ? "AM" : "PM";
                case 'j' -> padded(time.getDayOfYear(), 3, pad);
                case '%' -> "%";
                default -> "%" + code;
            });
        }
        return out.toString();
    }

    private static String padded(int v, int width, char pad) {
        var s = Integer.toString(v);
        if (pad == 0) {
            return s;
        }
        return String.valueOf(pad).repeat(Math.max(0, width - s.length())) + s;
    }

    // ---- the axis --------------------------------------------------------------------------------------------------

    private static final List<Step> STEPS = List.of(new Step(Unit.MILLISECOND, 100), new Step(Unit.SECOND, 1),
            new Step(Unit.SECOND, 5), new Step(Unit.SECOND, 15), new Step(Unit.SECOND, 30), new Step(Unit.MINUTE, 1),
            new Step(Unit.MINUTE, 5), new Step(Unit.MINUTE, 15), new Step(Unit.MINUTE, 30), new Step(Unit.HOUR, 1),
            new Step(Unit.HOUR, 3), new Step(Unit.HOUR, 6), new Step(Unit.HOUR, 12), new Step(Unit.DAY, 1),
            new Step(Unit.DAY, 2), new Step(Unit.WEEK, 1), new Step(Unit.WEEK, 2), new Step(Unit.MONTH, 1),
            new Step(Unit.MONTH, 3), new Step(Unit.MONTH, 6), new Step(Unit.YEAR, 1), new Step(Unit.YEAR, 2),
            new Step(Unit.YEAR, 5), new Step(Unit.YEAR, 10), new Step(Unit.YEAR, 25), new Step(Unit.YEAR, 50),
            new Step(Unit.YEAR, 100), new Step(Unit.YEAR, 1000));

    private static final int MOST_TICKS = 400;

    /**
     * The ticks of {@code step} from {@code from} to {@code to}, both included, in order: whole units of the clock
     * (a week from {@code weekStart}, a month from its first day, a year from January), at most {@value #MOST_TICKS}.
     */
    static List<Long> ticks(long from, long to, Step step, DayOfWeek weekStart) {
        var out = new ArrayList<Long>();
        long t = first(from, step, weekStart);
        while (t <= to && out.size() < MOST_TICKS) {
            if (t >= from) {
                out.add(t);
            }
            long next = next(t, step);
            if (next <= t) {
                break;
            }
            t = next;
        }
        return out;
    }

    private static long first(long from, Step s, DayOfWeek weekStart) {
        var time = time(from);
        return switch (s.unit()) {
            case MILLISECOND, SECOND, MINUTE, HOUR, DAY -> {
                long size = size(s);
                yield Math.floorDiv(from + size - 1, size) * size;
            }
            case WEEK -> {
                var day = time.toLocalDate();
                int back = Math.floorMod(day.getDayOfWeek().getValue() - weekStart.getValue(), 7);
                long start = millis(day.minusDays(back).atStartOfDay());
                yield start < from ? start + WEEK : start;
            }
            case MONTH -> {
                var month = time.toLocalDate().withDayOfMonth(1);
                while (millis(month.atStartOfDay()) < from || (month.getMonthValue() - 1) % s.count() != 0) {
                    month = month.plusMonths(1);
                }
                yield millis(month.atStartOfDay());
            }
            case YEAR -> {
                int year = time.getYear();
                var start = LocalDate.of(year, 1, 1);
                while (millis(start.atStartOfDay()) < from || Math.floorMod(start.getYear(), s.count()) != 0) {
                    start = start.plusYears(1);
                }
                yield millis(start.atStartOfDay());
            }
        };
    }

    private static long next(long t, Step s) {
        return switch (s.unit()) {
            case MONTH -> millis(time(t).plusMonths(s.count()));
            case YEAR -> millis(time(t).plusYears(s.count()));
            default -> t + size(s);
        };
    }

    private static long size(Step s) {
        long unit = switch (s.unit()) {
            case MILLISECOND -> 1;
            case SECOND -> SECOND;
            case MINUTE -> MINUTE;
            case HOUR -> HOUR;
            case DAY -> DAY;
            case WEEK -> WEEK;
            case MONTH -> 30 * DAY;
            case YEAR -> 365 * DAY;
        };
        return unit * s.count();
    }

    /**
     * The axis of {@code g} across {@code plot} pixels: the step it asked for when its written ticks have room, else
     * the smallest step whose ticks do; room is half of each neighbour's text and {@value #TICK_ROOM} pixels between.
     */
    static List<Long> axis(Gantt g, float plot) {
        long from = g.from();
        long to = g.to();
        if (g.tick().isPresent()) {
            var asked = ticks(from, to, g.tick().get(), g.weekStart());
            if (asked.size() >= 2 && roomy(asked, g, plot)) {
                return asked;
            }
        }
        for (var step : STEPS) {
            var ticks = ticks(from, to, step, g.weekStart());
            if (ticks.size() < MOST_TICKS && roomy(ticks, g, plot)) {
                return ticks;
            }
        }
        return List.of(from);
    }

    private static final float TICK_ROOM = 32;

    private static boolean roomy(List<Long> ticks, Gantt g, float plot) {
        double scale = plot / (double) (g.to() - g.from());
        for (int i = 1; i < ticks.size(); i++) {
            double gap = (ticks.get(i) - ticks.get(i - 1)) * scale;
            float a = Mermaid.width(format(ticks.get(i - 1), g.axisFormat()), AXIS_TEXT);
            float b = Mermaid.width(format(ticks.get(i), g.axisFormat()), AXIS_TEXT);
            if (gap < (a + b) / 2 + TICK_ROOM) {
                return false;
            }
        }
        return true;
    }

    // ---- layout and drawing ----------------------------------------------------------------------------------------

    static final float TITLE = 16, SECTION_TEXT = 14, TASK_TEXT = 13, AXIS_TEXT = 12, ROW = 32, BAR = 22;

    /** How wide a chart is drawn, sections' column and plot together, so a preview shows it at its size. */
    static final float WIDTH = 700, PLOT_MIN = 360;

    private static final float MARGIN = Mermaid.MARGIN, AXIS = 22, SECTION_MAX = 200;

    /**
     * Where a chart stands: the plot's left edge and width and the times at its ends, the top of the rows, each
     * row's bar (a milestone's diamond as its square), each section's band (its rows' height, empty sections none),
     * the width of the sections' column, and the drawing's size.
     */
    record Laid(float x0, float plot, long from, long to, float top, List<Box> bars, Map<Integer, Box> bands,
                float column, float width, float height) {

        /** Where time {@code t} stands across the plot. */
        float x(long t) {
            return x0 + (float) ((double) (t - from) / (to - from) * plot);
        }
    }

    static Laid layout(Gantt g) {
        float column = 0;
        for (var s : g.sections()) {
            column = Math.max(column, s.isEmpty() ? 0 : Mermaid.width(s, SECTION_TEXT) + 24);
        }
        column = Math.min(column, SECTION_MAX);
        float top = MARGIN + (g.title().isEmpty() ? 0 : TITLE * 2) + (g.topAxis() ? AXIS : 0);
        float x0 = MARGIN + column;
        float plot = Math.max(PLOT_MIN, WIDTH - MARGIN * 2 - column);
        var probe = new Laid(x0, plot, g.from(), g.to(), top, List.of(), Map.of(), column, 0, 0);
        var bars = new ArrayList<Box>();
        var bands = new java.util.LinkedHashMap<Integer, Box>();
        var rows = g.rows();
        float right = x0 + plot + AXIS_TEXT * 2.5f;
        for (int i = 0; i < rows.size(); i++) {
            var t = rows.get(i);
            float y = top + i * ROW;
            Box bar;
            if (t.is(Tag.MILESTONE)) {
                float cx = probe.x(t.start() + (t.end() - t.start()) / 2);
                bar = new Box(cx - BAR / 2, y + (ROW - BAR) / 2, BAR, BAR);
            } else {
                float a = probe.x(t.start());
                float b = probe.x(t.end());
                bar = new Box(a, y + (ROW - BAR) / 2, Math.max(b - a, 0), BAR);
            }
            bars.add(bar);
            right = Math.max(right, labelBox(t, bar, x0, x0 + plot).x() + Mermaid.width(t.name(), TASK_TEXT));
            var band = bands.get(t.section());
            bands.put(t.section(), band == null ? new Box(MARGIN, y, 0, ROW) : new Box(MARGIN, band.y(), 0,
                    y + ROW - band.y()));
        }
        bands.replaceAll((k, b) -> new Box(MARGIN, b.y(), x0 + plot - MARGIN, b.h()));
        float height = top + rows.size() * ROW + AXIS + MARGIN;
        float width = Math.max(right, MARGIN * 2 + Mermaid.width(g.title(), TITLE)) + MARGIN;
        return new Laid(x0, plot, g.from(), g.to(), top, bars, bands, column, width, height);
    }

    /**
     * Where a task's name stands: inside its bar when it fits (never a milestone's), else after it when that stays in
     * the plot, else before it when that does, else after it.
     */
    static Box labelBox(Task t, Box bar, float left, float right) {
        float w = Mermaid.width(t.name(), TASK_TEXT);
        float h = TASK_TEXT * 1.3f;
        float y = bar.cy() - h / 2;
        if (!t.is(Tag.MILESTONE) && w + 12 <= bar.w()) {
            return new Box(bar.cx() - w / 2, y, w, h);
        }
        if (bar.x() + bar.w() + 6 + w <= right || bar.x() - 6 - w < left) {
            return new Box(bar.x() + bar.w() + 6, y, w, h);
        }
        return new Box(bar.x() - 6 - w, y, w, h);
    }

    /** {@code g} drawn: the title, the section bands, left-out days, the grid and axis, the bars and their names. */
    static Drawing draw(Gantt g, Palette p) {
        var laid = layout(g);
        var out = new ArrayList<Drawing.Shape>();
        var rows = g.rows();
        float bottom = laid.top() + rows.size() * ROW;
        float right = laid.x0() + laid.plot();
        if (!g.title().isEmpty()) {
            out.add(new Label(laid.width() / 2, MARGIN + TITLE * 0.7f, g.title(), TITLE, p.text(), FontWeight.SEMI_BOLD,
                    Anchor.MIDDLE));
        }
        int shade = 0;
        for (var band : laid.bands().entrySet()) {
            var b = band.getValue();
            if (shade++ % 2 == 0) {
                out.add(Path.filled(Mermaid.rounded(b, 2), p.frameFill()));
            }
            var name = g.sections().get(band.getKey());
            if (!name.isEmpty()) {
                out.add(new Label(MARGIN + 10, b.cy(), cut(name, SECTION_TEXT, laid.column() - 16), SECTION_TEXT,
                        p.text(), FontWeight.MEDIUM, Anchor.START));
            }
        }
        long days = (g.to() - g.from()) / DAY;
        if (g.days().any() && days <= 1000) {
            for (long d = Math.floorDiv(g.from(), DAY); d * DAY < g.to(); d++) {
                if (g.days().excluded(d)) {
                    float a = Math.max(laid.x0(), laid.x(d * DAY));
                    float b = Math.min(right, laid.x((d + 1) * DAY));
                    out.add(Path.filled(Mermaid.polygon(a, laid.top(), b, laid.top(), b, bottom, a, bottom),
                            p.frame().withAlpha(0.45)));
                }
            }
        }
        for (long t : axis(g, laid.plot())) {
            float x = laid.x(t);
            out.add(new Path("M " + f(x) + " " + f(laid.top()) + " V " + f(bottom), Optional.empty(),
                    Optional.of(p.frame()), 1, 3));
            var text = format(t, g.axisFormat());
            out.add(new Label(x, bottom + AXIS / 2 + 2, text, AXIS_TEXT, p.line(), FontWeight.REGULAR, Anchor.MIDDLE));
            if (g.topAxis()) {
                out.add(new Label(x, laid.top() - AXIS / 2, text, AXIS_TEXT, p.line(), FontWeight.REGULAR,
                        Anchor.MIDDLE));
            }
        }
        out.add(Path.line("M " + f(laid.x0()) + " " + f(bottom) + " H " + f(right), p.line(), 1));
        for (int i = 0; i < rows.size(); i++) {
            var t = rows.get(i);
            var bar = laid.bars().get(i);
            var fill = fill(t, p);
            var stroke = t.is(Tag.CRIT) ? p.critical() : t.is(Tag.DONE) ? p.line().withAlpha(0.7)
                    : p.stroke().withAlpha(0.9);
            String d = t.is(Tag.MILESTONE)
                    ? Mermaid.polygon(bar.cx(), bar.y(), bar.x() + bar.w(), bar.cy(), bar.cx(), bar.y() + bar.h(),
                    bar.x(), bar.cy())
                    : Mermaid.rounded(new Box(bar.x(), bar.y(), Math.max(bar.w(), 1), bar.h()), 3);
            out.add(new Path(d, Optional.of(p.paper()), Optional.empty(), 0, 0));
            out.add(new Path(d, Optional.of(fill), Optional.of(stroke), t.is(Tag.CRIT) ? 1.5f : 1, 0));
            var l = labelBox(t, bar, laid.x0(), right);
            out.add(new Label(l.x(), l.cy(), t.name(), TASK_TEXT, p.text(),
                    t.is(Tag.CRIT) || t.is(Tag.ACTIVE) ? FontWeight.MEDIUM : FontWeight.REGULAR, Anchor.START));
        }
        for (var t : g.tasks()) {
            if (t.is(Tag.VERT)) {
                float x = laid.x(t.start());
                out.add(new Path("M " + f(x) + " " + f(laid.top() - 4) + " V " + f(bottom), Optional.empty(),
                        Optional.of(p.critical()), 1.5f, 0));
                out.add(new Label(x, laid.top() - 10, t.name(), AXIS_TEXT, p.critical(), FontWeight.MEDIUM,
                        Anchor.MIDDLE));
            }
        }
        return new Drawing(Math.max(1, laid.width()), Math.max(1, laid.height()), out);
    }

    private static Color fill(Task t, Palette p) {
        if (t.is(Tag.DONE)) {
            return p.line().withAlpha(0.28);
        }
        var base = t.is(Tag.CRIT) ? p.critical() : p.stroke();
        return base.withAlpha(t.is(Tag.ACTIVE) ? 0.2 : 0.45);
    }

    /** {@code text} cut at its end behind an ellipsis to fit {@code max} pixels. */
    static String cut(String text, float size, float max) {
        if (Mermaid.width(text, size) <= max) {
            return text;
        }
        int n = text.length();
        while (n > 0 && Mermaid.width(text.substring(0, n) + "…", size) > max) {
            n--;
        }
        return text.substring(0, n) + "…";
    }
}
