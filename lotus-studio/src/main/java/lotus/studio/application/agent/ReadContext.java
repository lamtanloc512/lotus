package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import lotus.agent.Context;
import lotus.studio.application.Request;

/**
 * Reading what session {@code session}'s backend loads in front of its requests in {@code root}:
 * its system prompt, instruction files, skills, subagents, tools and MCP servers. Value type.
 */
public record ReadContext(Path root, String session) implements Request<Context> {

  public ReadContext {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
  }
}
