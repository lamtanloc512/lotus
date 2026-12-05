package lotus.agent;

import java.util.Objects;

/**
 * What a request sends to a backend: the user's words, the conversation as text for a backend that may have
 * forgotten it ({@link Replay}), and the conversation's id at the backend when the backend keeps conversations
 * between launches ({@link Session.Backend}), so it can carry the session on from there instead. Value type.
 *
 * <p>The backend decides which it reads: one that knows {@code backend} resumes it and reads the request alone, one
 * that does not reads {@link #text()} — the replay when the caller gave one, else the request. So the conversation
 * never reaches a backend that remembers it twice, and never leaves one that forgot it without it.
 *
 * <p>Laws ({@code OutgoingLawsTest}): {@link #text()} is the replay when there is one and the request otherwise; a
 * replay that is empty names nothing; {@link #resumes} keeps what the backend heard unless a replay says it is gone.
 */
public record Outgoing(String request, String replay, Session.Backend backend) {

    public Outgoing {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(replay, "replay");
        Objects.requireNonNull(backend, "backend");
    }

    /** The request alone: no replay, and no backend that knows the conversation. */
    public static Outgoing of(String request) {
        return new Outgoing(request, "", Session.Backend.NONE);
    }

    /** What a backend with no memory of the conversation reads: the replay when there is one, else the request. */
    public String text() {
        return replay.isEmpty() ? request : replay;
    }

    /** The replay as a backend takes it: nothing when the caller knows the backend remembers the conversation. */
    public java.util.Optional<String> given() {
        return replay.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(replay);
    }

    /**
     * The conversation backend {@code name} carries this request on from, given {@code heard}, the one it learned in
     * this launch: what it heard, else the one named here when it is {@code name}'s; nothing when neither, or when the
     * caller gave a replay without naming one of {@code name}'s, since a caller that offers the whole conversation
     * knows no conversation at the backend holds it (switched, rewound or summed up).
     */
    public java.util.Optional<String> resumes(String name, java.util.Optional<String> heard) {
        if (backend.known() && backend.name().equals(name)) {
            return heard.or(() -> java.util.Optional.of(backend.id()));
        }
        return replay.isEmpty() ? heard : java.util.Optional.empty();
    }
}
