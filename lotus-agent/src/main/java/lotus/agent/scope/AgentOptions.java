package lotus.agent.scope;

import java.util.List;
import java.util.Objects;

/**
 * How the agent works, beside its model: how many steps a run may take, the shell commands it may run
 * without asking (patterns such as {@code mvn test} or {@code git *}, see {@link lotus.agent.Commands}), and
 * whether it reads the folder's {@code AGENTS.md} as instructions. Value type.
 */
public record AgentOptions(int maxSteps, List<String> allowedCommands, boolean readAgentsMd) {

    /** 60 steps, no command allowed without asking, AGENTS.md read. */
    public static final AgentOptions DEFAULT = new AgentOptions(60, List.of(), true);

    public AgentOptions {
        if (maxSteps < 1) {
            throw new IllegalArgumentException("a run needs at least one step, got " + maxSteps);
        }
        allowedCommands = allowedCommands.stream().map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
        Objects.requireNonNull(allowedCommands, "allowedCommands");
    }
}
