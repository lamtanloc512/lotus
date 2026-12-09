package lotus.agent.scope;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lotus.agent.CompactAt;
import lotus.agent.Sandbox;

/**
 * How the agent works, beside its model: how many steps a run may take, what it may do without
 * asking (command patterns such as {@code mvn test} or {@code git *}, and {@code edit:} and {@code
 * fetch:} rules, see {@link lotus.agent.Permissions}), and whether it reads instructions: the
 * user's own {@code ~/.lotuspad/AGENTS.md}, then the project's {@code AGENTS.md} (or {@code
 * CLAUDE.md} when there is none), and how full the context may get before the conversation is
 * summed up ({@link CompactAt}), and whether an answer given with steps of the plan still open has
 * the agent review them once ({@link lotus.agent.PlanReview}), and whether it is told how to write
 * generative UI ({@link lotus.agent.UiBlocks}), and whether its commands run in the OS sandbox and
 * may use the network and which folders they may write in besides the defaults (ADR 0103). Value
 * type.
 */
public record AgentOptions(
    int maxSteps,
    List<String> allowedCommands,
    boolean readAgentsMd,
    CompactAt compactAt,
    boolean planReminder,
    boolean generativeUi,
    Sandbox.Options sandbox) {

  /**
   * 100 steps, no command allowed without asking, instructions read, summed up at the default
   * shares.
   */
  public static final AgentOptions DEFAULT = new AgentOptions(100, List.of(), true);

  /** These options summing the conversation up at the default shares. */
  public AgentOptions(int maxSteps, List<String> allowedCommands, boolean readAgentsMd) {
    this(maxSteps, allowedCommands, readAgentsMd, CompactAt.DEFAULT);
  }

  /** These options with commands sandboxed, the network on. */
  public AgentOptions(
      int maxSteps,
      List<String> allowedCommands,
      boolean readAgentsMd,
      CompactAt compactAt,
      boolean planReminder,
      boolean generativeUi) {
    this(
        maxSteps,
        allowedCommands,
        readAgentsMd,
        compactAt,
        planReminder,
        generativeUi,
        Sandbox.Options.DEFAULT);
  }

  /** These options telling the agent how to write generative UI. */
  public AgentOptions(
      int maxSteps,
      List<String> allowedCommands,
      boolean readAgentsMd,
      CompactAt compactAt,
      boolean planReminder) {
    this(maxSteps, allowedCommands, readAgentsMd, compactAt, planReminder, true);
  }

  /** These options reminding the agent of its plan. */
  public AgentOptions(
      int maxSteps, List<String> allowedCommands, boolean readAgentsMd, CompactAt compactAt) {
    this(maxSteps, allowedCommands, readAgentsMd, compactAt, true);
  }

  public AgentOptions {
    if (maxSteps < 1) {
      throw new IllegalArgumentException("a run needs at least one step, got " + maxSteps);
    }
    allowedCommands =
        allowedCommands.stream().map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    Objects.requireNonNull(allowedCommands, "allowedCommands");
    Objects.requireNonNull(compactAt, "compactAt");
    Objects.requireNonNull(sandbox, "sandbox");
  }

  /** These options summing the conversation up at {@code at}. */
  public AgentOptions compactAt(CompactAt at) {
    return new AgentOptions(
        maxSteps, allowedCommands, readAgentsMd, at, planReminder, generativeUi, sandbox);
  }

  /** These options reminding the agent of its plan's open steps, or not. */
  public AgentOptions planReminder(boolean on) {
    return new AgentOptions(
        maxSteps, allowedCommands, readAgentsMd, compactAt, on, generativeUi, sandbox);
  }

  /** These options allowing {@code rules} too. */
  public AgentOptions allow(List<String> rules) {
    var list = new ArrayList<>(allowedCommands);
    list.addAll(rules);
    return new AgentOptions(
        maxSteps, list, readAgentsMd, compactAt, planReminder, generativeUi, sandbox);
  }

  /** These options telling the agent how to write generative UI, or not. */
  public AgentOptions generativeUi(boolean on) {
    return new AgentOptions(
        maxSteps, allowedCommands, readAgentsMd, compactAt, planReminder, on, sandbox);
  }

  /** These options running commands in the OS sandbox, or not. */
  public AgentOptions sandbox(boolean on) {
    return sandbox(sandbox.on(on));
  }

  /** These options letting sandboxed commands use the network, or not. */
  public AgentOptions sandboxNetwork(boolean on) {
    return sandbox(sandbox.network(on));
  }

  /**
   * These options letting sandboxed commands write in {@code folders} too, as the user wrote them.
   */
  public AgentOptions sandboxFolders(List<String> folders) {
    return sandbox(sandbox.folders(folders));
  }

  /** These options with the sandbox as {@code options} says. */
  public AgentOptions sandbox(Sandbox.Options options) {
    return new AgentOptions(
        maxSteps, allowedCommands, readAgentsMd, compactAt, planReminder, generativeUi, options);
  }
}
