package lotus.agent.scope;

import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.Model;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.filesystem.spec.LocalFilesystemSpec;
import io.agentscope.harness.agent.memory.compaction.ToolResultEvictionConfig;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * How Lotuspad's main agent is built on AgentScope's {@link HarnessAgent}: Lotuspad's prompt,
 * tools, permission rules and steering, and of the harness its state store; from {@link #EVICT_AT}
 * characters, tool results moved out of the context into files of the workspace. AgentScope's
 * compaction runs from Lotuspad's own guard against a full window ({@link WindowGuard}), not from
 * the harness's middleware. Every other part of it is off: its file, shell and web tools (ours
 * carry checkpoints, hooks and the permission rules), memory, the workspace's context files,
 * {@code @path} expansion, skills, subagents, {@code tools.json}, the transcript and tracing.
 *
 * <p>The harness keeps its own files under {@code workspace}, which is never inside the project:
 * the project is the read-only lower layer of its file system, and nothing of the harness writes
 * there.
 *
 * <p>Pure apart from {@link #build}, which makes a new agent each time it is called.
 */
final class Harness {

  private Harness() {}

  /**
   * The agent's name: also the user id's partner in its state store and the folder of its evicted
   * results.
   */
  static final String NAME = "lotus";

  /**
   * A tool the harness always registers for background work Lotuspad never starts. Removed after
   * building.
   */
  static final String WAIT_ASYNC = "wait_async_results";

  /**
   * The workspace's folder of tool results taken out of the context, as the notice that replaces
   * one names it.
   */
  static final String EVICTED = ToolResultEvictionConfig.DEFAULT_EVICTION_PATH;

  /**
   * The size, in characters, from which a tool's result leaves the context for a file in the
   * workspace, leaving its first and last 2,000 characters and the path {@code read_file} reads it
   * by. It is above all that our own tools return as they are asked by default ({@code execute}
   * cuts its output at 30,000, {@code grep_files} at 20,000, {@code web_fetch} at 20,000 unless
   * asked for more; {@code read_file} is never evicted), so what leaves is what would otherwise
   * stay in every later request at full size: an MCP server's result, a page fetched with a larger
   * {@code max_chars}, a background command's tail (up to 64 K), a subagent's long answer. About
   * 8,000 tokens.
   */
  static final int EVICT_AT = 32_000;

  /**
   * The room a turn keeps below the model's window for the summary and the steps after it, in
   * tokens.
   */
  static final int RESERVE = 20_000;

  /**
   * The size of a request, in the backend's tokens, from which a turn sums its conversation up
   * before the model's next step ({@link WindowGuard}), so that a turn that outgrows the window
   * goes on: never below the share at which Lotuspad offers a summary when a turn ends ({@code
   * sharePercent} of {@code window}, {@link lotus.agent.CompactAt}), where that offer is the way,
   * and otherwise {@link #RESERVE} below the window. {@code 0}, no guard, when the window is not
   * known, as Lotuspad's own compaction does then. Pure.
   *
   * <p>Laws ({@code HarnessLawsTest}): zero exactly when the window is not known; otherwise at
   * least the share of the window and below the window.
   */
  static int guardAt(int window, int sharePercent) {
    if (window <= 0) {
      return 0;
    }
    int share = (int) Math.ceil(window * (Math.clamp(sharePercent, 0, 100) / 100.0));
    return Math.min(window - 1, Math.max(share, window - RESERVE));
  }

  /**
   * What the main agent is made of.
   *
   * @param system the system prompt
   * @param model the model, which retries by itself ({@link Resilient}), so the agent makes one
   *     attempt
   * @param toolkit the tools; the agent works on a copy taken now, so register tools before
   *     building
   * @param permissions the permission rules
   * @param maxSteps the most reasoning steps of one run
   * @param middlewares Lotuspad's middleware, outermost first: the steers, then the guard against a
   *     full window
   * @param workspace where the harness keeps its files, outside the project
   * @param project the project folder
   * @param store where each session's conversation is kept
   * @param evictAt the size from which a tool result leaves the context ({@link #EVICT_AT}); {@code
   *     0}: never
   */
  record Parts(
      String system,
      Model model,
      Toolkit toolkit,
      PermissionContextState permissions,
      int maxSteps,
      List<MiddlewareBase> middlewares,
      Path workspace,
      Path project,
      AgentStateStore store,
      int evictAt) {
    Parts {
      Objects.requireNonNull(system, "system");
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(toolkit, "toolkit");
      Objects.requireNonNull(permissions, "permissions");
      middlewares = List.copyOf(middlewares);
      Objects.requireNonNull(workspace, "workspace");
      Objects.requireNonNull(project, "project");
      Objects.requireNonNull(store, "store");
      if (evictAt < 0) {
        throw new IllegalArgumentException("evictAt is never negative: " + evictAt);
      }
    }
  }

  /** A new agent of {@code p}. */
  static HarnessAgent build(Parts p) {
    var builder =
        HarnessAgent.builder()
            .name(NAME)
            .sysPrompt(p.system())
            .model(p.model())
            .toolkit(p.toolkit())
            .modelExecutionConfig(ExecutionConfig.builder().maxAttempts(1).build())
            .permissionContext(p.permissions())
            .maxIters(p.maxSteps())
            .middlewares(p.middlewares())
            .stateStore(p.store())
            .workspace(p.workspace())
            .disableCompaction() // the guard against a full window is Lotuspad's own: WindowGuard
            .filesystem(
                new LocalFilesystemSpec()
                    .project(p.project())
                    .projectWritable(false)
                    .isolationScope(IsolationScope.AGENT))
            .enableAgentTracingLog(false)
            .disableFilesystemTools()
            .disableShellTool()
            .disableWebTools()
            .disableMemoryTools()
            .disableMemoryHooks()
            .disableTranscript()
            .disableWorkspaceContext()
            .disableAtPathExpansion()
            .disableSubagents()
            .disableDynamicSubagents()
            .disableDynamicSkills()
            .disableDefaultWorkspaceSkills()
            .disableToolsConfig();
    if (p.evictAt() > 0) {
      builder.toolResultEviction(
          ToolResultEvictionConfig.builder().maxResultChars(p.evictAt()).build());
    } else {
      builder.disableToolResultEviction();
    }
    var agent = builder.build();
    agent.getToolkit().removeTool(WAIT_ASYNC);
    return agent;
  }
}
