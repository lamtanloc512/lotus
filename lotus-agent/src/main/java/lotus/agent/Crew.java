package lotus.agent;

/**
 * Sessions an agent starts and talks to: the window's other tabs, each run by one of the user's bots (a model, an
 * effort, a mode and instructions). Every backend reaches it the same way: Lotuspad's own agent as tools, Claude Code
 * and Codex through Lotuspad's local MCP server. Each method names the session that calls it, answers in words for
 * the model, and may block until the window has done what was asked; any thread.
 */
public interface Crew {

    /** The tools' names, as each backend lists them. */
    String LIST = "list_bots", SPAWN = "spawn_session", STATUS = "session_status", MESSAGE = "message_session";

    /** The bots session {@code session} may start a session with: each name, what it is for, and how it runs. */
    String bots(String session);

    /**
     * Starts a session run by bot {@code bot}, titled {@code title}, working on {@code prompt}, in a tab of its own; it
     * works on its own and the caller goes on. Answers with its id or why it did not start.
     */
    String spawn(String session, String bot, String title, String prompt);

    /** Where session {@code child} that {@code session} started is, with its last reply; all of them when blank. */
    String status(String session, String child);

    /** Tells session {@code child} that {@code session} started {@code text}: into its running turn, or as a request. */
    String message(String session, String child, String text);

    /** No crew: every call says so. */
    Crew NONE = new Crew() {
        private static final String NO = "Starting sessions is not available here.";

        @Override
        public String bots(String session) {
            return NO;
        }

        @Override
        public String spawn(String session, String bot, String title, String prompt) {
            return NO;
        }

        @Override
        public String status(String session, String child) {
            return NO;
        }

        @Override
        public String message(String session, String child, String text) {
            return NO;
        }
    };

    /** What the tools tell the model, shared by every backend. */
    final class Docs {
        public static final String LIST = "List the bots you can start a session with: each one's name, what it is"
                + " for, and the model, effort and mode it runs on.";
        public static final String SPAWN = "Start a new session run by one of the user's bots (see list_bots), in a"
                + " tab of its own. It works on its own while you go on; it does not know this conversation, so give"
                + " it everything it needs in the prompt. Answers with the new session's id.";
        public static final String STATUS = "Read where a session you started is: working, waiting for the user,"
                + " or done, with its last reply. Leave session empty to see all of them.";
        public static final String MESSAGE = "Tell a session you started more: it reads the text at its next step"
                + " when it is working, or takes it as its next request when it is idle.";
        public static final String BOT = "The bot's name, from list_bots";
        public static final String TITLE = "A short title for the new session's tab";
        public static final String PROMPT = "The work, with all it needs to know";
        public static final String SESSION = "The session's id, as spawn_session answered";
        public static final String TEXT = "What to tell it";

        private Docs() {
        }
    }
}
