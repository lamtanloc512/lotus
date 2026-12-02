package lotus.agent.scope;

import java.util.List;
import java.util.Objects;

/**
 * How the agent works, beside its model: how many steps a run may take, what it may do without asking (command
 * patterns such as {@code mvn test} or {@code git *}, and {@code edit:} and {@code fetch:} rules, see
 * {@link lotus.agent.Permissions}), and
 * whether it reads instructions: the user's own {@code ~/.lotuspad/AGENTS.md}, then the project's
 * {@code AGENTS.md} (or {@code CLAUDE.md} when there is none). Value type.
 */
public record AgentOptions(int maxSteps, List<String> allowedCommands, boolean readAgentsMd) {

    /** 60 steps, no command allowed without asking, instructions read. */
    public static final AgentOptions DEFAULT = new AgentOptions(60, List.of(), true);

    public AgentOptions {
        if (maxSteps < 1) {
            throw new IllegalArgumentException("a run needs at least one step, got " + maxSteps);
        }
        allowedCommands = allowedCommands.stream().map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
        Objects.requireNonNull(allowedCommands, "allowedCommands");
    }

    /** These options allowing {@code rules} too. */
    public AgentOptions allow(List<String> rules) {
        var list = new java.util.ArrayList<>(allowedCommands);
        list.addAll(rules);
        return new AgentOptions(maxSteps, list, readAgentsMd);
    }
}
