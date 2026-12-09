package lotus.pad.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.a2ui.Json;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.McpServers;
import lotus.agent.McpStatus;
import lotus.agent.Outgoing;
import lotus.agent.PluginStore;
import lotus.agent.RateLimits;
import lotus.agent.References;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.opencode.OpenCode;
import lotus.agent.opencode.SignIn;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.agent.scope.ConsoleLogin;
import lotus.agent.scope.McpProbe;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.Importer;
import lotus.agent.setup.SetupStore;

/**
 * The coding agent as the editor sees it: start a request, answer a pause, stop, and the model
 * settings. The real one runs AgentScope ({@code lotus.agent.scope.Agents}); tests use a scripted
 * one. Methods that run the agent block until the run ends or pauses, so they are called from
 * commands, off the UI thread.
 */
public interface AgentPort {

  /**
   * Runs {@code request} in session {@code session} on {@code root}, reporting through {@code
   * emit}.
   */
  void run(Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit);

  /**
   * Runs {@code out}'s request in session {@code session}, whose model's memory is kept under
   * {@code memory}: the name of the file the session is kept in, the same in every launch. A
   * backend that keeps conversations between launches ({@link #backend()}) resumes the one {@code
   * out} names ({@link Outgoing#backend()}) and reads the request alone; one that does not, or that
   * lost it, reads {@link Outgoing#text()} — the conversation as text ending with the request when
   * the caller gave it, else the request. So the conversation reaches a backend that remembers it
   * once, and never leaves one that forgot it without it.
   */
  default void run(
      Path root,
      String session,
      String memory,
      Outgoing out,
      Session.Mode mode,
      Consumer<AgentEvent> emit) {
    run(root, session, out.text(), mode, emit);
  }

  /**
   * The name of the backend this port runs, as a session's {@link Session.Backend} keeps it and
   * {@link AgentEvent.Backend} reports it, so a session another backend ran last is told its
   * conversation again ({@link Session#ranElsewhere}); {@code ""} when the port does not say.
   */
  default String backend() {
    return "";
  }

  /**
   * The name of the backend that runs the model of {@code settings}, as {@link #backend()} names
   * it.
   */
  default String backend(AgentSettings settings) {
    return backend();
  }

  /**
   * Runs session {@code session} on {@code settings} (their provider, address, model and effort;
   * the keys are the ones in use) from its next run on, whatever {@link #configure} sets for the
   * others later. Any thread.
   */
  default void use(String session, AgentSettings settings) {}

  /** Answers the paused calls ({@code true} allows a call), reporting the rest of the run. */
  void answer(
      Path root,
      String session,
      Map<String, Boolean> allowed,
      Session.Mode mode,
      Consumer<AgentEvent> emit);

  /**
   * Answers as {@link #answer(Path, String, Map, Session.Mode, Consumer)}, an allowed call with an
   * input in {@code inputs} running with that input: the user's answers to the agent's questions
   * ({@link lotus.agent.Questions#answered}). A backend that cannot change a call's input answers
   * without them.
   */
  default void answer(
      Path root,
      String session,
      Map<String, Boolean> allowed,
      Map<String, String> inputs,
      Session.Mode mode,
      Consumer<AgentEvent> emit) {
    answer(root, session, allowed, mode, emit);
  }

  /** Stops the session's run. */
  void stop(String session);

  /**
   * Takes what session {@code session}'s backend said while it ran no turn: what comes between
   * turns is reported through {@code emit}, and a turn it started by itself (Claude Code taking in
   * a sub-agent's report or a background command's end) calls {@code woke} and is reported to its
   * end. Returns at once when nothing came; by default no backend starts turns by itself.
   *
   * @return whether such a turn ran
   */
  default boolean follow(String session, Runnable woke, Consumer<AgentEvent> emit) {
    return false;
  }

  /**
   * Whether session {@code session}'s backend may still start a turn by itself, so {@link #follow}
   * is worth asking.
   */
  default boolean follows(String session) {
    return false;
  }

  /**
   * Sends {@code text} into session {@code session}'s running turn as steer {@code id}: the model
   * reads it at its next step, and the run being reported says so with {@link AgentEvent.Steered}
   * before it ends. {@code false} when the backend will not take it into this turn (none is
   * running, the turn cannot be steered, the backend cannot steer): the caller sends it as a
   * request of its own instead. A steer taken is never kept for a later turn, so one the turn ends
   * without reading is the caller's again. Lotuspad asks about one steer at a time per session, in
   * the order they were sent. Blocks briefly; call it in a command.
   */
  default boolean steer(Path root, String session, String id, String text) {
    return false;
  }

  /**
   * Moves the command session {@code session}'s agent is running to the background: it goes on
   * running, the call answers at once with its output so far, and the agent can read or stop it
   * later. {@code call} is the command's tool call, which Claude Code needs; Lotuspad's own agent
   * moves the one it waits on. {@code false} when no command runs or the backend cannot do it. Call
   * it in a command.
   */
  default boolean background(Path root, String session, String call) {
    return false;
  }

  /**
   * Stops the command session {@code session}'s agent left running in the background under {@code
   * name} (Claude Code's task id, or the name Lotuspad's own agent gave it) and says how it ended,
   * in the words of a {@code stop_background} call: {@code No background command …} when nothing
   * runs it any more (a Claude Code process gone takes its tasks with it). Empty when the backend
   * cannot tell: Codex, or no answer in time. Call it in a command.
   */
  default Optional<String> stopBackground(Path root, String session, String name) {
    return Optional.empty();
  }

  /**
   * How Claude Code's MCP servers stood in {@code root}, as its last process there said (ADR 0104);
   * empty when it said nothing yet: it never ran there, or it is not installed. Reads what was
   * kept; call it in a command.
   */
  default Optional<List<McpStatus>> claudeMcp(Path root) {
    return Optional.empty();
  }

  /** The {@code claude} program Lotuspad runs, if it found one. Call it in a command. */
  default Optional<Path> claudeProgram() {
    return Optional.empty();
  }

  /**
   * Cancels the sign-in to Claude Code's MCP server {@code server} in {@code root}, if one runs.
   */
  default void cancelClaudeSignIn(Path root, String server) {}

  /**
   * Asks a short-lived Claude Code in {@code root} how its MCP servers stand. Blocks; call it in a
   * command.
   *
   * @throws IOException if Claude Code is not installed, cannot start or does not answer
   */
  default List<McpStatus> checkClaudeMcp(Path root) throws IOException {
    throw new IOException("Claude Code is not installed");
  }

  /**
   * Signs in to Claude Code's MCP server {@code server} in {@code root}: the page to sign in on is
   * handed to {@code open}, and Claude Code keeps what the sign-in gives, which Lotuspad never
   * reads; sessions' processes connect to the server again once it is signed in: those in {@code
   * root}, and for a server of the user's own (not a project's) those in every folder. Blocks until
   * the server connects or a few minutes pass; call it in a command.
   *
   * @return how the server stands at the end; empty when Lotuspad stopped the sign-in first (the
   *     user cancelled it, or Claude Code was closed, as signing out does)
   * @throws IOException if Claude Code is not installed, refuses the sign-in or does not answer
   */
  default Optional<McpStatus> signInClaudeMcp(Path root, String server, Consumer<String> open)
      throws IOException {
    throw new IOException("Claude Code is not installed");
  }

  /**
   * Whether Claude Code's own settings, with none of Lotuspad's flags, name MCP server {@code
   * server} for {@code root}, so that {@code claude mcp login} in a terminal can sign in to it.
   * Reads files; call it in a command.
   */
  default boolean claudeListsMcp(Path root, String server) {
    return false;
  }

  /** Whether a model is set up (a key, or a local address). */
  boolean ready();

  /** The model's name, for the composer. */
  String model();

  /** Saves {@code key} for the model and returns its name. */
  String saveKey(String key) throws IOException;

  /** The model settings in use. */
  default AgentSettings settings() {
    return new AgentSettings(AgentSettings.Provider.ANTHROPIC, "", model(), "");
  }

  /**
   * Uses {@code settings} and {@code options} from the next run on, saving the model settings (the
   * key included) for the next launch.
   */
  default void configure(AgentSettings settings, AgentOptions options) throws IOException {}

  /**
   * Whether signing in with an Anthropic Console account works here: the {@code ant} command line
   * is installed.
   */
  default boolean canSignIn() {
    return false;
  }

  /**
   * Signs in with an Anthropic Console account ({@code ant auth login}: the browser opens, and this
   * waits until the user finishes there), uses it from the next run on, and returns the model's
   * name. Usage is billed to that account's API usage.
   */
  default String signIn() throws IOException {
    throw new IOException("Install the Anthropic command line first: " + ConsoleLogin.INSTALL);
  }

  /**
   * Whether Claude Code is installed, so the agent can run on it (with the account it signs in to
   * itself).
   */
  default boolean canUseClaudeCode() {
    return false;
  }

  /**
   * The settings file whose sandbox keeps backend {@code backend}'s commands from writing a
   * repository's {@code .git}, if it runs them in one: Codex's {@code config.toml}, Claude Code's
   * {@code settings.json}; none for Lotuspad's own agent, whose commands run as the user.
   */
  default Optional<Path> sandboxSettings(String backend) {
    return Optional.empty();
  }

  /**
   * Lets backend {@code backend}'s sandbox write the {@code .git} of the repository around {@code
   * root} from its next command on, in {@link #sandboxSettings}, and returns that folder; runs git
   * and writes the file, so call it in a command.
   */
  default Path allowGitWrites(String backend, Path root) throws IOException {
    throw new IOException("This agent runs its commands without a sandbox");
  }

  /**
   * What backend {@code backend}'s account has used of its limits, asked of the backend now, off
   * the UI thread; none when the backend cannot say without a turn (Claude Code), has no limits
   * (Lotuspad's own agent), or was asked less than a minute ago.
   */
  default RateLimits readLimits(String backend) throws IOException {
    return RateLimits.NONE;
  }

  /**
   * What the user entered on generated surfaces ({@code GenUi}), by block key, as kept between
   * launches ({@link #saveForms}); none at first.
   */
  default Map<String, Json> savedForms() {
    return Map.of();
  }

  /** Keeps {@code forms} for the next launch. */
  default void saveForms(Map<String, Json> forms) throws IOException {}

  /**
   * The limits each backend last reported, as kept between launches ({@link #saveLimits}); none at
   * first.
   */
  default Map<String, RateLimits> savedLimits() {
    return Map.of();
  }

  /** Keeps {@code limits}, by backend, for the next launch. */
  default void saveLimits(Map<String, RateLimits> limits) throws IOException {}

  /** Whether OpenAI's Codex command line is installed, so the agent can run on it. */
  default boolean canUseCodex() {
    return false;
  }

  /**
   * Runs the agent on Codex from now on, signing Codex in first if it is not ({@code codex login}:
   * the browser opens on ChatGPT's sign-in, and this waits), and returns the model's name.
   */
  default String signInCodex() throws IOException {
    throw new IOException("Install Codex first: " + Codex.INSTALL);
  }

  /**
   * Forgets what the model was told in session {@code session}: its next request starts the model
   * afresh (after the session was rewound). The transcript is the caller's.
   */
  default void forget(String session) {}

  /**
   * {@link #forget(String)}, the session's memory being kept under {@code memory} (see {@link
   * #run}).
   */
  default void forget(String session, String memory) {
    forget(session);
  }

  /**
   * Deletes all the backend remembers of the session kept under {@code memory}: the user deleted
   * it.
   */
  default void discard(String memory) {}

  /**
   * What the agent in {@code root} may use besides Lotuspad's own tools; by default nothing. Reads
   * the disk.
   */
  default AgentSetup setup(Path root) {
    return AgentSetup.EMPTY;
  }

  /**
   * The user's settings folder ({@code ~/.lotuspad}), where new MCP servers, skills and commands
   * go; if any.
   */
  default Optional<Path> settingsFolder() {
    return Optional.empty();
  }

  /** Where the user's plugins and marketplaces are kept, if anywhere. */
  default Optional<PluginStore> plugins() {
    return Optional.empty();
  }

  /**
   * Builds the agents again at their next run, so changed plugins, skills and MCP servers are used.
   */
  default void reload() {}

  /**
   * Where Lotuspad keeps what the agent may use for every provider and how it is switched (ADR
   * 0082), if anywhere.
   */
  default Optional<SetupStore> setupStore() {
    return Optional.empty();
  }

  /**
   * Where the MCP servers' secrets are kept ({@link SetupStore#secrets}); a store that keeps
   * nothing when there is no setup.
   */
  default Secrets secrets() {
    return setupStore().map(SetupStore::secrets).orElse(Secrets.none());
  }

  /**
   * Connects to {@code server} once as the agent would, lists its tools and closes ({@link
   * McpProbe}); its references are resolved first, as a server of {@code namespace}, a missing one
   * or another server's secret failing it. Blocks up to {@link McpProbe#TIMEOUT}; call it in a
   * command. Fails here by default.
   */
  default McpProbe.Outcome probeMcp(McpServers.Server server, References.Namespace namespace) {
    return new McpProbe.Outcome.Failed("Servers cannot be tried here", List.of());
  }

  /**
   * Copies in what Claude Code and Codex have that was not imported yet (ADR 0082); nothing by
   * default. Reads and writes the disk; call it in a command.
   */
  default Importer.Result importSetup() {
    return new Importer.Result(List.of(), List.of());
  }

  /**
   * The slash commands the backend of {@code provider}, the one the asking session runs on, runs
   * itself in {@code root}, by name (Claude Code's skills, plugin commands and MCP prompts); none
   * by default, and none before the backend has started there.
   */
  default List<String> commands(Path root, AgentSettings.Provider provider) {
    return List.of();
  }

  /**
   * What a request of {@code session} in {@code root} carries (prompt, instruction files, skills,
   * tools, MCP servers, and the conversation when the backend holds it), as far as the backend the
   * session runs on tells; nothing by default. May start the agent; call it in a command.
   */
  default Context context(String session, Path root) throws IOException {
    return Context.EMPTY;
  }

  /**
   * The model's answer to {@code prompt}, asked once in {@code root} without tools or memory: how a
   * session is summed up when it is compacted. Blocks; call it in a command.
   */
  default String summarize(Path root, String prompt) throws IOException {
    throw new IOException("This agent cannot sum up a conversation");
  }

  /** Whether OpenCode is installed, so the agent can run on it (ADR 0083). */
  default boolean canUseOpenCode() {
    return false;
  }

  /**
   * Starts signing in to an OpenCode Console account through OpenCode's own server: the page to
   * open and what to enter there. Lotuspad never sees the account's credentials. Starts the server;
   * call it in a command.
   */
  default SignIn.Attempt startOpenCodeSignIn() throws IOException {
    throw new IOException("Install OpenCode first: " + OpenCode.INSTALL);
  }

  /**
   * Waits for {@code attempt} to end, asking OpenCode every two seconds; once signed in, runs the
   * agent on OpenCode from now on. Blocks for up to the attempt's ten minutes; call it in a
   * command.
   */
  default SignIn.Status finishOpenCodeSignIn(SignIn.Attempt attempt) throws IOException {
    throw new IOException("Install OpenCode first: " + OpenCode.INSTALL);
  }

  /**
   * Whether OpenCode holds an account, in a few words; asks OpenCode's server, so call it in a
   * command.
   */
  default String openCodeStatus() throws IOException {
    return "Not installed: " + OpenCode.INSTALL;
  }

  /** Whether Codex is signed in, in a few words; asks Codex, so call it in a command. */
  default String codexStatus() throws IOException {
    return "Codex is not installed";
  }

  /**
   * Whether Anthropic's Claude Code is signed in, and as whom, in a few words ({@code claude auth
   * status}); asks Claude Code, so call it in a command.
   */
  default String claudeCodeStatus() throws IOException {
    return "Not installed: " + ClaudeCode.INSTALL;
  }

  /**
   * Signs the command line {@code provider} runs on out of its account (Claude Code or Codex) and
   * tells whether it is signed in now, in the words of {@link #claudeCodeStatus} and {@link
   * #codexStatus}; blocks.
   */
  default String signOutOf(AgentSettings.Provider provider) throws IOException {
    throw new IOException("Nothing to sign out of");
  }

  /** Signs out of the Console account and goes back to the saved key, if any. */
  default void signOut() throws IOException {}

  /**
   * The models the service {@code settings} sends to lists ({@link lotus.agent.scope.Catalog}):
   * asked over the network, so call it in a command.
   */
  default List<Catalog.Entry> models(AgentSettings settings) throws IOException {
    return Catalog.fetch(
        settings,
        () -> {
          throw new IllegalStateException("Not signed in to an Anthropic Console account");
        });
  }

  /** The model lists kept from earlier launches, by host ({@link ModelLists}); none by default. */
  default Map<String, List<Catalog.Entry>> keptModels() throws IOException {
    return Map.of();
  }

  /** Keeps {@code lists} for the next launch; by default nothing is kept. */
  default void keepModels(Map<String, List<Catalog.Entry>> lists) throws IOException {}

  /** The user's bots ({@link Bots}), kept from earlier launches; none by default. */
  default List<Bots.Bot> bots() throws IOException {
    return List.of();
  }

  /** Keeps {@code bots} for the next launch; by default nothing is kept. */
  default void keepBots(List<Bots.Bot> bots) throws IOException {}

  /**
   * The sessions agents start ({@link lotus.agent.Crew}), as the window answers for them; {@link
   * lotus.agent.Crew#NONE} when this port gives its agents no such tools. The window serves it
   * ({@link CrewDesk#serve}).
   */
  default CrewDesk crew() {
    return CrewDesk.NONE;
  }

  /** No agent: never ready. */
  AgentPort NONE =
      new AgentPort() {
        @Override
        public void run(
            Path root,
            String session,
            String request,
            Session.Mode mode,
            Consumer<AgentEvent> emit) {
          emit.accept(new AgentEvent.Finished("No model is set up", false));
        }

        @Override
        public void answer(
            Path root,
            String session,
            Map<String, Boolean> allowed,
            Session.Mode mode,
            Consumer<AgentEvent> emit) {
          emit.accept(new AgentEvent.Finished("No model is set up", false));
        }

        @Override
        public void stop(String session) {}

        @Override
        public List<Catalog.Entry> models(AgentSettings settings) throws IOException {
          throw new IOException("No agent");
        }

        @Override
        public boolean ready() {
          return false;
        }

        @Override
        public String model() {
          return "";
        }

        @Override
        public String saveKey(String key) {
          return "";
        }
      };
}
