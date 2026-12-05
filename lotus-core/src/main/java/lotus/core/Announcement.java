package lotus.core;

import java.util.Objects;
import lotus.api.Access;

/**
 * The last thing a program had screen readers say ({@link lotus.api.Cmd#announce}): its text, how soon it is read, and
 * how many times the program has said something, so the same words said again are a new announcement.
 *
 * <p>Value type: immutable.
 *
 * @param text what was said; empty for {@link #NONE}
 * @param how  how soon a reader says it
 * @param said how many announcements there have been, 0 for {@link #NONE}
 */
public record Announcement(String text, Access.Politeness how, long said) {

    /** Nothing said yet. */
    public static final Announcement NONE = new Announcement("", Access.Politeness.POLITE, 0);

    public Announcement {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(how, "how");
    }

    /** What follows this announcement when the program says {@code text}, {@code how} soon. */
    public Announcement then(String text, Access.Politeness how) {
        return new Announcement(text, how, said + 1);
    }
}
