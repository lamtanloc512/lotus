package lotus.studio.application.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Dispatcher;
import lotus.studio.application.Performer;
import lotus.studio.application.Request;
import lotus.studio.application.files.CopyText;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.ProjectSessions;
import lotus.studio.domain.agent.SessionFile;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * The sessions kept between launches, asked at the times the panel changes: a folder that opens has
 * its sessions read back one by one and listed first, a step of a transcript is written and a
 * streamed word is not, a closed session's file is forgotten, and a request sent in a session read
 * back is run with the conversation it had. The performers here keep the sessions in memory, as the
 * disk does.
 */
class AgentSessionsTest {

  private static final Path ROOT = Path.of("/tmp/studio-sessions-test");

  /** What the clock reads: the sessions' ages count from it. */
  private static final long NOW = 1_764_759_071_000L;

  /** The sessions a folder keeps, in memory: what the performers would read and write. */
  private final Map<String, SavedSession> kept = new LinkedHashMap<>();

  /** The runs asked for, as the conversation each was given. */
  private final List<Session> runs = new ArrayList<>();

  /** The sessions whose file cannot be read, as a damaged one is listed. */
  private final Set<String> damaged = new HashSet<>();

  private final AgentHandler handler = new AgentHandler();

  private final Dispatcher dispatcher =
      Dispatcher.of(
          List.of(handler),
          List.of(),
          List.of(
              new Performer<RunAgent>() {
                @Override
                public Class<RunAgent> performs() {
                  return RunAgent.class;
                }

                @Override
                public Object perform(RunAgent request) {
                  runs.add(request.session());
                  return null;
                }
              },
              fake(StopAgent.class),
              fake(AnswerAgent.class),
              fake(CopyText.class),
              new Performer<ListSessions>() {
                @Override
                public Class<ListSessions> performs() {
                  return ListSessions.class;
                }

                @Override
                public Object perform(ListSessions request) {
                  var files = new ArrayList<SessionFile>();
                  kept.forEach((id, saved) ->
                      files.add(
                          new SessionFile(
                              id,
                              damaged.contains(id)
                                  ? Result.err("line 3: a text that does not read")
                                  : Result.ok(saved.summary()))));
                  return files;
                }
              },
              new Performer<LoadSession>() {
                @Override
                public Class<LoadSession> performs() {
                  return LoadSession.class;
                }

                @Override
                public Object perform(LoadSession request) throws Exception {
                  var saved = kept.get(request.id());
                  if (saved == null) {
                    throw new IOException("session " + request.id() + " is not kept here");
                  }
                  return saved;
                }
              },
              new Performer<SaveSession>() {
                @Override
                public Class<SaveSession> performs() {
                  return SaveSession.class;
                }

                @Override
                public Object perform(SaveSession request) {
                  kept.put(request.id(), new SavedSession(request.session(), ROOT.toString(), NOW));
                  return NOW;
                }
              },
              new Performer<DeleteSession>() {
                @Override
                public Class<DeleteSession> performs() {
                  return DeleteSession.class;
                }

                @Override
                public Object perform(DeleteSession request) {
                  kept.remove(request.id());
                  return true;
                }
              },
              fake(RewindSession.class),
              fake(SteerAgent.class),
              fake(BackgroundCommand.class),
              fake(SumUp.class),
              fake(ForgetMemory.class),
              fake(ReadContext.class),
              fake(MakeWorktree.class),
              new Performer<ReadClock>() {
                @Override
                public Class<ReadClock> performs() {
                  return ReadClock.class;
                }

                @Override
                public Object perform(ReadClock request) {
                  return NOW;
                }
              }));

  /** A performer that asks nothing of the session kept: its answer is never read here. */
  private static <R extends Request<?>> Performer<R> fake(Class<R> performs) {
    return new Performer<R>() {
      @Override
      public Class<R> performs() {
        return performs;
      }

      @Override
      public Object perform(R request) {
        return null;
      }
    };
  }

  /** A studio on {@link #ROOT}, with the agent's panel beside the editor. */
  private static Studio at() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(ROOT),
            Map.of(),
            Set.of(),
            Optional.empty(),
            s.folder().facts(),
            s.folder().panel());
    return s.folder(folder).agent(s.agent().beside(true));
  }

  /**
   * {@code first} and every message its requests answer, through the dispatcher, until nothing is
   * asked: the loop runs each command's work and folds what it answers back as a message.
   */
  private Studio until(Studio s, Message first) {
    var state = s;
    var queue = new ArrayDeque<Message>();
    queue.add(first);
    for (int guard = 0; !queue.isEmpty() && guard < 200; guard++) {
      var next = dispatcher.run(state, queue.poll());
      state = next.state();
      for (var leaf : next.cmd().leaves()) {
        if (leaf instanceof Cmd.Perform<?, Message>) {
          queue.add(answered(leaf));
        }
      }
    }
    return state;
  }

  /** The message {@code leaf} answers once its work ran, or the error it failed with. */
  @SuppressWarnings("unchecked")
  private static Message answered(Cmd.Leaf<Message> leaf) {
    var perform = (Cmd.Perform<Object, Message>) leaf;
    try {
      return perform.toMessage().apply(Result.ok(perform.work().call()));
    } catch (Exception e) {
      return perform.toMessage().apply(Result.err(e.getMessage()));
    }
  }

  /** A session of the folder, as its file would hold it: the request asked and the reply, done. */
  private void keep(String id, String request) {
    var session = Session.start(id, Session.Mode.ASK).ask(request);
    session = Session.apply(session, new AgentEvent.Text("b1", "Done with " + request));
    session = Session.apply(session, new AgentEvent.Finished("", false));
    kept.put(id, new SavedSession(session, ROOT.toString(), NOW - (10 - kept.size()) * 60_000L));
  }

  @Test
  void aFolderOpenedBringsItsSessionsBackWithTheirTranscriptAndDrafts() {
    keep("s2", "first");
    keep("s5", "second");
    var opened =
        until(
            at(),
            new AgentMessage.Restore(
                Optional.of(ROOT), List.of("s2", "s5"), 1, Map.of("s5", "half a request")));

    var a = opened.agent();
    assertThat(a.sessions()).extracting(Session::id).containsExactly("s2", "s5");
    assertThat(a.current()).isEqualTo(1);
    assertThat(a.sessions().getFirst().items())
        .containsExactly(new Session.User("first"), new Session.Reply("b1", "Done with first"));
    assertThat(a.draft()).isEqualTo("half a request");
    assertThat(a.made()).isEqualTo(6);
  }

  @Test
  void aFolderWithNoSessionsKeptComesBackEmpty() {
    var s = at();
    var opened = until(s, new AgentMessage.Restore(Optional.of(ROOT), List.of(), -1, Map.of()));

    assertThat(opened.agent().sessions()).hasSize(1);
    assertThat(opened.agent().session().items()).isEmpty();
  }

  @Test
  void aSessionTheWindowNamesButNeverWroteComesBackAsTheTabItWas() {
    var opened =
        until(
            at(),
            new AgentMessage.Restore(Optional.of(ROOT), List.of("s3"), 0, Map.of("s3", "typed")));

    assertThat(opened.agent().sessions()).extracting(Session::id).containsExactly("s3");
    assertThat(opened.agent().session().items()).isEmpty();
    assertThat(opened.agent().draft()).isEqualTo("typed");
  }

  @Test
  void aFolderWhoseWindowNamedNoneBringsBackTheOnesItKept() {
    keep("s2", "first");
    keep("s5", "second");
    var opened = until(at(), new AgentMessage.Restore(Optional.of(ROOT), List.of(), -1, Map.of()));

    assertThat(opened.agent().sessions()).extracting(Session::id).containsExactly("s2", "s5");
    assertThat(opened.agent().session().id()).isEqualTo("s5");
  }

  @Test
  void aTranscriptIsWrittenWhenAStepEndsAndNotWhileTextStreams() {
    var s = at();
    var sent = until(s, new AgentMessage.Draft("do it"));
    sent = until(sent, new AgentMessage.Send());
    assertThat(kept).containsKey("s1");
    assertThat(kept.get("s1").session().items()).contains(new Session.User("do it"));

    var before = kept.get("s1").session();
    var streamed =
        until(sent, new AgentMessage.Event("s1", new AgentEvent.Text("b1", "thinking about it")));
    assertThat(kept.get("s1").session()).isEqualTo(before);
    assertThat(streamed.agent().session().items()).anyMatch(item -> item instanceof Session.Reply);

    var stepped =
        until(
            streamed,
            new AgentMessage.Event(
                "s1", new AgentEvent.ToolCall("c1", "read_file", "{}", "Pad.java")));
    assertThat(kept.get("s1").session().items()).isEqualTo(stepped.agent().session().items());
  }

  @Test
  void aRequestSentInARestoredSessionRunsWithTheConversationItHad() {
    keep("s5", "first");
    var opened =
        until(at(), new AgentMessage.Restore(Optional.of(ROOT), List.of("s5"), 0, Map.of()));
    var sent = until(opened, new AgentMessage.Draft("and again"));
    sent = until(sent, new AgentMessage.Send());

    assertThat(runs).hasSize(1);
    assertThat(runs.getFirst().items()).first().isEqualTo(new Session.User("first"));
    assertThat(runs.getFirst().items()).doesNotContain(new Session.User("and again"));
  }

  @Test
  void aSessionClosedIsForgottenAndItsFileWithIt() {
    keep("s2", "first");
    keep("s5", "second");
    var opened =
        until(at(), new AgentMessage.Restore(Optional.of(ROOT), List.of("s2", "s5"), 0, Map.of()));
    var closed = until(opened, new AgentMessage.Close("s5"));

    assertThat(kept).containsOnlyKeys("s2");
    assertThat(closed.agent().sessions()).extracting(Session::id).containsExactly("s2");
    assertThat(closed.notice()).isEmpty();
  }

  @Test
  void aSessionThatCannotBeReadIsSaidAndComesBackEmpty() {
    keep("s2", "first");
    damaged.add("s2");
    var opened =
        until(at(), new AgentMessage.Restore(Optional.of(ROOT), List.of("s2"), 0, Map.of()));

    assertThat(opened.notice()).contains("1 session kept for this folder cannot be read");
    assertThat(opened.agent().sessions()).extracting(Session::id).containsExactly("s2");
    assertThat(opened.agent().session().items()).isEmpty();
  }

  @Test
  void aFolderOtherThanTheOneOpenNowAsksNothing() {
    var opened =
        until(
            at(),
            new AgentMessage.Restore(
                Optional.of(Path.of("/somewhere")), List.of("s2"), 0, Map.of()));

    assertThat(opened.agent().sessions()).extracting(Session::id).containsExactly("s1");
  }

  @Test
  void withNoFolderOpenNothingIsRestored() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var restored =
        handler.update(s, new AgentMessage.Restore(Optional.empty(), List.of("s2"), 0, Map.of()));

    assertThat(restored.cmd()).isEqualTo(Cmd.none());
    assertThat(restored.state()).isEqualTo(s);
  }

  @Test
  void aFolderOpenedListsWhatItKeepsAndReadsTheClock() {
    keep("s2", "first");
    keep("s5", "second");
    var opened =
        until(at(), new AgentMessage.Restore(Optional.of(ROOT), List.of("s5"), 0, Map.of()));

    var lib = opened.agent().library();
    assertThat(lib.now()).isEqualTo(NOW);
    assertThat(lib.kept()).extracting(SessionFile::id).containsExactly("s5", "s2");
    var page = ProjectSessions.latest(opened.agent(), ProjectSessions.SHOWN);
    assertThat(page.entries()).extracting(ProjectSessions.Entry::id).containsExactly("s5", "s2");
    assertThat(page.entries()).extracting(ProjectSessions.Entry::live).containsExactly(true, false);
    assertThat(opened.agent().made()).isEqualTo(6);
  }

  @Test
  void aKeptSessionPressedOpensShownWithItsTranscript() {
    keep("s2", "first");
    keep("s5", "second");
    var opened =
        until(at(), new AgentMessage.Restore(Optional.of(ROOT), List.of("s5"), 0, Map.of()));

    var reopened = until(opened, new AgentMessage.Reopen("s2"));

    var a = reopened.agent();
    assertThat(a.sessions()).extracting(Session::id).containsExactly("s5", "s2");
    assertThat(a.session().id()).isEqualTo("s2");
    assertThat(a.session().items()).contains(new Session.User("first"));
    assertThat(ProjectSessions.latest(a, ProjectSessions.SHOWN).entries())
        .allMatch(ProjectSessions.Entry::live);
    assertThat(until(reopened, new AgentMessage.Reopen("s5")).agent().session().id())
        .isEqualTo("s5");
  }

  @Test
  void aSessionWrittenIsAsOldAsItsSaveAndAClosedOneLeavesTheList() {
    var sent = until(at(), new AgentMessage.Draft("do it"));
    sent = until(sent, new AgentMessage.Send());
    assertThat(sent.agent().library().at("s1")).contains(NOW);
    assertThat(sent.agent().library().now()).isEqualTo(NOW);

    var other = until(sent, new AgentMessage.NewSession());
    var closed = until(other, new AgentMessage.Close("s1"));
    assertThat(closed.agent().library().at("s1")).isEmpty();
  }

  @Test
  void aTickReadsTheClockAndSetsTheNext() {
    var s = at();
    var next = handler.update(s, new AgentMessage.Tick());
    assertThat(next.cmd().leaves()).hasSize(1).first().isInstanceOf(Cmd.Perform.class);
    var read = handler.update(s, new AgentMessage.Clock(Result.ok(NOW + 60_000), true));
    assertThat(read.state().agent().library().now()).isEqualTo(NOW + 60_000);
    assertThat(read.cmd().leaves()).hasSize(1).first().isNotInstanceOf(Cmd.Perform.class);
    var once = handler.update(s, new AgentMessage.Clock(Result.ok(NOW), false));
    assertThat(once.cmd()).isEqualTo(Cmd.none());
    var failed = handler.update(s, new AgentMessage.Clock(Result.err("no clock"), false));
    assertThat(failed.state()).isEqualTo(s);
  }

  @Test
  void everyRequestTheHandlerAsksIsBoundToOnePerformer() {
    assertThat(dispatcher.bind(Cmd.none())).isNotNull();
    assertThat(handler.asks())
        .containsExactlyInAnyOrder(
            RunAgent.class,
            StopAgent.class,
            AnswerAgent.class,
            CopyText.class,
            ListSessions.class,
            LoadSession.class,
            SaveSession.class,
            DeleteSession.class,
            RewindSession.class,
            BackgroundCommand.class,
            SumUp.class,
            ForgetMemory.class,
            ReadContext.class,
            MakeWorktree.class,
            ReadClock.class,
            SteerAgent.class);
  }
}
