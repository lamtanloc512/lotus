package lotus.pad;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A semantic version, {@code major.minor.patch} with an optional pre-release after a dash, ordered as semantic
 * versioning orders them (a pre-release before its release, pre-releases by their text). Build metadata after a
 * {@code +} is read and dropped. A value.
 *
 * <p>Laws ({@code SemverLawsTest}): {@code parse(v.toString())} is {@code v}; the order is total and agrees with
 * {@code equals}; {@link Range#parse} of a range's text is the range; {@code ^v} and {@code >=v} accept {@code v}.
 *
 * @param major   the major number
 * @param minor   the minor number
 * @param patch   the patch number
 * @param pre     the pre-release, or {@code ""}
 */
record Semver(int major, int minor, int patch, String pre) implements Comparable<Semver> {

    private static final Pattern SHAPE = Pattern.compile(
            "v?(0|[1-9]\\d{0,8})\\.(0|[1-9]\\d{0,8})\\.(0|[1-9]\\d{0,8})(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?");

    Semver {
        if (major < 0 || minor < 0 || patch < 0) {
            throw new IllegalArgumentException("negative version part");
        }
        Objects.requireNonNull(pre, "pre");
    }

    /** {@code text} as a version, if it is one. */
    static Optional<Semver> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        var m = SHAPE.matcher(text.strip());
        if (!m.matches()) {
            return Optional.empty();
        }
        return Optional.of(new Semver(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                Integer.parseInt(m.group(3)), m.group(4) == null ? "" : m.group(4)));
    }

    @Override
    public int compareTo(Semver o) {
        int c = Integer.compare(major, o.major);
        if (c == 0) {
            c = Integer.compare(minor, o.minor);
        }
        if (c == 0) {
            c = Integer.compare(patch, o.patch);
        }
        if (c == 0 && !pre.equals(o.pre)) {
            c = pre.isEmpty() ? 1 : o.pre.isEmpty() ? -1 : pre.compareTo(o.pre);
        }
        return c;
    }

    @Override
    public String toString() {
        return major + "." + minor + "." + patch + (pre.isEmpty() ? "" : "-" + pre);
    }

    /**
     * Which versions a manifest accepts: any ({@code *}), at least one ({@code >=1.2.0}), the same major version from
     * one on ({@code ^1.2.0}; for a major 0, the same minor), or exactly one ({@code 1.2.0}).
     *
     * @param kind  how {@code from} is read
     * @param from  the version the range starts at; ignored for {@link Kind#ANY}
     */
    record Range(Kind kind, Semver from) {

        /** Every version. */
        static final Range ANY = new Range(Kind.ANY, new Semver(0, 0, 0, ""));

        /** How a range reads its version. */
        enum Kind { ANY, AT_LEAST, COMPATIBLE, EXACT }

        Range {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(from, "from");
        }

        /** {@code text} as a range, if it is one; a version written with one or two numbers takes zeros for the rest. */
        static Optional<Range> parse(String text) {
            if (text == null) {
                return Optional.empty();
            }
            var t = text.strip();
            if (t.equals("*") || t.isEmpty()) {
                return Optional.of(ANY);
            }
            var kind = t.startsWith(">=") ? Kind.AT_LEAST : t.startsWith("^") ? Kind.COMPATIBLE : Kind.EXACT;
            var rest = t.substring(kind == Kind.AT_LEAST ? 2 : kind == Kind.COMPATIBLE ? 1 : 0).strip();
            var dots = rest.chars().filter(ch -> ch == '.').count();
            var full = dots == 0 ? rest + ".0.0" : dots == 1 ? rest + ".0" : rest;
            return parse0(full).map(v -> new Range(kind, v));
        }

        private static Optional<Semver> parse0(String text) {
            return text.startsWith("v") ? Optional.empty() : Semver.parse(text);
        }

        /** Whether {@code v} is in the range. */
        boolean accepts(Semver v) {
            return switch (kind) {
                case ANY -> true;
                case AT_LEAST -> v.compareTo(from) >= 0;
                case EXACT -> v.equals(from);
                case COMPATIBLE -> v.compareTo(from) >= 0 && v.major == from.major
                        && (from.major != 0 || v.minor == from.minor);
            };
        }

        @Override
        public String toString() {
            return switch (kind) {
                case ANY -> "*";
                case AT_LEAST -> ">=" + from;
                case COMPATIBLE -> "^" + from;
                case EXACT -> from.toString();
            };
        }
    }
}
