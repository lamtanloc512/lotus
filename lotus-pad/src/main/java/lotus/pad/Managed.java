package lotus.pad;

import java.util.Objects;
import java.util.Optional;

/**
 * Where a managed language server stands: not there, being fetched, installed, a newer one published, or the
 * last try failed. One state per server and one pure step, as {@code ui-architecture} asks for modes: the answer to an
 * event the state does not expect changes nothing, so a late message or a second press does no harm. Value (FP);
 * pure.
 *
 * <p>Laws ({@code ManagedLawsTest}): a failure leaves the version that was usable usable; a second {@link Begin} while
 * fetching changes nothing (so one fetch runs); progress outside a fetch changes nothing; a fetch that finishes
 * leaves exactly the version it made installed; {@link Scanned} never disturbs a fetch or a failure;
 * only a newer version makes an update available; {@link Removed} never removes what a fetch is making.
 */
final class Managed {

    private Managed() {
    }

    /** The stages of a fetch, in order. */
    enum Phase {
        /** Asking the publisher what is newest. */
        LOOKING,
        /** Downloading the file. */
        DOWNLOADING,
        /** Checking its sum. */
        VERIFYING,
        /** Unpacking it into a folder of its own. */
        UNPACKING,
        /** Setting it up (Coursier fetching Metals' jars), then moving it into place. */
        FINISHING
    }

    /** How far a fetch is: the stage, and bytes done of total (0 when unknown) within it. */
    record Progress(Phase phase, long done, long total) {
        Progress {
            Objects.requireNonNull(phase, "phase");
            if (done < 0 || total < 0) {
                throw new IllegalArgumentException("negative progress");
            }
        }

        /** The share of the stage that is done, 0 to 100, or -1 when the total is unknown. */
        int percent() {
            return total <= 0 ? -1 : (int) Math.min(100, done * 100 / total);
        }
    }

    /** A managed server's state. */
    sealed interface Status permits Missing, Fetching, Installed, UpdateAvailable, Failed {

        /** The version that can be started now, if one is installed (also while it is being replaced, or after a failed update). */
        default Optional<String> usable() {
            return switch (this) {
                case Missing _ -> Optional.empty();
                case Fetching f -> f.previous();
                case Installed i -> Optional.of(i.version());
                case UpdateAvailable u -> Optional.of(u.installed());
                case Failed f -> f.previous();
            };
        }

        /** Whether a fetch is under way. */
        default boolean busy() {
            return this instanceof Fetching;
        }
    }

    /** Nothing installed. */
    record Missing() implements Status {
    }

    /**
     * A fetch is under way.
     *
     * @param previous the version that stays usable meanwhile, when this is an update
     * @param progress how far it is
     */
    record Fetching(Optional<String> previous, Progress progress) implements Status {
        Fetching {
            Objects.requireNonNull(previous, "previous");
            Objects.requireNonNull(progress, "progress");
        }
    }

    /** {@code version} is installed. */
    record Installed(String version) implements Status {
        Installed {
            Objects.requireNonNull(version, "version");
        }
    }

    /** {@code installed} is installed and the publisher has {@code latest}, which is newer. */
    record UpdateAvailable(String installed, String latest) implements Status {
        UpdateAvailable {
            Objects.requireNonNull(installed, "installed");
            Objects.requireNonNull(latest, "latest");
        }
    }

    /**
     * The last fetch failed.
     *
     * @param reason   what went wrong, for the user
     * @param previous the version that is still installed, if one was
     */
    record Failed(String reason, Optional<String> previous) implements Status {
        Failed {
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(previous, "previous");
        }
    }

    /** What happens to a managed server. */
    sealed interface Event permits Scanned, Latest, Begin, Advance, Finished, Broke, Removed {
    }

    /** The disk was looked at: this version is installed, or none. */
    record Scanned(Optional<String> installed) implements Event {
    }

    /** The publisher's newest version. */
    record Latest(String version) implements Event {
    }

    /** A fetch starts. */
    record Begin() implements Event {
    }

    /** The fetch got further. */
    record Advance(Progress progress) implements Event {
    }

    /** The fetch made {@code version} and moved it into place. */
    record Finished(String version) implements Event {
    }

    /** The fetch failed. */
    record Broke(String reason) implements Event {
    }

    /** The server was removed from disk. */
    record Removed() implements Event {
    }

    /** The state after {@code event} in {@code status}. */
    static Status step(Status status, Event event) {
        return switch (event) {
            case Scanned(var installed) -> switch (status) {
                case Fetching _, Failed _ -> status;
                case Missing _, Installed _, UpdateAvailable _ -> installed.<Status>map(Installed::new).orElse(new Missing());
            };
            case Latest(var latest) -> switch (status) {
                case Installed i -> newer(i.version(), latest) ? new UpdateAvailable(i.version(), latest) : status;
                case UpdateAvailable u -> newer(u.installed(), latest) ? new UpdateAvailable(u.installed(), latest)
                        : new Installed(u.installed());
                case Missing _, Fetching _, Failed _ -> status;
            };
            case Begin() -> status.busy() ? status
                    : new Fetching(status.usable(), new Progress(Phase.LOOKING, 0, 0));
            case Advance(var progress) -> status instanceof Fetching f ? new Fetching(f.previous(), progress) : status;
            case Finished(var version) -> status.busy() ? new Installed(version) : status;
            case Broke(var reason) -> status instanceof Fetching f ? new Failed(reason, f.previous()) : status;
            case Removed() -> status.busy() ? status : new Missing();
        };
    }

    private static boolean newer(String installed, String latest) {
        return new Version(latest).newerThan(new Version(installed));
    }
}
