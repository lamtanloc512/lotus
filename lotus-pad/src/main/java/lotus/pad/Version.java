package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A server's version as its publisher writes it ({@code 1.64.0-202612022318}, {@code 1.6.9}, {@code 271.3588.0},
 * {@code 2.0.0-RC1}), ordered the way people read them. Value (FP); pure.
 *
 * <p>The text splits at {@code . - _ +} and at the border of digits and letters into numbers and words. Numbers
 * compare as numbers, words case-blind, a word before a number; the end of a version sits between the two, so
 * {@code 1.0.0-rc1} is older than {@code 1.0.0}, which is older than {@code 1.0.0-2026} (a build stamp) and
 * {@code 1.0.1}. Zeros that end a run of numbers do not count: {@code 1.0} and {@code 1.0.0} are the same version.
 *
 * <p>Laws ({@code VersionLawsTest}): {@link #compareTo} is a total preorder (antisymmetric, transitive, total);
 * a version equals itself; a release is newer than its own pre-release. Not consistent with {@code equals}, which
 * compares the text.
 *
 * @param text the version as published
 */
record Version(String text) implements Comparable<Version> {

    Version {
        Objects.requireNonNull(text, "text");
    }

    /** One piece of a version: a number, or a word (kept lower case). */
    private sealed interface Part permits Num, Word {
    }

    private record Num(java.math.BigInteger value) implements Part {
    }

    private record Word(String text) implements Part {
    }

    private static final int WORD = 0;
    private static final int END = 1;
    private static final int NUM = 2;

    private static List<Part> parts(String text) {
        var out = new ArrayList<Part>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            int j = i;
            if (Character.isDigit(c)) {
                while (j < text.length() && Character.isDigit(text.charAt(j))) {
                    j++;
                }
                out.add(new Num(new java.math.BigInteger(text.substring(i, j))));
            } else if (Character.isLetter(c)) {
                trimZeros(out);
                while (j < text.length() && Character.isLetter(text.charAt(j))) {
                    j++;
                }
                out.add(new Word(text.substring(i, j).toLowerCase(Locale.ROOT)));
            } else {
                j++;
            }
            i = j;
        }
        trimZeros(out);
        return out;
    }

    /** Takes the zeros off the end of {@code out}: {@code 1.0.0} before {@code -rc1} or the end is {@code 1}. */
    private static void trimZeros(List<Part> out) {
        while (!out.isEmpty() && out.getLast() instanceof Num n && n.value().signum() == 0) {
            out.removeLast();
        }
    }

    private static int rank(Part p) {
        return p == null ? END : p instanceof Num ? NUM : WORD;
    }

    @Override
    public int compareTo(Version other) {
        var a = parts(text);
        var b = parts(other.text);
        for (int i = 0; i <= Math.max(a.size(), b.size()); i++) {
            var x = i < a.size() ? a.get(i) : null;
            var y = i < b.size() ? b.get(i) : null;
            int rx = rank(x);
            int ry = rank(y);
            if (rx != ry) {
                return Integer.compare(rx, ry);
            }
            if (x instanceof Num nx && y instanceof Num ny) {
                int c = nx.value().compareTo(ny.value());
                if (c != 0) {
                    return c;
                }
            } else if (x instanceof Word wx && y instanceof Word wy) {
                int c = wx.text().compareTo(wy.text());
                if (c != 0) {
                    return c;
                }
            }
        }
        return 0;
    }

    /** Whether this version is newer than {@code other}. */
    boolean newerThan(Version other) {
        return compareTo(other) > 0;
    }

    /** Whether the text has a word in it ({@code RC1}, {@code M3}, {@code beta}): a pre-release. */
    boolean preRelease() {
        return parts(text).stream().anyMatch(p -> p instanceof Word);
    }
}
