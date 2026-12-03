package lotus.core;

/**
 * Where a host's time goes, phase by phase: told when the UI thread starts and ends a piece of work, and how long
 * each command took. {@link Watchdog} is the one that listens; {@link #NONE} ignores everything.
 *
 * <p>{@link #begin} and {@link #end} are called on the UI thread, in nested pairs; {@link #command} from a
 * command's own thread.
 */
public interface Probe {

    /** Ignores everything. */
    Probe NONE = new Probe() {
        @Override
        public void begin(String phase, String subject) {
        }

        @Override
        public void end() {
        }

        @Override
        public void command(String subject, long nanos) {
        }
    };

    /** The UI thread starts {@code phase} ({@code update}, {@code view}, {@code paint}...) for {@code subject}. */
    void begin(String phase, String subject);

    /** The UI thread ends the phase it began last. */
    void end();

    /** A command whose message is {@code subject} took {@code nanos} on its own thread. */
    void command(String subject, long nanos);
}
