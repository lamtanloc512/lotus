package lotus.agent.cli;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.Todo;

/** Says hello, plans, asks to edit, and edits once allowed. */
final class ScriptedEngine implements Engine {
    final List<String> requests = new ArrayList<>();
    final List<Map<String, Boolean>> answers = new ArrayList<>();
    boolean closed;

    @Override
    public void run(String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
        requests.add(request);
        emit.accept(new AgentEvent.Text("b1", "Hello."));
        emit.accept(new AgentEvent.Todos(List.of(new Todo("Edit a.txt", Todo.State.ACTIVE))));
        emit.accept(new AgentEvent.ToolCall("c1", "edit_file", "{\"path\":\"a.txt\"}", "a.txt"));
        emit.accept(new AgentEvent.Approval("r1", List.of("c1")));
    }

    @Override
    public void answer(String session, Map<String, Boolean> allowed, Session.Mode mode, Consumer<AgentEvent> emit) {
        answers.add(allowed);
        if (allowed.getOrDefault("c1", false)) {
            emit.accept(new AgentEvent.FileChanged("a.txt", "old\n", "new\n"));
            emit.accept(new AgentEvent.ToolResult("c1", "Edited a.txt", AgentEvent.Outcome.DONE));
        } else {
            emit.accept(new AgentEvent.ToolResult("c1", "The user said no.", AgentEvent.Outcome.DENIED));
        }
        emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void stop(String session) {
    }

    @Override
    public void close() {
        closed = true;
    }
}
