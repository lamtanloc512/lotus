package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Session;
import lotus.pad.BackgroundTasks.State;
import lotus.pad.BackgroundTasks.Task;
import org.junit.jupiter.api.Test;

class BackgroundTasksTest {

  private static Session.Tool tool(
      String call, String name, String input, Session.ToolState state, String output) {
    return new Session.Tool(call, name, input, "", state, output);
  }

  private static Session.Tool done(String call, String name, String input, String output) {
    return tool(call, name, input, Session.ToolState.DONE, output);
  }

  @Test
  void lotuspadsStartedCommandsRunUntilAReadOrStopSaysOtherwise() {
    var items =
        List.<Session.Item>of(
            done(
                "a",
                "start_background",
                "{\"command\":\"npm run dev\",\"name\":\"dev\"}",
                "dev is running (pid 7). Latest output:\nready"),
            done(
                "b",
                "start_background",
                "{\"command\":\"make watch\",\"name\":\"watch\"}",
                "watch is starting, no output yet."),
            done(
                "c",
                "read_background",
                "{\"name\":\"watch\"}",
                "watch is ended with exit code 2. Latest output:\nboom"),
            done(
                "d",
                "start_background",
                "{\"command\":\"x\",\"name\":\"bad\"}",
                "bad is did not start: no x"),
            done(
                "e",
                "stop_background",
                "{\"name\":\"dev\"}",
                "dev is stopped (signal 9). Latest output:\nready"));
    assertThat(BackgroundTasks.of(items))
        .containsExactly(
            new Task("d", "bad", "x", State.FAILED),
            new Task("b", "watch", "make watch", State.ENDED),
            new Task("a", "dev", "npm run dev", State.STOPPED));
  }

  @Test
  void claudeCodesBackgroundCommandsAreKnownByTheirId() {
    var items =
        List.<Session.Item>of(
            done(
                "t1",
                "execute",
                "{\"command\":\"mvn test\",\"run_in_background\":true}",
                "Command running in background with ID: bbn577kll. Output is being written to:"
                    + " /tmp/x"),
            done("t2", "execute", "{\"command\":\"ls\"}", "a\nb"),
            done(
                "t3",
                "execute",
                "{\"command\":\"sleep 99\",\"run_in_background\":true}",
                "Command running in background with ID: k2. Output is being written to: /tmp/y"),
            done(
                "t4",
                "BashOutput",
                "{\"bash_id\":\"bbn577kll\"}",
                "<status>completed</status><exit_code>0</exit_code>"),
            done("t5", "KillShell", "{\"shell_id\":\"k2\"}", "Killed"));
    assertThat(BackgroundTasks.of(items))
        .containsExactly(
            new Task("t3", "k2", "sleep 99", State.STOPPED),
            new Task("t1", "bbn577kll", "mvn test", State.ENDED));
  }

  @Test
  void aCommandTheUserMovedToTheBackgroundIsOneAndADeniedStartIsNone() {
    var items =
        List.<Session.Item>of(
            done(
                "m",
                "execute",
                "{\"command\":\"./gradlew run\"}",
                "The user moved it to the background as command-1; it goes on running.\n"
                    + "Output so far:\n"),
            tool(
                "n",
                "start_background",
                "{\"command\":\"rm -rf /\",\"name\":\"nope\"}",
                Session.ToolState.DENIED,
                ""),
            tool(
                "o", "read_background", "{\"name\":\"command-1\"}", Session.ToolState.RUNNING, ""));
    assertThat(BackgroundTasks.of(items))
        .containsExactly(new Task("m", "command-1", "./gradlew run", State.RUNNING));
  }

  @Test
  void aNameStartedAgainIsItsNewestStart() {
    var items =
        List.<Session.Item>of(
            done(
                "a",
                "start_background",
                "{\"command\":\"v1\",\"name\":\"dev\"}",
                "dev is running (pid 1)."),
            done("b", "stop_background", "{\"name\":\"dev\"}", "dev is stopped (signal 9)."),
            done(
                "c",
                "start_background",
                "{\"command\":\"v2\",\"name\":\"dev\"}",
                "dev is running (pid 2)."));
    assertThat(BackgroundTasks.of(items))
        .containsExactly(new Task("c", "dev", "v2", State.RUNNING));
  }

  @Test
  void claudeCodesTaskNotificationEndsItsTask() {
    var items =
        List.<Session.Item>of(
            done(
                "t1",
                "execute",
                "{\"command\":\"mvn test\",\"run_in_background\":true}",
                "Command running in background with ID: b6p8yrhph. Output is being written to:"
                    + " /tmp/x"),
            done(
                "t2",
                "execute",
                "{\"command\":\"sleep 9\",\"run_in_background\":true}",
                "Command running in background with ID: bq1. Output is being written to: /tmp/y"),
            done(
                "task-end-b6p8yrhph",
                "TaskOutput",
                "{\"task_id\":\"b6p8yrhph\"}",
                "<status>completed</status>\nBackground command \"tests\" completed (exit code 0)"),
            done("task-end-bq1", "TaskOutput", "{\"task_id\":\"bq1\"}", "<status>killed</status>"));
    assertThat(BackgroundTasks.of(items))
        .extracting(Task::state)
        .containsExactly(State.STOPPED, State.ENDED);
  }

  @Test
  void whatASessionReadBackLeftRunningEndedWithTheAppThatRanIt() {
    var items =
        List.<Session.Item>of(
            done(
                "t1",
                "execute",
                "{\"command\":\"mvn test\",\"run_in_background\":true}",
                "Command running in background with ID: old1. Output is being written to: /tmp/x"),
            done(
                "t2",
                "start_background",
                "{\"name\":\"server\",\"command\":\"npm start\"}",
                "server is running"),
            done(
                "t3",
                "execute",
                "{\"command\":\"sleep 9\",\"run_in_background\":true}",
                "Command running in background with ID: new1. Output is being written to: /tmp/y"));
    assertThat(BackgroundTasks.of(items, 2))
        .extracting(Task::name, Task::state)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("new1", State.RUNNING),
            org.assertj.core.groups.Tuple.tuple("server", State.ENDED),
            org.assertj.core.groups.Tuple.tuple("old1", State.ENDED));
    assertThat(BackgroundTasks.of(items, 0)).extracting(Task::state).containsOnly(State.RUNNING);
  }
}
