package lotus.agent;

/**
 * Sessions an agent starts and talks to: the window's other tabs, each run by one of the user's bots (a model, an
 * effort, a mode and instructions). Every backend reaches it the same way: Lotuspad's own agent as tools, Claude Code
 * and Codex through Lotuspad's local MCP server. Each method names the session that calls it, answers in words for
 * the model, and may block until the window has done what was asked; any thread.
 */
public interface Crew {

    /** The tools' names, as each backend lists them. */
    String LIST = "list_bots", SPAWN = "spawn_session", STATUS = "session_status", MESSAGE = "message_session",
            SAVE_BOT = "save_bot", DELETE_BOT = "delete_bot";

    /** The fields {@link #saveBot} reads, all text. */
    java.util.List<String> BOT_FIELDS = java.util.List.of("id", "name", "role", "instructions", "provider", "model",
            "effort", "mode", "worktree");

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

    /**
     * Proposes to the user to add bot {@code fields} (or change the bot whose id it names): Lotuspad opens it in the
     * bot's dialog, filled in, and waits for the user to save it, change it, or not. Answers with what the user did.
     */
    String saveBot(String session, java.util.Map<String, String> fields);

    /** Proposes to the user to delete bot {@code id}, and answers with what the user did. */
    String deleteBot(String session, String id);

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

        @Override
        public String saveBot(String session, java.util.Map<String, String> fields) {
            return NO;
        }

        @Override
        public String deleteBot(String session, String id) {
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
        public static final String SAVE_BOT = "Propose a bot to the user: a way to run sessions (provider, model,"
                + " effort, mode, instructions). Lotuspad opens it in the bot's dialog, filled in; the user saves it,"
                + " changes it, or not, and you are told which. Give an id to change an existing bot. See list_bots for"
                + " the providers and models there are.";
        public static final String DELETE_BOT = "Propose to the user to delete one of their bots; you are told whether"
                + " they did.";
        public static final String BOT_ID = "The id of the bot to change, from list_bots; leave empty for a new bot";
        public static final String BOT_NAME = "The bot's name, short (reviewer, test-writer)";
        public static final String BOT_ROLE = "What it is for, one line: what an agent reads to choose it";
        public static final String BOT_INSTRUCTIONS = "What each session it runs is told before its task";
        public static final String BOT_PROVIDER = "Where it runs: a provider list_bots names (Claude Code, Codex,"
                + " Anthropic, OpenRouter...)";
        public static final String BOT_MODEL = "The model, from list_bots; empty for the provider's default";
        public static final String BOT_EFFORT = "low, medium, high or extra";
        public static final String BOT_MODE = "ask, edits, plan or auto: what its sessions may do without asking";
        public static final String BOT_WORKTREE = "true for each session it runs to work in a git worktree of its own";
        public static final String BOT = "The bot's name, from list_bots";
        public static final String TITLE = "A short title for the new session's tab";
        public static final String PROMPT = "The work, with all it needs to know";
        public static final String SESSION = "The session's id, as spawn_session answered";
        public static final String TEXT = "What to tell it";

        private Docs() {
        }
    }
}
