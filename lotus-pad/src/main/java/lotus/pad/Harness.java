package lotus.pad;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lotus.a2ui.Data;
import lotus.a2ui.Json;
import lotus.a2ui.Signal;
import lotus.agent.AgentEvent;
import lotus.agent.AtomicFile;
import lotus.agent.Attachments;
import lotus.agent.Context;
import lotus.agent.FileChange;
import lotus.agent.Merge;
import lotus.agent.Outgoing;
import lotus.agent.Permissions;
import lotus.agent.Questions;
import lotus.agent.RateLimits;
import lotus.agent.Replay;
import lotus.agent.SandboxWrites;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.Skills;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.opencode.OpenCode;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Agents;
import lotus.agent.scope.Catalog;
import lotus.agent.scope.ConsoleLogin;
import lotus.agent.scope.Services;
import lotus.agent.scope.SkillFiles;
import lotus.api.Access;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.Cmd;
import lotus.api.Drag;
import lotus.api.Image;
import lotus.api.Next;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.Viewport;
import lotus.git.Git;
import lotus.kit.Hue;
import lotus.kit.Kit;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.BackgroundTasks;
import lotus.pad.agent.Bots;
import lotus.pad.agent.ChatPlace;
import lotus.pad.agent.Checkpoints;
import lotus.pad.agent.ClaudeTrust;
import lotus.pad.agent.CodexTrust;
import lotus.pad.agent.FilePreview;
import lotus.pad.agent.Mentions;
import lotus.pad.agent.Recall;
import lotus.pad.agent.SessionList;
import lotus.pad.agent.SessionStore;
import lotus.pad.agent.TabGroups;
import lotus.pad.files.Disk;
import lotus.pad.lsp.Lsp;
import lotus.pad.text.SelectedLines;

/**
 * Lotuspad as a coding-agent harness: its sessions with the agent, the request being written, the
 * dialog that shows a file or a diff over the conversation, and the model's setup. Value types and
 * a pure {@link #update}; the agent itself runs in commands through the {@link AgentPort}.
 */
final class Harness {

  private Harness() {}

  /** What the main area shows. */
  enum View {
    /** The conversation with the agent. */
    AGENT,
    /** The text editor and its tabs. */
    EDITOR
  }

  /**
   * {@code h} as a folder opens it: in the Editor when no model is ready, so nothing asks for one
   * before an AI feature is used (ADR 0106); as it is otherwise.
   */
  static State landed(State h) {
    return h.ready() ? h : h.view(View.EDITOR);
  }

  /** A window over the conversation. */
  sealed interface Dialog
      permits FileView,
          DiffView,
          CommitView,
          HeadView,
          ConflictView,
          RewindView,
          AgentView,
          ContextView,
          RenameView,
          GroupEdit,
          CommandView,
          Settings.Open,
          GitPanel.Diff,
          Review.Open,
          Unsaved.Ask,
          Customize.Form,
          Customize.Removing,
          McpForm.Open,
          Crews.Editing,
          Trusting.Ask,
          Connect.Open {}

  /**
   * The group headed by {@code root} being named and coloured in a popover under its chip ({@code
   * at}): the name as typed, applied to the groups as it is typed, and the groups as they were
   * before, which Escape gives back.
   */
  record GroupEdit(String root, Anchor at, String name, TabGroups.State before) implements Dialog {
    public GroupEdit {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(before, "before");
    }
  }

  /** The session being renamed and its unsubmitted title. */
  record RenameView(String session, String title) implements Dialog {}

  /**
   * What a request of session {@code session} carries: the backend's parts once read ({@code
   * context}), the reason they could not be ({@code error}), or neither while they are read.
   */
  record ContextView(String session, Optional<Context> context, String error) implements Dialog {
    public ContextView {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(error, "error");
    }
  }

  /**
   * The command of call {@code call} in session {@code session}: what was run, how it ended and all
   * it printed.
   */
  record CommandView(String session, String call) implements Dialog {}

  /**
   * What sub-agent {@code agent} of session {@code session} was asked and is doing, as it happens.
   */
  record AgentView(String session, String agent) implements Dialog {}

  /**
   * Asking whether to rewind session {@code session} to before its request at {@code index}: what
   * goes and which files go back are read from the session as the dialog shows it ({@link
   * Session#rewind}).
   */
  record RewindView(String session, int index) implements Dialog {}

  /** A file's text, read when the dialog opened. */
  record FileView(String path, String text) implements Dialog {}

  /** The changes the session made to a file. */
  record DiffView(String path) implements Dialog {}

  /**
   * What one commit did to a file, read-only: the same view as {@link DiffView}, from the file as
   * the commit's parent had it to the file as the commit has it.
   */
  record CommitView(Git.Commit commit, FileChange change) implements Dialog {}

  /** The buffer of a file against its text in HEAD, commit {@code head} (task 4.5). */
  record HeadView(FileChange change, String head) implements Dialog {}

  /**
   * A merge conflict's two sides compared: {@code change} goes from the current change (ours,
   * labelled {@code ours}) to the incoming one (theirs, labelled {@code theirs}); read-only.
   */
  record ConflictView(FileChange change, String ours, String theirs) implements Dialog {}

  /**
   * The harness's part of the editor's state.
   *
   * @param view what the main area shows
   * @param sessions the sessions, oldest first; never empty
   * @param current the shown session
   * @param drafts the request being written in each session, by its id; a session with none written
   *     has no entry. Laws: writing one session's draft leaves every other's as it was; a session
   *     made, read back or shown keeps the others' drafts; closing a session forgets its own
   * @param dialog the dialog open over the conversation, if any
   * @param ready a model is set up
   * @param keyDraft the API key being typed in the setup card
   * @param model the model's name
   * @param made sessions made so far, for their ids
   * @param effort how hard the model thinks
   * @param layout the sessions open as tabs, and the right-hand panel
   * @param library the sessions kept on disk
   * @param suggest the composer's caret and what its popup offers for the {@code @} or {@code /}
   *     typed there
   * @param drop the session tab being dragged and the pill it would take the place of, while one is
   */
  record State(
      View view,
      List<Session> sessions,
      int current,
      Map<String, String> drafts,
      Optional<Dialog> dialog,
      boolean ready,
      String keyDraft,
      String model,
      int made,
      AgentSettings.Effort effort,
      Layout layout,
      Library library,
      Suggestions.State suggest,
      Optional<TabDrop> drop) {

    State {
      Objects.requireNonNull(drop, "drop");
      sessions = List.copyOf(sessions);
      if (sessions.isEmpty()) {
        throw new IllegalArgumentException("a harness has at least one session");
      }
      current = Math.clamp(current, 0, sessions.size() - 1);
      Objects.requireNonNull(view, "view");
      drafts = Map.copyOf(drafts);
      Objects.requireNonNull(dialog, "dialog");
      Objects.requireNonNull(keyDraft, "keyDraft");
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(effort, "effort");
      Objects.requireNonNull(layout, "layout");
      Objects.requireNonNull(library, "library");
      Objects.requireNonNull(suggest, "suggest");
    }

    static State initial(boolean ready, String model) {
      return initial(ready, model, Session.Mode.ASK);
    }

    static State initial(boolean ready, String model, Session.Mode mode) {
      return new State(
          View.AGENT,
          List.of(Session.start("s1", mode)),
          0,
          Map.of(),
          Optional.empty(),
          ready,
          "",
          model,
          1,
          AgentSettings.Effort.MEDIUM,
          new Layout(List.of("s1"), false, Chat.EMPTY, 0),
          Library.EMPTY,
          Suggestions.State.NONE,
          Optional.empty());
    }

    /** Thinking at {@code e}, on the model {@code m}. */
    State model(String m, AgentSettings.Effort e) {
      return new State(
          view, sessions, current, drafts, dialog, ready, keyDraft, m, made, e, layout, library,
          suggest, drop);
    }

    State layout(Layout l) {
      return new State(
          view, sessions, current, drafts, dialog, ready, keyDraft, model, made, effort, l, library,
          suggest, drop);
    }

    Session session() {
      return sessions.get(current);
    }

    /** Whether the Editor view's right panel is open, with the sessions beside the code. */
    boolean beside() {
      return view == View.EDITOR && layout.right();
    }

    /**
     * {@code v} shown; another view brings back its own right-hand panel ({@link Layout#swapped}).
     */
    State view(View v) {
      var l = v == view ? layout : layout.swapped();
      return new State(
          v, sessions, current, drafts, dialog, ready, keyDraft, model, made, effort, l, library,
          suggest, drop);
    }

    /** The request being written in the shown session. */
    String draft() {
      return drafts.getOrDefault(session().id(), "");
    }

    /** The shown session's request {@code d}; the other sessions' are kept. */
    State draft(String d) {
      return draft(session().id(), d);
    }

    /** Session {@code id}'s request {@code d}; the other sessions' are kept. */
    State draft(String id, String d) {
      if (d.equals(drafts.getOrDefault(id, ""))) {
        return this;
      }
      var map = new HashMap<>(drafts);
      if (d.isEmpty()) {
        map.remove(id);
      } else {
        map.put(id, d);
      }
      return new State(
          view, sessions, current, map, dialog, ready, keyDraft, model, made, effort, layout,
          library, suggest, drop);
    }

    State dialog(Optional<Dialog> d) {
      return new State(
          view, sessions, current, drafts, d, ready, keyDraft, model, made, effort, layout, library,
          suggest, drop);
    }

    State key(String k) {
      return new State(
          view, sessions, current, drafts, dialog, ready, k, model, made, effort, layout, library,
          suggest, drop);
    }

    State setUp(String modelName) {
      return new State(
          view, sessions, current, drafts, dialog, true, "", modelName, made, effort, layout,
          library, suggest, drop);
    }

    /**
     * Session {@code i} shown with its own draft, opened as a tab if it was not; another session's
     * popup closes.
     */
    State current(int i) {
      var id = sessions.get(Math.clamp(i, 0, sessions.size() - 1)).id();
      var s = id.equals(session().id()) ? suggest : suggest.elsewhere();
      return new State(
          view,
          sessions,
          i,
          drafts,
          dialog,
          ready,
          keyDraft,
          model,
          made,
          effort,
          layout.opened(id),
          library,
          s,
          drop);
    }

    /** {@code s} in place of the session with its id. */
    State put(Session s) {
      var list = new ArrayList<>(sessions);
      for (int i = 0; i < list.size(); i++) {
        if (list.get(i).id().equals(s.id())) {
          list.set(i, s);
        }
      }
      return new State(
          view, list, current, drafts, dialog, ready, keyDraft, model, made, effort, layout,
          library, suggest, drop);
    }

    Optional<Session> byId(String id) {
      return sessions.stream().filter(s -> s.id().equals(id)).findFirst();
    }

    /**
     * The kept {@code saved} session shown as a new session, in the folder it worked in; {@code
     * file} is where it is kept.
     */
    State reopen(SavedSession saved, String file) {
      var id = "s" + (made + 1);
      var s = saved.session().restarted();
      var list = new ArrayList<>(sessions);
      list.add(
          new Session(
              id,
              s.title(),
              s.items(),
              s.phase(),
              s.reply(),
              s.changes(),
              s.mode(),
              s.usage(),
              s.backend()));
      var tabs = layout.rooted(id, Path.of(saved.root())).opened(id);
      return new State(
          View.AGENT,
          list,
          list.size() - 1,
          drafts,
          Optional.empty(),
          ready,
          keyDraft,
          model,
          made + 1,
          effort,
          tabs,
          library.readBack(id, file, s.items().size()),
          suggest.elsewhere(),
          drop);
    }

    State drop(Optional<TabDrop> d) {
      return d.equals(drop)
          ? this
          : new State(
              view, sessions, current, drafts, dialog, ready, keyDraft, model, made, effort, layout,
              library, suggest, d);
    }

    State suggest(Suggestions.State s) {
      return new State(
          view, sessions, current, drafts, dialog, ready, keyDraft, model, made, effort, layout,
          library, s, drop);
    }

    State library(Library l) {
      return new State(
          view, sessions, current, drafts, dialog, ready, keyDraft, model, made, effort, layout, l,
          suggest, drop);
    }

    /**
     * Without session {@code i}, whose fold and place apart from its group are forgotten; the last
     * one left gives way to a new, empty session in {@code mode}.
     */
    State without(int i, Session.Mode mode) {
      var list = new ArrayList<>(sessions);
      list.remove(i);
      int n = made;
      if (list.isEmpty()) {
        list.add(Session.start("s" + (++n), mode));
      }
      int shown = i < current ? current - 1 : Math.min(current, list.size() - 1);
      var gone = sessions.get(i).id();
      var tabs =
          layout.closed(gone).chat(layout.chat().forgotten(gone)).opened(list.get(shown).id());
      tabs = tabs.groups(tabs.groups().kept(list.stream().map(Session::id).toList()));
      var kept = new HashMap<>(drafts);
      kept.remove(gone);
      return new State(
          view,
          list,
          shown,
          kept,
          dialog,
          ready,
          keyDraft,
          model,
          n,
          effort,
          tabs,
          library,
          i == current ? suggest.elsewhere() : suggest,
          drop);
    }

    /** A new, empty session in {@code mode}, shown. */
    State fresh(Session.Mode mode) {
      var list = new ArrayList<>(sessions);
      list.add(Session.start("s" + (made + 1), mode));
      var opened = layout.opened("s" + (made + 1));
      if (view != View.AGENT) {
        opened = opened.right(true).chat(opened.chat().overview(false));
      }
      return new State(
          view,
          list,
          list.size() - 1,
          drafts,
          Optional.empty(),
          ready,
          keyDraft,
          model,
          made + 1,
          effort,
          opened,
          library,
          suggest.elsewhere(),
          drop);
    }

    /** A new, empty session in {@code mode} with the tab title {@code title}, shown. */
    State fresh(Session.Mode mode, String title) {
      var made = fresh(mode);
      return made.put(made.session().titled(title));
    }
  }

  /**
   * The sessions kept on disk.
   *
   * @param files the file of each session that was read back from one, by its id in this run; any
   *     other session's file is named by {@link SessionStore#name}
   * @param reopened the ids of the sessions whose conversation the model does not remember (read
   *     back, or rewound): their next request carries it ({@link lotus.agent.Replay})
   * @param stored what was kept when Lotuspad started, for the History menu
   * @param commands the custom commands ({@code /name}) of the user and of the open project
   * @param listedAt the time now as last read from the store's clock (milliseconds since 1970):
   *     when {@code stored} was listed, then at each save and each {@link #MINUTE}; {@code 0}
   *     before any reading. Relative times (History, the sidebar's ages) count from it
   * @param readBack the number of items each session read back from disk had then: what those items
   *     left running ended with the app that ran them ({@link BackgroundTasks#of(List, int)})
   * @param keptAt when each session of this run was last written, by its id (milliseconds since
   *     1970)
   */
  record Library(
      Map<String, String> files,
      Set<String> reopened,
      List<SessionStore.Entry> stored,
      List<Skills.Command> commands,
      long listedAt,
      long revision,
      Map<String, Integer> readBack,
      Map<String, Long> keptAt) {
    Library {
      files = Map.copyOf(files);
      readBack = Map.copyOf(readBack);
      reopened = Set.copyOf(reopened);
      stored = List.copyOf(stored);
      commands = List.copyOf(commands);
      keptAt = Map.copyOf(keptAt);
    }

    Library(Map<String, String> files, Set<String> reopened, List<SessionStore.Entry> stored) {
      this(files, reopened, stored, List.of(), 0, 0, Map.of(), Map.of());
    }

    static final Library EMPTY = new Library(Map.of(), Set.of(), List.of());

    /** With the user's and the project's custom commands {@code list}. */
    Library commands(List<Skills.Command> list) {
      return new Library(files, reopened, stored, list, listedAt, revision, readBack, keptAt);
    }

    /** With session {@code id} read back from {@code file}. */
    Library reopened(String id, String file) {
      var map = new HashMap<>(files);
      map.put(id, file);
      var set = new HashSet<>(reopened);
      set.add(id);
      return new Library(map, set, stored, commands, listedAt, revision, readBack, keptAt);
    }

    /** With session {@code id} read back from {@code file} holding {@code items} items. */
    Library readBack(String id, String file, int items) {
      var counts = new HashMap<>(readBack);
      counts.put(id, items);
      var back = reopened(id, file);
      return new Library(
          back.files, back.reopened, stored, commands, listedAt, revision, counts, keptAt);
    }

    /** With the next save revision and session {@code id} known to be kept in {@code file}. */
    Library kept(String id, String file) {
      Map<String, String> known = files;
      if (!file.equals(known.get(id))) {
        known = new HashMap<>(files);
        known.put(id, file);
      }
      return new Library(
          known, reopened, stored, commands, listedAt, revision + 1, readBack, keptAt);
    }

    /**
     * With session {@code id} written at {@code at}, which is now too; a clock that reads {@code 0}
     * (a store that keeps nothing) changes nothing.
     */
    Library keptAt(String id, long at) {
      if (at <= 0) {
        return this;
      }
      var map = new HashMap<>(keptAt);
      map.put(id, at);
      return new Library(
          files, reopened, stored, commands, Math.max(listedAt, at), revision, readBack, map);
    }

    /** With the clock read at {@code now}; the same library when it says what it said. */
    Library now(long now) {
      return now <= 0 || now == listedAt
          ? this
          : new Library(files, reopened, stored, commands, now, revision, readBack, keptAt);
    }

    /**
     * With the model given session {@code id}'s conversation again: it remembers it from now on.
     */
    Library remembered(String id) {
      var set = new HashSet<>(reopened);
      set.remove(id);
      return new Library(files, set, stored, commands, listedAt, revision, readBack, keptAt);
    }

    /** Without {@code file}: it was deleted. */
    Library forgotten(String file) {
      var map = new HashMap<>(files);
      map.values().remove(file);
      return new Library(
          map,
          reopened,
          stored.stream().filter(e -> !e.file().equals(file)).toList(),
          commands,
          listedAt,
          revision,
          readBack,
          keptAt);
    }

    /** With {@code list} as what is kept, listed at {@code now} (milliseconds since 1970). */
    Library stored(List<SessionStore.Entry> list, long now) {
      return new Library(files, reopened, list, commands, now, revision, readBack, keptAt);
    }
  }

  /**
   * The branch of a session's own checkout ({@link SessionTrees}): {@code started} when the session
   * first ran in this launch, {@code seen} as git last said; {@code ""} for a detached HEAD. A
   * change of {@code seen} is told in the conversation ({@link #branchesMoved}).
   */
  record Branch(String started, String seen) {
    Branch {
      Objects.requireNonNull(started, "started");
      Objects.requireNonNull(seen, "seen");
    }

    /** Whether the checkout is on another branch than when the session first ran. */
    boolean moved() {
      return !started.equals(seen);
    }
  }

  /**
   * The sessions open as tabs in the title bar, and the right-hand panel.
   *
   * @param tabs session ids open as tabs, in order
   * @param right the right-hand panel shows (the conversation in the Editor view; the session's
   *     context and changes in the Agent view)
   * @param chat what the conversation and the panel show open or closed, and the model list
   * @param base the panel's width when a resize began
   * @param roots the folder each session works in
   * @param queued the requests typed while each session was busy, sent one by one as its turns end
   * @param elapsed the whole seconds since each busy session's request was sent, counted by {@link
   *     Second}
   * @param status what each busy session's backend says it is doing between events ("Waiting for
   *     Codex… 45 s", "Rate limited, retrying in 8 s"), shown in place of the working line's usual
   *     words
   * @param sending the steer each busy session's backend is being asked to take ({@link
   *     AgentPort#steer}): one at a time, so the backend gets them in the order they were sent
   * @param steers the requests sent with Enter while each session was busy, waiting for its agent
   *     to run a command, when they go into the turn as steers ({@link #release})
   * @param otherRight whether the right-hand panel is open in the view not shown (Agent or Editor):
   *     each view keeps its own, put back when it is shown again ({@link State#view})
   * @param picks the model settings each session runs on: the ones it chose, or those it first ran
   *     on; a session keeps its own whatever another chooses (the others run on the port's, {@link
   *     Harness#settingsOf})
   * @param runs the run each busy session's events are taken from: a run stopped by the user ends
   *     at once in the window and what its backend still says is dropped ({@link Ran}, {@link
   *     StopDue})
   * @param gitAsks whether each session asks to let its backend's sandbox write the repository's
   *     {@code .git} ({@code true}), or was answered and asks no more this run ({@code false})
   *     ({@link #askGit})
   * @param limits what each backend's account has used of its usage limits, by the backend's name,
   *     as its sessions last reported it ({@link AgentEvent.Limits}); kept for the run only
   * @param groups the tab groups folded and the sessions taken out of theirs ({@link TabGroups},
   *     ADR 0087)
   * @param gone the sessions whose working folder was gone when last shown: read-only until it is
   *     back
   * @param pinned the open tabs shown in every project
   */
  record Layout(
      List<String> tabs,
      boolean right,
      Chat chat,
      int base,
      Map<String, Path> roots,
      Map<String, List<String>> queued,
      Map<String, Integer> elapsed,
      Map<String, String> status,
      Map<String, String> sending,
      Map<String, Compaction.State> summaries,
      Map<String, List<String>> steers,
      boolean otherRight,
      Map<String, AgentSettings> picks,
      Map<String, Long> runs,
      Map<String, Boolean> gitAsks,
      Map<String, RateLimits> limits,
      Map<String, Branch> branches,
      Bots.State bots,
      TabGroups.State groups,
      Set<String> gone,
      Set<String> pinned) {
    Layout {
      Objects.requireNonNull(bots, "bots");
      Objects.requireNonNull(groups, "groups");
      gone = Set.copyOf(gone);
      pinned = Set.copyOf(pinned);
      branches = Map.copyOf(branches);
      gitAsks = Map.copyOf(gitAsks);
      limits = Map.copyOf(limits);
      picks = Map.copyOf(picks);
      runs = Map.copyOf(runs);
      sending = Map.copyOf(sending);
      summaries = Map.copyOf(summaries);
      elapsed = Map.copyOf(elapsed);
      status = Map.copyOf(status);
      tabs = List.copyOf(tabs);
      Objects.requireNonNull(chat, "chat");
      roots = Map.copyOf(roots);
      var q = new HashMap<String, List<String>>();
      queued.forEach((k, v) -> {
        if (!v.isEmpty()) {
          q.put(k, List.copyOf(v));
        }
      });
      queued = Map.copyOf(q);
      var w = new HashMap<String, List<String>>();
      steers.forEach((k, v) -> {
        if (!v.isEmpty()) {
          w.put(k, List.copyOf(v));
        }
      });
      steers = Map.copyOf(w);
    }

    /** No session has a folder yet. */
    Layout(List<String> tabs, boolean right, Chat chat, int base) {
      this(
          tabs,
          right,
          chat,
          base,
          Map.of(),
          Map.of(),
          Map.of(),
          Map.of(),
          Map.of(),
          Map.of(),
          Map.of(),
          false,
          Map.of(),
          Map.of(),
          Map.of(),
          Map.of(),
          Map.of(),
          Bots.State.EMPTY,
          TabGroups.State.EMPTY,
          Set.of(),
          Set.of());
    }

    /**
     * The bots and the sessions they run in place of {@code b}'s; a session just started by another
     * moves to the end of its group ({@link TabGroups#ordered}).
     */
    Layout bots(Bots.State b) {
      return b.equals(bots)
          ? this
          : new Layout(
              TabGroups.ordered(tabs, b.spawned(), groups),
              right,
              chat,
              base,
              roots,
              queued,
              elapsed,
              status,
              sending,
              summaries,
              steers,
              otherRight,
              picks,
              runs,
              gitAsks,
              limits,
              branches,
              b,
              groups,
              gone,
              pinned);
    }

    /**
     * What the user did to the tab groups in place of {@code g}'s, the tabs kept beside their
     * group's.
     */
    Layout groups(TabGroups.State g) {
      return g.equals(groups)
          ? this
          : new Layout(
              TabGroups.ordered(tabs, bots.spawned(), g),
              right,
              chat,
              base,
              roots,
              queued,
              elapsed,
              status,
              sending,
              summaries,
              steers,
              otherRight,
              picks,
              runs,
              gitAsks,
              limits,
              branches,
              bots,
              g,
              gone,
              pinned);
    }

    /** The session tabs {@code shown} as plain tabs and groups ({@link TabGroups#segments}). */
    List<TabGroups.Segment> segments(List<String> shown) {
      return TabGroups.segments(shown, bots.spawned(), groups);
    }

    /** The root of the group tab {@code id} is in, if it is in one. */
    Optional<String> groupOf(String id) {
      return TabGroups.groupOf(id, tabs, bots.spawned(), groups);
    }

    /** Whether session {@code id}'s working folder was found gone when it was last shown. */
    boolean gone(String id) {
      return gone.contains(id);
    }

    /** Session {@code id}'s working folder found gone ({@code true}) or there. */
    Layout gone(String id, boolean missing) {
      if (missing == gone.contains(id)) {
        return this;
      }
      var set = new HashSet<>(gone);
      if (missing) {
        set.add(id);
      } else {
        set.remove(id);
      }
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          set,
          pinned);
    }

    /**
     * The branch of session {@code id}'s own checkout as it was when it first ran and as last seen,
     * if it ran.
     */
    Optional<Branch> branch(String id) {
      return Optional.ofNullable(branches.get(id));
    }

    /** Session {@code id}'s own checkout seen on {@code b}. */
    Layout branch(String id, Branch b) {
      if (b.equals(branches.get(id))) {
        return this;
      }
      var map = new HashMap<>(branches);
      map.put(id, b);
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          map,
          bots,
          groups,
          gone,
          pinned);
    }

    /** The model settings session {@code id} runs on, if it chose or ran on any. */
    Optional<AgentSettings> pick(String id) {
      return Optional.ofNullable(picks.get(id));
    }

    /**
     * Session {@code id} running on {@code settings} from its next request on, whatever the others
     * choose.
     */
    Layout pick(String id, AgentSettings settings) {
      if (settings.equals(picks.get(id))) {
        return this;
      }
      var map = new HashMap<>(picks);
      map.put(id, settings);
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          map,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /** The run session {@code id}'s events are taken from ({@link Ran}), if any. */
    Optional<Long> run(String id) {
      return Optional.ofNullable(runs.get(id));
    }

    /**
     * Session {@code id}'s events taken from run {@code run} only, or (empty) from none: a stopped
     * run's dropped.
     */
    Layout run(String id, Optional<Long> run) {
      if (run.equals(run(id))) {
        return this;
      }
      var map = new HashMap<>(runs);
      run.ifPresentOrElse(r -> map.put(id, r), () -> map.remove(id));
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          map,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /**
     * The view that was not shown comes in: the right-hand panel opens or stays closed as it was
     * there, and the leaving view's is kept for when it comes back.
     */
    Layout swapped() {
      return otherRight == right
          ? this
          : new Layout(
              tabs,
              otherRight,
              chat,
              base,
              roots,
              queued,
              elapsed,
              status,
              sending,
              summaries,
              steers,
              right,
              picks,
              runs,
              gitAsks,
              limits,
              branches,
              bots,
              groups,
              gone,
              pinned);
    }

    /** How long session {@code id} has been working, in whole seconds, if it is. */
    Optional<Integer> elapsed(String id) {
      return Optional.ofNullable(elapsed.get(id));
    }

    /** Session {@code id} working for {@code seconds}, or not working when empty. */
    Layout elapsed(String id, Optional<Integer> seconds) {
      var map = new HashMap<>(elapsed);
      seconds.ifPresentOrElse(n -> map.put(id, n), () -> map.remove(id));
      var was = elapsed.get(id);
      var c = seconds.isEmpty() && was != null ? chat.took(id, was) : chat;
      return new Layout(
          tabs,
          right,
          c,
          base,
          roots,
          queued,
          map,
          seconds.isEmpty() ? withoutStatus(id) : status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    private Map<String, String> withoutStatus(String id) {
      var map = new HashMap<>(status);
      map.remove(id);
      return map;
    }

    /** What session {@code id}'s backend says it is doing now, if it says anything. */
    Optional<String> status(String id) {
      return Optional.ofNullable(status.get(id));
    }

    /** Session {@code id}'s backend saying {@code text}; {@code ""} says it is working as usual. */
    Layout status(String id, String text) {
      if (text.isEmpty() ? !status.containsKey(id) : text.equals(status.get(id))) {
        return this;
      }
      var map = text.isEmpty() ? withoutStatus(id) : new HashMap<>(status);
      if (!text.isEmpty()) {
        map.put(id, text);
      }
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          map,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /**
     * The folder session {@code id} works in: the one it started in, or {@code fallback} before it
     * starts.
     */
    Path root(String id, Path fallback) {
      return roots.getOrDefault(id, fallback);
    }

    /** Session {@code id} working in {@code root} from now on (the first request decides). */
    Layout rooted(String id, Path root) {
      if (roots.containsKey(id)) {
        return this;
      }
      var map = new HashMap<>(roots);
      map.put(id, root);
      return new Layout(
          tabs,
          right,
          chat,
          base,
          map,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /**
     * Session {@code id} working in {@code root} from now on, whatever it was given before: a
     * session a bot starts in a worktree is placed in its parent's folder, then moved into the
     * worktree once git has made it.
     */
    Layout moved(String id, Path root) {
      if (root.equals(roots.get(id))) {
        return this;
      }
      var map = new HashMap<>(roots);
      map.put(id, root);
      return new Layout(
          tabs,
          right,
          chat,
          base,
          map,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    Layout opened(String id) {
      if (tabs.contains(id)) {
        return this;
      }
      var list = new ArrayList<>(tabs);
      list.add(id);
      return new Layout(
          list,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    Layout closed(String id) {
      var list = new ArrayList<>(tabs);
      list.remove(id);
      var pins = new HashSet<>(pinned);
      pins.remove(id);
      return new Layout(
          list,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pins);
    }

    /** Show an open tab in every project, or put it back among its project's tabs. */
    Layout pin(String id, boolean on) {
      if (!tabs.contains(id) || on == pinned.contains(id)) {
        return this;
      }
      var pins = new HashSet<>(pinned);
      if (on) {
        pins.add(id);
      } else {
        pins.remove(id);
      }
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pins);
    }

    /**
     * Tab {@code id} moved to place {@code to} (clamped to the tabs), the others keeping their
     * order, and kept inside its tab group ({@link TabGroups#movedTab}). Laws: the tabs are a
     * permutation of what they were; a tab moved to its own place, or one not open, leaves them as
     * they were.
     */
    Layout moved(String id, int to) {
      int from = tabs.indexOf(id);
      if (from < 0 || from == Math.clamp(to, 0, tabs.size() - 1)) {
        return this;
      }
      var list = TabGroups.movedTab(tabs, id, to, bots.spawned(), groups);
      if (list.equals(tabs)) {
        return this;
      }
      return new Layout(
          list,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /**
     * The tabs in the order {@code order} gives, each group's kept side by side; {@code this} when
     * {@code order} is not the tabs in another order.
     */
    Layout arranged(List<String> order) {
      if (order.equals(tabs)
          || order.size() != tabs.size()
          || !new HashSet<>(order).containsAll(tabs)) {
        return this;
      }
      return new Layout(
          TabGroups.ordered(order, bots.spawned(), groups),
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /** The right-hand panel of the view not shown open, or not. */
    Layout otherRight(boolean on) {
      return on == otherRight
          ? this
          : new Layout(
              tabs, right, chat, base, roots, queued, elapsed, status, sending, summaries, steers,
              on, picks, runs, gitAsks, limits, branches, bots, groups, gone, pinned);
    }

    Layout right(boolean on) {
      return new Layout(
          tabs,
          on,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    Layout chat(Chat c) {
      return new Layout(
          tabs,
          right,
          c,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    Layout base(int b) {
      return new Layout(
          tabs,
          right,
          chat,
          b,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /** The requests waiting for session {@code id}'s turn to end, oldest first. */
    List<String> queue(String id) {
      return queued.getOrDefault(id, List.of());
    }

    /** Session {@code id}'s waiting requests set to {@code list}. */
    Layout queue(String id, List<String> list) {
      var map = new HashMap<>(queued);
      map.put(id, list);
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          map,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /**
     * The requests sent with Enter while session {@code id} works, oldest first, waiting for a
     * moment its agent can take them into the running turn ({@link #release}).
     */
    List<String> steers(String id) {
      return steers.getOrDefault(id, List.of());
    }

    /** Session {@code id}'s requests waiting to steer set to {@code list}. */
    Layout steers(String id, List<String> list) {
      var map = new HashMap<>(steers);
      map.put(id, list);
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          map,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /** The steer session {@code id}'s backend is being asked to take, if one is. */
    Optional<String> sending(String id) {
      return Optional.ofNullable(sending.get(id));
    }

    /**
     * Session {@code id}'s backend asked to take steer {@code steer}, or (empty) asked nothing now.
     */
    Layout sending(String id, Optional<String> steer) {
      var map = new HashMap<>(sending);
      steer.ifPresentOrElse(x -> map.put(id, x), () -> map.remove(id));
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          map,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /** Where the summary of session {@code id} stands. */
    Compaction.State summary(String id) {
      return summaries.getOrDefault(id, Compaction.IDLE);
    }

    /** Session {@code id}'s summary standing at {@code s}. */
    Layout summary(String id, Compaction.State s) {
      var map = new HashMap<>(summaries);
      if (s instanceof Compaction.Idle) {
        map.remove(id);
      } else {
        map.put(id, s);
      }
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          map,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /**
     * What backend {@code backend}'s account has used of its limits, as last reported; none when
     * never.
     */
    RateLimits limits(String backend) {
      return limits.getOrDefault(backend, RateLimits.NONE);
    }

    /**
     * These limits with backend {@code backend}'s report {@code report} laid over what it said
     * before.
     */
    Layout limits(String backend, RateLimits report) {
      if (report.isEmpty()) {
        return this;
      }
      var merged = limits(backend).merge(report);
      if (merged.equals(limits.get(backend))) {
        return this;
      }
      var map = new HashMap<>(limits);
      map.put(backend, merged);
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          gitAsks,
          map,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }

    /**
     * Whether session {@code id} asks to let its backend's sandbox write the repository's {@code
     * .git}.
     */
    boolean asksGit(String id) {
      return gitAsks.getOrDefault(id, false);
    }

    /**
     * Session {@code id} asking to let its sandbox write {@code .git} ({@code true}), or answered
     * ({@code false}).
     */
    Layout gitAsk(String id, boolean asking) {
      var map = new HashMap<>(gitAsks);
      map.put(id, asking);
      return new Layout(
          tabs,
          right,
          chat,
          base,
          roots,
          queued,
          elapsed,
          status,
          sending,
          summaries,
          steers,
          otherRight,
          picks,
          runs,
          map,
          limits,
          branches,
          bots,
          groups,
          gone,
          pinned);
    }
  }

  /**
   * Session tab {@code id} dragged, to land in place of the tab {@code onto} when there is one
   * under the pointer; with {@code group}, {@code id} is the root of the tab group whose chip is
   * dragged.
   */
  record TabDrop(String id, Optional<String> onto, boolean group) {
    TabDrop {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(onto, "onto");
    }

    /** A tab, not a group. */
    TabDrop(String id, Optional<String> onto) {
      this(id, onto, false);
    }
  }

  /** Messages of the harness. */
  sealed interface Msg extends Pad.Msg {}

  /**
   * Session tab {@code id} dragged along the tab row: dropped on another session's pill ({@link
   * PadView#sessionKey} among the keys under the pointer) it takes that pill's place.
   */
  record DragSession(String id, Drag drag) implements Msg {}

  /** Open sub-agent {@code agent} of session {@code session} in its dialog. */
  record OpenAgent(String session, String agent) implements Msg {}

  /** Open the command of call {@code call} in session {@code session} in its dialog. */
  record OpenCommand(String session, String call) implements Msg {}

  /** Show the conversation or the editor. */
  record ShowView(View view) implements Msg {}

  /**
   * Allow the waiting calls, and from now on calls like them without asking: each command, each
   * file, each site ({@link lotus.agent.Permissions#ruleFor}), added to the settings. The agent's
   * questions get no rule: they are answered with what the user picked, and nothing is allowed or
   * saved until every one has an answer.
   */
  record AnswerAlways() implements Msg {}

  /** The custom commands were read again (when a {@code /} is typed), or could not be. */
  record CommandsListed(Result<List<Skills.Command>> commands) implements Msg {}

  /** The names {@link #slash} answers itself, whatever the backend offers under them. */
  static final Set<String> ANSWERED = Set.of("compact", "new", "clear", "mode", "model", "help");

  /** The commands Lotuspad itself answers, with what each does. */
  static final List<Skills.Command> BUILT_IN =
      List.of(
          new Skills.Command("compact", "Sum up the conversation so far, to free the context", ""),
          new Skills.Command("new", "Start a new session", ""),
          new Skills.Command("mode", "Ask, edits, plan or auto: what the agent may do unasked", ""),
          new Skills.Command("model", "Talk to another model, by name", ""),
          new Skills.Command("help", "List the commands", ""));

  /**
   * Start a session in a new git worktree beside the shown session's folder, on a branch of its
   * own, so agents work side by side without touching each other's files.
   */
  record NewWorktreeSession() implements Msg {}

  /** The worktree for a new session was made from {@code repo}, or could not be. */
  record WorktreeMade(Path repo, Result<Path> folder) implements Msg {}

  /**
   * The folder and branch a new worktree beside {@code repo} gets, named by {@code stamp}. Pure.
   */
  static Map.Entry<Path, String> worktree(Path repo, String stamp) {
    var name = repo.getFileName() == null ? "work" : repo.getFileName().toString();
    return Map.entry(repo.resolveSibling(name + "-" + stamp), "lotus/" + stamp);
  }

  /**
   * Take back request {@code index} waiting in session {@code session}, counted over those waiting
   * to steer, then those waiting for the turn's end (it goes back to the composer).
   */
  record Unqueue(String session, int index) implements Msg {}

  /**
   * Edit request {@code index} waiting in the shown session, counted as {@link Unqueue} counts: it
   * leaves the line and goes into the composer before what is written there, to be sent again.
   */
  record EditQueued(String session, int index) implements Msg {}

  /** Up in the composer: the request sent before the one it shows ({@link Recall}). */
  record RecallOlder() implements Msg {}

  /**
   * Down in the composer: the request sent after the one it shows, or an empty composer ({@link
   * Recall}).
   */
  record RecallNewer() implements Msg {}

  /**
   * The request being written in session {@code session}'s composer changed, or in the shown
   * session's when none is named. A composer names its own session, so a keystroke that arrives
   * after the shown session changed still lands there.
   */
  record Draft(Optional<String> session, String text) implements Msg {

    /** In the shown session's composer. */
    Draft(String text) {
      this(Optional.empty(), text);
    }

    /** In session {@code session}'s composer. */
    Draft(String session, String text) {
      this(Optional.of(session), text);
    }
  }

  /** The composer's caret moved to {@code index} of its text. */
  record Caret(int index) implements Msg {}

  /**
   * ↑ or ↓ in the composer's popup: the row {@code by} rows on is chosen, going round at either
   * end.
   */
  record SuggestMove(int by) implements Msg {}

  /**
   * Enter or Tab in the composer's popup: the chosen row is taken. A command is written with a
   * space after it, or sent at once when {@code send} (Enter); a file's mention takes the place of
   * what is typed, a folder's stays open.
   */
  record SuggestTake(boolean send) implements Msg {}

  /** A press on row {@code row} of the popup of files: it is taken. */
  record SuggestPick(int row) implements Msg {}

  /**
   * Escape in the composer's popup: it closes, the draft as it is, until the caret leaves what is
   * typed.
   */
  record SuggestClose() implements Msg {}

  /** The files and folders found on a virtual thread for search {@code asked} of {@code query}. */
  record Suggested(int asked, String query, Result<List<Suggestions.Pick>> picks) implements Msg {}

  /**
   * Send the request to the agent (Enter): while it works, it waits above the composer until the
   * agent runs a command, then goes into the running turn, read at its next step ({@link
   * AgentPort#steer}); else as a new turn.
   */
  record Send(Optional<String> session) implements Msg {

    /** From the shown session's composer. */
    Send() {
      this(Optional.empty());
    }

    /**
     * From session {@code session}'s composer: sent there, whichever session is shown when it
     * arrives.
     */
    Send(String session) {
      this(Optional.of(session));
    }
  }

  /**
   * Queue the request (⌘↩): while the agent works it waits for the turn to end; else it is sent at
   * once.
   */
  record Queue(Optional<String> session) implements Msg {

    /** From the shown session's composer. */
    Queue() {
      this(Optional.empty());
    }

    /**
     * From session {@code session}'s composer: queued there, whichever session is shown when it
     * arrives.
     */
    Queue(String session) {
      this(Optional.of(session));
    }
  }

  /**
   * Session {@code session}'s backend took steer {@code steer} into its running turn, or ({@code
   * taken} false) would not: then that steer and the ones sent after it wait for the turn to end,
   * in the queue.
   */
  record SteerAnswered(String session, String steer, boolean taken) implements Msg {}

  /** Stop the agent's run. */
  record Stop() implements Msg {}

  /**
   * What run {@code run} of a session said ({@link Event}) or that it ended ({@link Ended}): taken
   * while it is the session's run ({@link Layout#runs}), dropped once the user stopped it and the
   * window ended it.
   */
  record Ran(long run, Msg msg) implements Msg {
    Ran {
      if (!(msg instanceof Event) && !(msg instanceof Ended)) {
        throw new IllegalArgumentException("a run says events and ends: " + msg);
      }
    }

    String session() {
      return msg instanceof Event e ? e.session() : ((Ended) msg).session();
    }
  }

  /**
   * The time a stopped run had to end is up: if run {@code run} of session {@code session} still
   * goes on, the window ends it as stopped, whatever its backend does (a backend that does not give
   * way, or a run the model menu moved).
   */
  record StopDue(String session, Optional<Long> run) implements Msg {}

  /** How long a stopped run has to end by itself before the window ends it. */
  static final Duration STOP_GRACE = Duration.ofSeconds(2);

  /** Numbers the runs, so a stopped one's late events are told from the next one's. */
  private static final AtomicLong RUNS = new AtomicLong();

  /** The stop call returned. A turn paused for approval has no stream left to report its end. */
  record StopReturned(String session, List<Session.Tool> asking, Result<Boolean> result)
      implements Msg {}

  /**
   * Move command {@code call} session {@code session}'s agent is running to the background ({@link
   * AgentPort#background}); with no session, the command the shown session's agent is running.
   */
  record Background(String session, String call) implements Msg {
    Background() {
      this("", "");
    }
  }

  /**
   * Move sub-agent {@code agent} that session {@code session}'s agent waits for to the background,
   * so the agent goes on while it works (Claude Code's Ctrl+B on a sub-agent; a command inside one
   * does not move).
   */
  record BackgroundAgent(String session, String agent) implements Msg {}

  /**
   * Stop the command session {@code session}'s agent left running in the background as {@code
   * name}.
   */
  record StopBackground(String session, String name) implements Msg {}

  /**
   * The stop of background command {@code name} returned what it says of how the command ended, or
   * why it could not; a stop that worked goes in the transcript as a {@code stop_background} call,
   * so the Background section and the agent see it.
   */
  record BackgroundStopped(String session, String name, Result<String> said) implements Msg {}

  /**
   * Session {@code session}'s command went to the background ({@code moved}), or the backend could
   * not move it.
   */
  record Backgrounded(String session, boolean moved) implements Msg {}

  /**
   * Session {@code id} has been working {@code seconds} whole seconds: its status line's clock.
   * Each one counted asks for the next a second later while the session is busy; one the session's
   * count does not expect is dropped, so a request sent again soon after the last ended still runs
   * one clock.
   */
  record Second(String id, int seconds) implements Msg {}

  /** How often a working session's clock ticks. */
  static final Duration SECOND = Duration.ofSeconds(1);

  /** Start a new session. */
  record NewSession() implements Msg {}

  /**
   * Show session {@code index}: in the right panel beside the code when it is open, else in the
   * Agent view.
   */
  record PickSession(int index) implements Msg {}

  /**
   * Whether session {@code id}'s working folder {@code root} is there, asked as it was shown: gone,
   * the session is read-only and the window stays; there, the window follows it there when {@code
   * follow} (the user picked it).
   */
  record FolderChecked(String id, Path root, Result<Boolean> there, boolean follow)
      implements Msg {}

  /** The tab group headed by {@code root} folded to its chip and root tab, or opened again. */
  record ToggleGroup(String root) implements Msg {}

  /** The tab group headed by {@code root} undone: its tabs stay, as plain tabs. */
  record Ungroup(String root) implements Msg {}

  /** The tabs of the group headed by {@code root} closed (asked first); the sessions are kept. */
  record CloseGroup(String root) implements Msg {}

  /**
   * The popover that names and colours the group headed by {@code root} opened under its chip,
   * {@code at}.
   */
  record EditGroup(String root, Anchor at) implements Msg {}

  /** The name typed in the group's popover, shown on its chip at once. */
  record GroupName(String name) implements Msg {}

  /** The colour chosen in the group's popover, shown at once. */
  record GroupHue(Hue hue) implements Msg {}

  /** The group's popover closed with its edits kept (Enter, a click outside it). */
  record KeepGroup() implements Msg {}

  /** The group's popover closed with its edits given up (Escape). */
  record CancelGroup() implements Msg {}

  /** Session {@code id} taken out of its tab group, its tab staying open. */
  record RemoveFromGroup(String id) implements Msg {}

  /**
   * The chip of the group headed by {@code root} dragged along the tab row: the whole group moves.
   */
  record DragGroup(String root, Drag drag) implements Msg {}

  /** Open the title editor for a session, even when another tab is selected. */
  record RenameSession(String session) implements Msg {}

  /** Edit the pending title in the rename dialog. */
  record RenameTitle(String title) implements Msg {}

  /** Save the pending title to the session it belongs to. */
  record SaveTitle() implements Msg {}

  /**
   * Allow or deny every call the agent waits on. Its questions ({@link QuestionCard}) are answered
   * with what the user picked, which they must have done for every question to allow; denied, they
   * are dismissed.
   */
  record Answer(boolean allow) implements Msg {}

  /**
   * Key {@code key} that the composer handed the questions' card while it looked empty: {@code
   * card} when it still is, else what the composer does with the key: Return sends, or breaks the
   * line when the settings say Return breaks lines (at the draft's end: the key was taken while the
   * composer was empty, so all of the draft was typed since, before the caret); the command key
   * with Return queues or sends as the settings say; the arrows go through the requests sent while
   * the composer is browsing them. The text typed before it may not have been drawn yet.
   */
  record ComposerKey(String key, Msg card) implements Msg {}

  /** A step on the card of call {@code call}'s questions. */
  record Asking(String call, QuestionCard.Step step) implements Msg {}

  /** What the agent may do alone in this session. */
  record ChooseMode(Session.Mode mode) implements Msg {}

  /** Something the agent reported in session {@code session}. */
  record Event(String session, AgentEvent event) implements Msg {}

  /**
   * The one message that does what {@code first} then {@code second} do, when both are pieces of
   * the same reply or thought of one session: the pieces, one after the other. A reply that streams
   * many pieces within one frame is then one step of {@code update} ({@code Program.joins}). Law:
   * applying the joined message gives the state applying the two gives.
   */
  static Optional<Pad.Msg> join(Pad.Msg first, Pad.Msg second) {
    if (!(first instanceof Event(var session, var a))
        || !(second instanceof Event(var other, var b))
        || !session.equals(other)) {
      return Optional.empty();
    }
    if (a instanceof AgentEvent.Text(var block, var head)
        && b instanceof AgentEvent.Text(var next, var tail)
        && block.equals(next)) {
      return Optional.of(new Event(session, new AgentEvent.Text(block, head + tail)));
    }
    if (a instanceof AgentEvent.Thinking(var block, var head)
        && b instanceof AgentEvent.Thinking(var next, var tail)
        && block.equals(next)) {
      return Optional.of(new Event(session, new AgentEvent.Thinking(block, head + tail)));
    }
    return Optional.empty();
  }

  /**
   * The limits each backend reported in the last run, as kept on disk ({@link
   * AgentPort#savedLimits}).
   */
  record LimitsKept(Map<String, RateLimits> limits) implements Msg {
    LimitsKept {
      limits = Map.copyOf(limits);
    }
  }

  /**
   * What backend {@code backend} said its account has used of its limits when asked, or why it
   * could not.
   */
  record LimitsRead(String backend, Result<RateLimits> limits) implements Msg {}

  /**
   * Let session {@code session}'s backend write its repository's {@code .git}, as it asks ({@link
   * #askGit}), or not.
   */
  record AnswerGit(String session, boolean allow) implements Msg {}

  /**
   * Session {@code session}'s backend's settings let it write this {@code .git} folder now, or why
   * not.
   */
  record GitAllowed(String session, Result<Path> dir) implements Msg {}

  /** A run's command ended (normally the agent has already said so). */
  record Ended(String session, Result<Void> outcome) implements Msg {}

  /** Session {@code session}'s agent started a turn by itself, between the user's requests. */
  record Woke(String session) implements Msg {}

  /**
   * A look at what session {@code session}'s agent said between turns ended; {@code woke}: a turn
   * of its own ran.
   */
  record Followed(String session, boolean woke, Result<Void> outcome) implements Msg {}

  /** Time to look again at what session {@code session}'s agent said between turns. */
  record Follow(String session) implements Msg {}

  /** How long an idle session's agent goes between looks at what it said by itself. */
  static final Duration FOLLOW_EVERY = Duration.ofSeconds(1);

  /**
   * Looks at what session {@code id}'s agent said since its last turn, so a sub-agent's report or a
   * background command's end is answered as soon as it comes, not when the user next writes; looked
   * at again every {@link #FOLLOW_EVERY} seconds while the backend may still start a turn by
   * itself.
   */
  static Cmd<Pad.Msg> follow(String id, Pad.Env env) {
    var woke = new AtomicBoolean();
    return Cmd.stream(
        emit ->
            woke.set(
                env.agent()
                    .follow(
                        id, () -> emit.accept(new Woke(id)), e -> emit.accept(new Event(id, e)))),
        r -> new Followed(id, woke.get(), r));
  }

  /** Show a file of the folder in a dialog. */
  record OpenFile(String path) implements Msg {}

  /** A file for the dialog was read. */
  record FileLoaded(String path, Result<String> text) implements Msg {}

  /** Show the session's changes to a file in a dialog. */
  record OpenDiff(String path) implements Msg {}

  /** Close the dialog. */
  record CloseDialog() implements Msg {}

  /** Close the dialog and open the file in the editor. */
  record OpenInEditor(String path) implements Msg {}

  /** The API key being typed changed. */
  record KeyDraft(String text) implements Msg {}

  /** Sign in with an Anthropic Console account, through the {@code ant} command line. */
  record SignIn() implements Msg {}

  /** The sign-in finished: the model's name, or why it failed. */
  record SignedIn(Result<String> model) implements Msg {}

  /**
   * Run the agent on OpenAI's Codex command line, signing it in with a ChatGPT account if need be.
   */
  record SignInCodex() implements Msg {}

  /** Codex is signed in and chosen: the model's name, or why it failed. */
  record CodexReady(Result<String> model) implements Msg {}

  /**
   * Run the agent on OpenCode, signing in to an OpenCode Console account in the browser through
   * OpenCode's own server (ADR 0083).
   */
  record SignInOpenCode() implements Msg {}

  /** OpenCode gave a sign-in page to open and what to enter there, or why it could not. */
  record OpenCodeAttempt(Result<lotus.agent.opencode.SignIn.Attempt> attempt) implements Msg {}

  /** The OpenCode sign-in ended, or why it could not be followed. */
  record OpenCodeReady(Result<lotus.agent.opencode.SignIn.Status> status) implements Msg {}

  /** Sign out of the Console account. */
  record SignOut() implements Msg {}

  /** The sign-out finished. */
  record SignedOut(Result<Boolean> done) implements Msg {}

  /** Save the typed key. */
  record SaveKey() implements Msg {}

  /** The key was saved (the model's name) or not. */
  record KeySaved(Result<String> model) implements Msg {}

  /** What is kept on disk, listed at launch. */
  record StoredListed(Result<Stored> entries) implements Msg {}

  /** What was kept, and the time it was listed at: History's relative times count from it. */
  record Stored(List<SessionStore.Entry> entries, long now) {
    Stored {
      entries = List.copyOf(entries);
    }
  }

  /** Open the session kept in {@code file}, from the History menu. */
  record Reopen(String file) implements Msg {}

  /** The session kept in {@code file} was read, or could not be. */
  record Reopened(String file, Result<SavedSession> session) implements Msg {}

  /** Session {@code id} was written to disk at {@code at} by the store's clock, or could not be. */
  record Kept(String id, Result<Long> at) implements Msg {}

  /** A minute passed: read the clock, so the sidebar's ages move on. */
  record Tick() implements Msg {}

  /** The store's clock read {@code now} (milliseconds since 1970). */
  record Clock(long now) implements Msg {}

  /** How often the clock is read for the ages the sidebar shows. */
  static final Duration MINUTE = Duration.ofMinutes(1);

  /** A command whose outcome needs nothing. */
  record Done() implements Msg {}

  /** Close the tab of session {@code id} (the session stays in the list). */
  record CloseTab(String id) implements Msg {}

  /** Keep session {@code id}'s tab visible across projects, or unpin it. */
  record PinSession(String id, boolean on) implements Msg {}

  /** Show or hide the right-hand panel (⌥⌘B). */
  record ToggleRight() implements Msg {}

  /**
   * The Editor view's right-hand panel shows the session's overview ({@code true}) or its
   * conversation.
   */
  record ShowBeside(boolean overview) implements Msg {}

  /**
   * Show the right-hand panel with the session in numbers, its plan, commands and changes: in the
   * Agent view its panel, in the Editor view the panel's Overview tab.
   */
  record ShowRight() implements Msg {}

  /**
   * Open or close the part of the conversation keyed {@code key} (a tool card, the model's
   * thinking).
   */
  record Flip(String key) implements Msg {}

  /** Show the whole of the long text keyed {@code key}, or clip it again. */
  record Unclip(String key) implements Msg {}

  /** Fold the panel's section {@code section} to its header, or open it. */
  record Fold(Chat.Section section) implements Msg {}

  /** The divider above the panel's Changes section is dragged. */
  record SplitPanel(Drag drag) implements Msg {}

  /**
   * Open the composer's model menu at {@code at}; it lists what was asked for before ({@link
   * ModelMenu#open}).
   */
  record ShowModels(Anchor at) implements Msg {}

  /**
   * The model lists kept from earlier launches were read: they are shown, and the providers never
   * listed asked.
   */
  record ModelsKept(Result<Map<String, List<Catalog.Entry>>> lists) implements Msg {}

  /**
   * Ask the providers for their models again: every one with {@code again}, else those not listed
   * yet.
   */
  record FetchModels(boolean again) implements Msg {}

  /** The models {@code host} lists, or why not. */
  record ModelsListed(String host, Result<List<Catalog.Entry>> models) implements Msg {}

  /**
   * The user did {@code signal} on the generated surface {@code key} ({@link GenUi}), whose
   * agent-written model is {@code base}.
   */
  record UiSignal(String key, Signal signal, Json base) implements Msg {}

  /**
   * What the user entered on generated surfaces in earlier runs, as kept on disk ({@link
   * AgentPort#savedForms}).
   */
  record FormsKept(Map<String, Json> forms) implements Msg {}

  /**
   * The picture a generated surface shows from {@code address} was fetched, or why not ({@link
   * GenUi#fetch}).
   */
  record PictureFetched(String address, Result<Image> picture) implements Msg {}

  /**
   * Open what a link in the conversation points to: a web page in the browser, a file (a path in
   * the session's folder, with {@code :12} or {@code #L12} for a line) in the editor, a folder
   * opened in the folder panel (in the Finder when it is outside the project).
   */
  record OpenChatLink(String target, String label, boolean editor) implements Msg {

    /** A plain press on a link. */
    OpenChatLink(String target) {
      this(target, "", false);
    }
  }

  /**
   * What a link's path is was asked of the disk: a {@code folder} in the project shows in the
   * folder panel, opened, one outside it is revealed in the system's file manager, never opened (a
   * {@code .app} folder would launch); a file pressed in the Agent view ({@code preview}) opens
   * beside the conversation at {@code line}, else it is read for {@code line} and {@code label}
   * ({@link ChatPlaceRead}).
   */
  record ChatPlaceKind(Path file, int line, String label, boolean folder, boolean preview)
      implements Msg {}

  /** Nothing is at {@code file}, where a link leads, nor at the project's copy of it. */
  record ChatPlaceMissing(Path file) implements Msg {}

  /**
   * The text of {@code file} was read for a link that leads to {@code line} (from 0; -1 for none)
   * and names {@code label}.
   */
  record ChatPlaceRead(Path file, int line, String label, Result<Disk.Contents> contents)
      implements Msg {}

  /**
   * Open {@code path} in the Agent view's right-hand panel ({@link FilePreview}) in {@code mode},
   * revealing and marking {@code line} (from 1; 0 for none).
   */
  record Preview(String path, FilePreview.Mode mode, int line) implements Msg {}

  /** The file {@code path} of session {@code session} was read. */
  record PreviewRead(String session, String path, FilePreview.Body body) implements Msg {}

  /** Show the tab of the file {@code path}. */
  record PreviewShow(String path) implements Msg {}

  /** Show the panel's overview. */
  record PreviewOverview() implements Msg {}

  /** Show the panel's Timeline, opening the panel if it is closed. */
  record PreviewTimeline() implements Msg {}

  /**
   * Close the panel if it shows the Timeline; else open it on the Timeline: what the plan's pill
   * over the composer does.
   */
  record TimelineToggle() implements Msg {}

  /** Fold the Timeline's task {@code key}, or open it if it is folded. */
  record TimelineFold(String key) implements Msg {}

  /** Close the tab of the file {@code path}. */
  record PreviewClose(String path) implements Msg {}

  /** Close the shown file's tab (Close File Preview). */
  record ClosePreview() implements Msg {}

  /** Show the file {@code path} as its text or as the session's change to it. */
  record PreviewMode(String path, FilePreview.Mode mode) implements Msg {}

  /** Leave the viewer for the composer (Escape). */
  record PreviewBlur() implements Msg {}

  /** The viewer of {@code path} was scrolled to {@code view}. */
  record PreviewViewed(String path, Viewport view) implements Msg {}

  /**
   * Take the mark off the line of {@code path} in session {@code session}, asked for the {@code
   * reveal}th time.
   */
  record PreviewUnmark(String session, String path, int reveal) implements Msg {}

  /** Open {@code path} in the Editor view, at {@code line} (from 1; 0 for the start). */
  record PreviewEditor(String path, int line) implements Msg {}

  /** The splitter left of the right-hand panel is dragged. */
  record ResizeRight(Drag drag) implements Msg {}

  /** Talk to model {@code model} from the next request on. */
  record PickModel(String model) implements Msg {}

  /** The model or effort was saved, or not. */
  record Configured(Result<AgentSettings> settings) implements Msg {}

  /** Ask for files (or, with {@code folder}, a folder) to mention to the agent. */
  record Attach(boolean folder) implements Msg {}

  /** The files chosen to mention, if any. */
  record Attached(String session, Result<List<Path>> files) implements Msg {}

  /**
   * Files pasted into the composer: copied in the Finder, or a picture the platform wrote to a
   * file.
   */
  record PasteFiles(List<Path> files) implements Msg {}

  /** Mention the file open in the editor. */
  record MentionOpenFile() implements Msg {}

  /**
   * Put the problems the language server reports for the open file into the composer, each with its
   * place.
   */
  record MentionProblems() implements Msg {}

  /**
   * Put a reference to the lines selected in the shown file into the composer, as
   * {@code @path:12-20}, and show the agent; with nothing selected it is the caret's line. A file
   * with no path yet cannot be read by the agent.
   */
  record MentionLines() implements Msg {}

  /** Ask whether to rewind session {@code session} to before its request at item {@code index}. */
  record AskRewind(String session, int index) implements Msg {}

  /**
   * Rewind session {@code session} to before its request at item {@code index}: files and
   * transcript.
   */
  record Rewind(String session, int index) implements Msg {}

  /** The files of a rewind were put back, as {@code report} says, or could not be. */
  record Rewound(String session, int index, Result<Checkpoints.Report> report) implements Msg {}

  /**
   * Accept hunk {@code hunk} of the session's change to {@code path} (a missing index: all of it).
   */
  record AcceptHunk(String session, String path, int hunk) implements Msg {}

  /**
   * Take hunk {@code hunk} of the session's change to {@code path} out of the file (a missing
   * index: all).
   */
  record RejectHunk(String session, String path, int hunk) implements Msg {}

  /** A rejected hunk was taken out of the file on disk, giving {@code change}, or could not be. */
  record Rejected(String session, FileChange change, Result<Boolean> outcome) implements Msg {}

  /**
   * Sum the shown conversation up: the model does it in the background, the session going on
   * meanwhile, and the summary goes in when it is made (Compact Conversation, {@code /compact}). A
   * turn that ends with the context at the model's share makes one too, offered in the chat ({@link
   * Compaction}).
   */
  record Compact() implements Msg {}

  /**
   * The model's summary of what {@code asked} covers in session {@code session}, or why there is
   * none.
   */
  record Compacted(String session, Compaction.Running asked, Result<String> summary)
      implements Msg {}

  /** Let the model of session {@code session} read its waiting summary from its next request on. */
  record UseSummary(String session) implements Msg {}

  /**
   * Keep the whole conversation of session {@code session}, leaving its waiting summary unused but
   * at hand.
   */
  record KeepConversation(String session) implements Msg {}

  /**
   * Take the summary at item {@code at} out of session {@code session}: the model reads the whole
   * conversation again.
   */
  record RestoreConversation(String session, int at) implements Msg {}

  /** Let go of the summary session {@code session}'s user kept aside. */
  record DropSummary(String session) implements Msg {}

  /** Show what a request of the shown session carries. */
  record ShowContext() implements Msg {}

  /** What the backend said a request of session {@code session} carries, or why it could not. */
  record ContextRead(String session, Result<Context> context) implements Msg {}

  /** Show or hide the text of session {@code session}'s waiting summary in its card. */
  record ShowSummary(String session) implements Msg {}

  /** The next editor state for harness message {@code msg}. */
  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var h = m.harness();
    var port = env.agent();
    return switch (msg) {
      case ShowView(var v) -> Next.of(m.harness(h.view(v)));
      case Second(var id, var seconds) -> {
        boolean busy = h.byId(id).map(Session::busy).orElse(false);
        if (!busy) { // the clock stops with the agent
          yield h.layout().elapsed(id).isEmpty()
              ? Next.of(m)
              : Next.of(m.harness(h.layout(h.layout().elapsed(id, Optional.empty()))));
        }
        if (!h.layout().elapsed(id).equals(Optional.of(seconds - 1))) {
          yield Next.of(m);
        }
        // its sub-agents at work have worked a second more
        var ticked = h.byId(id).map(s -> h.put(s.tick())).orElse(h);
        yield Next.of(
            m.harness(ticked.layout(h.layout().elapsed(id, Optional.of(seconds)))),
            Cmd.after(SECOND, new Second(id, seconds + 1)));
      }
      case RecallOlder() ->
          Next.of(
              Recall.older(Recall.history(h.session()), h.draft())
                  .map(text -> m.harness(h.draft(text)))
                  .orElse(m));
      case RecallNewer() ->
          Next.of(
              Recall.newer(Recall.history(h.session()), h.draft())
                  .map(text -> m.harness(h.draft(text)))
                  .orElse(m));
      case Draft(var session, var text)
          when session.filter(x -> !x.equals(h.session().id())).isPresent() ->
          Next.of(h.byId(session.get()).isPresent() ? m.harness(h.draft(session.get(), text)) : m);
      case Draft(var session, var text) -> {
        var next = suggested(m.harness(h.draft(text)), h.suggest().read(text, h.suggest().caret()));
        // the first "/" reads the custom commands again, so a file just written is offered
        yield text.equals("/") && !h.draft().equals("/")
            ? Next.of(next.state(), next.cmd().combine(listCommands(m, env)))
            : next;
      }
      case Caret(var index) -> suggested(m, h.suggest().read(h.draft(), index).arrived(index));
      case SuggestMove(var by) -> {
        var s = h.suggest();
        int rows =
            s.offersCommands(h.draft())
                ? HarnessView.commands(h).size()
                : s.offersFiles(h.draft()) ? s.picks().size() : 0;
        yield Next.of(rows == 0 ? m : m.harness(h.suggest(s.move(by, rows))));
      }
      case SuggestTake(var send) -> take(m, send, env);
      case SuggestPick(var row) -> take(m.harness(h.suggest(h.suggest().chosen(row))), false, env);
      case SuggestClose() -> Next.of(m.harness(h.suggest(h.suggest().close())));
      case Suggested(var asked, var query, var picks) ->
          Next.of(
              picks.fold(
                  list -> m.harness(h.suggest(h.suggest().answered(asked, query, list))), e -> m));
      case CommandsListed(var commands) ->
          Next.of(commands.fold(list -> m.harness(h.library(h.library().commands(list))), e -> m));
      case Send(var session) when elsewhere(h, session) -> in(m, session.get(), new Send(), env);
      case Queue(var session) when elsewhere(h, session) -> in(m, session.get(), new Queue(), env);
      case Send _ -> {
        var request = request(h.draft());
        if (request.isEmpty()) {
          yield Next.of(m);
        }
        var slash = Skills.slash(request);
        if (!h.ready()
            && !h.session().busy()
            && slash.filter(x -> LOCAL.contains(x.getKey())).isEmpty()) {
          yield Connect.ask(m, new Send(h.session().id()));
        }
        if (slash.isPresent()) {
          yield slash(m.harness(h.draft("")), slash.get().getKey(), slash.get().getValue(), env);
        }
        yield submit(m, request, env);
      }
      case Queue _ -> {
        var request = request(h.draft());
        if (request.isEmpty() || !h.session().busy() || Skills.slash(request).isPresent()) {
          yield update(m, new Send(), env);
        }
        yield Next.of(
            m.harness(
                h.draft("").layout(queued(h.layout(), h.session().id(), List.of(request), false))));
      }
      case SteerAnswered(var id, var steer, var taken) -> {
        var s = h.byId(id);
        if (s.isEmpty() || !h.layout().sending(id).equals(Optional.of(steer))) {
          yield Next.of(m); // the turn ended meanwhile: its steers were settled then
        }
        var layout = h.layout().sending(id, Optional.empty());
        if (!taken) { // that one and those sent after it wait for the turn to end
          var back = s.get().withdraw(steer);
          var later =
              queued(queued(layout, id, back.requests(), false), id, layout.steers(id), false);
          yield Next.of(m.harness(h.put(back.session()).layout(later.steers(id, List.of()))));
        }
        var waiting = s.get().waiting();
        var after = waiting.stream().dropWhile(x -> !x.id().equals(steer)).skip(1).findFirst();
        var next = m.harness(h.layout(layout));
        yield after
            .map(x -> handOver(next, id, x, env))
            .orElseGet(() -> release(Next.of(next), id, env));
      }
      case Unqueue(var id, var index) -> {
        var taken = unqueued(h, id, index);
        if (taken.isEmpty()) {
          yield Next.of(m);
        }
        var next = taken.get().getValue();
        // taken back to edit: into the composer, when it is empty
        yield Next.of(
            m.harness(
                h.draft().isBlank() && h.session().id().equals(id)
                    ? next.draft(taken.get().getKey())
                    : next));
      }
      case EditQueued(var id, var index) -> {
        var taken = unqueued(h, id, index).filter(x -> h.session().id().equals(id));
        yield Next.of(
            taken
                .map(x -> m.harness(x.getValue().draft(given(List.of(x.getKey()), h.draft()))))
                .orElse(m));
      }
      case Background(var session, var given) -> {
        var id = session.isEmpty() ? h.session().id() : session;
        var s = h.byId(id);
        if (s.isEmpty()) {
          yield Next.of(m);
        }
        var root = h.layout().root(id, m.root());
        var call =
            !given.isEmpty()
                ? given
                : s.get().items().reversed().stream()
                    .filter(i ->
                        i instanceof Session.Tool t
                            && HarnessView.movable(t, s.get(), h.layout().chat()))
                    .map(i -> ((Session.Tool) i).call())
                    .findFirst()
                    .orElse("");
        yield Next.of(
            m,
            Cmd.perform(
                () -> port.background(root, id, call),
                r -> new Backgrounded(id, r.fold(moved -> moved, e -> false))));
      }
      case BackgroundAgent(var session, var agent) -> {
        if (h.byId(session).isEmpty()) {
          yield Next.of(m);
        }
        var root = h.layout().root(session, m.root());
        yield Next.of(
            m,
            Cmd.perform(
                () -> port.background(root, session, agent),
                r -> new Backgrounded(session, r.fold(moved -> moved, e -> false))));
      }
      case Backgrounded(var id, var moved) -> {
        if (moved) {
          yield Next.of(m);
        }
        var provider = provider(h, id);
        yield Toasts.show(
            m,
            Kit.Tone.WARNING,
            "Could not move it to the background",
            switch (provider) {
              case CODEX -> "Codex runs its commands itself and cannot move one.";
              case CLAUDE_CODE -> "It ended already, or Claude Code would not move it.";
              case OPENCODE -> "OpenCode runs its commands itself and cannot move one.";
              case ANTHROPIC, OPENAI -> "It ended already.";
            });
      }
      case Stop() when h.session().busy() -> {
        var session = h.session();
        var id = session.id();
        var stopping = h.layout().status(id, "Stopping…");
        yield Next.of(
            m.harness(h.layout(stopping)),
            Cmd.batch(
                Cmd.perform(
                    () -> {
                      port.stop(id);
                      return true;
                    },
                    r -> new StopReturned(id, session.asking(), r)),
                Cmd.after(STOP_GRACE, new StopDue(id, h.layout().run(id)))));
      }
      case StopDue(var id, var run) ->
          h.byId(id).filter(Session::busy).isPresent() && h.layout().run(id).equals(run)
              ? update(
                  m.harness(h.layout(h.layout().run(id, Optional.empty()))),
                  new Event(id, new AgentEvent.Finished("", true)),
                  env)
              : Next.of(m);
      case Ran(var run, var inner) ->
          h.layout().run(new Ran(run, inner).session()).equals(Optional.of(run))
              ? update(m, inner, env)
              : Next.of(m);
      case Stop() -> Next.of(m);
      case StopReturned(var id, var asking, var result) ->
          result.fold(
              ok ->
                  h.byId(id)
                      .filter(s -> s.phase() == Session.Phase.ASKING && s.asking().equals(asking))
                      .map(s -> update(m, new Event(id, new AgentEvent.Finished("", true)), env))
                      .orElseGet(() -> Next.of(m)),
              error -> Toasts.show(m, Kit.Tone.ERROR, "Could not stop the agent", error));
      case NewSession() -> Next.of(m.harness(h.fresh(m.prefs().defaultMode())));
      case NewWorktreeSession() -> {
        var repo = h.layout().root(h.session().id(), m.root());
        var shell = env.shell();
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  var stamp =
                      LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
                  var place = worktree(repo, stamp);
                  shell
                      .git(
                          repo,
                          "worktree",
                          "add",
                          "-b",
                          place.getValue(),
                          place.getKey().toString())
                      .orElseThrow(() ->
                          new IOException(
                              "git could not make a worktree here: the folder"
                                  + " must be a git repository with a commit"));
                  return place.getKey();
                },
                r -> new WorktreeMade(repo, r)));
      }
      case WorktreeMade(var repo, var folder) ->
          folder.fold(
              path -> {
                var fresh = h.fresh(m.prefs().defaultMode());
                var id = fresh.session().id();
                var next = showSession(m, fresh.layout(fresh.layout().rooted(id, path)), env);
                var owner = m.projects().owner(repo).orElse(repo);
                var shown =
                    Toasts.show(
                        next.state(),
                        Kit.Tone.SUCCESS,
                        "New worktree",
                        "This session works in "
                            + path
                            + " on its own branch. Merge it when you are done.");
                return Next.of(
                    shown.state(), Cmd.batch(next.cmd(), shown.cmd(), Projects.read(owner, env)));
              },
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not start a worktree session", e));
      case DragSession(var id, var drag) -> {
        var n = dropping(h, id, drag);
        yield Next.of(n == h ? m : m.harness(n));
      }
      case DragGroup(var root, var drag) -> {
        var n = droppingGroup(h, root, drag);
        yield Next.of(n == h ? m : m.harness(n));
      }
      case ToggleGroup _ when h.drop().isPresent() ->
          update(m.harness(h.drop(Optional.empty())), msg, env);
      case ToggleGroup(var root) -> {
        var groups = h.layout().groups();
        var next = h.layout().groups(groups.collapsed(root, !groups.collapsed(root)));
        var hidden =
            h.layout().groupOf(h.session().id()).filter(root::equals).isPresent()
                && !h.session().id().equals(root)
                && next.groups().collapsed(root);
        var laid = h.layout(next);
        if (!hidden) {
          yield Next.of(m.harness(laid));
        }
        var at = h.byId(root).map(x -> laid.sessions().indexOf(x));
        yield at.filter(i -> i >= 0 && laid.layout().tabs().contains(root))
            .map(i -> showSession(m, laid.current(i), env))
            .orElseGet(() -> Next.of(m.harness(laid)));
      }
      case Ungroup(var root) -> {
        var members =
            h.layout().segments(h.layout().tabs()).stream()
                .filter(x -> x instanceof TabGroups.Group g && g.root().equals(root))
                .map(TabGroups.Group.class::cast)
                .findFirst()
                .map(TabGroups.Group::tabs)
                .orElse(List.of());
        var others = members.stream().filter(x -> !x.equals(root)).toList();
        yield Next.of(
            m.harness(
                h.layout(
                    h.layout().groups(h.layout().groups().apart(others).collapsed(root, false)))));
      }
      case EditGroup(var root, var at) -> {
        var groups = h.layout().groups();
        var title = h.byId(root).map(Session::title).orElse("");
        yield Next.of(
            m.harness(
                h.dialog(
                    Optional.of(
                        new GroupEdit(root, at, TabGroups.title(groups, root, title), groups)))));
      }
      case GroupName(var name) ->
          h.dialog().orElse(null) instanceof GroupEdit e
              ? Next.of(
                  m.harness(
                      h.dialog(Optional.of(new GroupEdit(e.root(), e.at(), name, e.before())))
                          .layout(h.layout().groups(h.layout().groups().named(e.root(), name)))))
              : Next.of(m);
      case GroupHue(var hue) ->
          h.dialog().orElse(null) instanceof GroupEdit e
              ? Next.of(
                  m.harness(
                      h.layout(
                          h.layout().groups(h.layout().groups().hued(e.root(), Optional.of(hue))))))
              : Next.of(m);
      case KeepGroup() ->
          h.dialog().orElse(null) instanceof GroupEdit
              ? Next.of(m.harness(h.dialog(Optional.empty())))
              : Next.of(m);
      case CancelGroup() ->
          h.dialog().orElse(null) instanceof GroupEdit e
              ? Next.of(
                  m.harness(
                      h.dialog(Optional.empty())
                          .layout(
                              h.layout().groups(h.layout().groups().looked(e.root(), e.before())))))
              : Next.of(m);
      case RemoveFromGroup(var id) ->
          Next.of(
              h.layout()
                  .groupOf(id)
                  .filter(g -> !g.equals(id))
                  .map(g ->
                      m.harness(
                          h.layout(h.layout().groups(h.layout().groups().apart(List.of(id))))))
                  .orElse(m));
      case CloseGroup(var root) -> {
        var members =
            h.layout().segments(h.layout().tabs()).stream()
                .filter(x -> x instanceof TabGroups.Group g && g.root().equals(root))
                .map(TabGroups.Group.class::cast)
                .findFirst()
                .map(TabGroups.Group::tabs)
                .orElse(List.of());
        Next<Pad.Model, Pad.Msg> next =
            Next.of(
                m.harness(h.layout(h.layout().groups(h.layout().groups().collapsed(root, false)))));
        for (var id : members) {
          var after = update(next.state(), new CloseTab(id), env);
          next = Next.of(after.state(), Cmd.batch(next.cmd(), after.cmd()));
        }
        yield next;
      }
      case FolderChecked(var id, var root, var there, var follow) ->
          folderChecked(m, id, root, there.fold(b -> b, e -> false), follow, env);
      case PickSession _ when h.drop().isPresent() ->
          update(m.harness(h.drop(Optional.empty())), msg, env);
      case CloseTab _ when h.drop().isPresent() ->
          update(m.harness(h.drop(Optional.empty())), msg, env);
      case PickSession(var i) ->
          showSession(m, h.current(i).view(h.beside() ? View.EDITOR : View.AGENT), env);
      case RenameSession(var id) ->
          Next.of(
              h.byId(id)
                  .map(s -> m.harness(h.dialog(Optional.of(new RenameView(id, s.title())))))
                  .orElse(m));
      case RenameTitle(var title) ->
          h.dialog().orElse(null) instanceof RenameView(var id, var _)
              ? Next.of(m.harness(h.dialog(Optional.of(new RenameView(id, title)))))
              : Next.of(m);
      case SaveTitle() -> {
        if (!(h.dialog().orElse(null) instanceof RenameView(var id, var title))
            || title.isBlank()) {
          yield Next.of(m);
        }
        var closed = h.dialog(Optional.empty());
        var session = h.byId(id);
        var renamed = session.map(s -> s.titled(title));
        yield renamed.equals(session)
            ? Next.of(m.harness(closed))
            : keep(Next.of(m.harness(closed.put(renamed.orElseThrow()))), id, env, true);
      }
      case Answer(var allow) -> {
        var s = h.session();
        var asked = QuestionCard.asked(s);
        var chat = h.layout().chat();
        if (s.phase() != Session.Phase.ASKING || allow && !QuestionCard.complete(asked, chat)) {
          yield Next.of(m);
        }
        var answers = new HashMap<String, Boolean>();
        s.asking().forEach(t -> answers.put(t.call(), allow));
        var inputs = allow ? QuestionCard.inputs(asked, chat) : Map.<String, String>of();
        for (var a : asked) {
          chat = chat.ask(a.session(), a.tool().call(), QuestionCard.NONE);
        }
        var id = s.id();
        var root = h.layout().root(id, m.root());
        var mode = s.mode();
        long run = RUNS.incrementAndGet();
        var next = s.answered();
        for (var e : inputs.entrySet()) {
          boolean own =
              next.items().stream()
                  .anyMatch(i -> i instanceof Session.Tool t && t.call().equals(e.getKey()));
          next =
              !own
                  ? next
                  : Session.apply(
                      next, new AgentEvent.ToolCall(e.getKey(), Questions.TOOL, e.getValue(), ""));
        }
        yield Next.of(
            m.harness(h.put(next).layout(h.layout().run(id, Optional.of(run)).chat(chat))),
            Cmd.<Pad.Msg>stream(
                emit ->
                    port.answer(
                        root,
                        id,
                        answers,
                        inputs,
                        mode,
                        e -> emit.accept(new Ran(run, new Event(id, e)))),
                r -> new Ran(run, new Ended(id, r))));
      }
      case ComposerKey(var key, var card) -> {
        if (h.draft().isEmpty()) {
          yield update(m, card, env);
        }
        boolean modifierSends = m.prefs().options().bool(GitAiSettings.MODIFIER_SENDS);
        var history = Recall.history(h.session());
        boolean browsing = Recall.browsing(history, h.draft());
        yield switch (key) {
          case "enter" -> {
            if (!modifierSends) {
              yield update(m, new Send(), env);
            }
            yield update(m, new Draft(h.draft() + "\n"), env);
          }
          case "mod-enter" -> update(m, modifierSends ? new Send() : new Queue(), env);
          case "up" -> browsing ? update(m, new RecallOlder(), env) : Next.of(m);
          case "down" -> browsing ? update(m, new RecallNewer(), env) : Next.of(m);
          default -> Next.of(m);
        };
      }
      case Asking(var call, var step) -> {
        var asked =
            QuestionCard.asked(h.session()).stream()
                .filter(a -> a.tool().call().equals(call))
                .findFirst();
        if (asked.isEmpty()) {
          yield Next.of(m);
        }
        var chat = h.layout().chat();
        var a = asked.get();
        var card = QuestionCard.step(a.card(chat), a.questions(), step);
        yield Next.of(m.harness(h.layout(h.layout().chat(chat.ask(a.session(), call, card)))));
      }
      case AnswerAlways() -> {
        var s = h.session();
        if (s.phase() != Session.Phase.ASKING
            || !QuestionCard.complete(QuestionCard.asked(s), h.layout().chat())) {
          yield Next.of(m);
        }
        var rules = new ArrayList<String>();
        for (var t : s.asking()) {
          if (t.name().equals(Questions.TOOL)) {
            continue;
          }
          Permissions.ruleFor(Permissions.Call.of(t.name(), t.input())).ifPresent(rules::add);
        }
        var options = m.prefs().agent().allow(rules);
        var prefs = m.prefs().agent(options);
        var allowed = update(m.prefs(prefs), new Answer(true), env);
        yield Next.of(
            allowed.state(),
            Cmd.batch(
                Cmd.perform(
                    () -> {
                      env.savePrefs().accept(prefs);
                      port.configure(port.settings(), GitAiSettings.agent(prefs));
                      return true;
                    },
                    r -> new Done()),
                allowed.cmd()));
      }
      case ChooseMode(var mode) -> Next.of(m.harness(h.put(h.session().mode(mode))));
      case Event(var id, AgentEvent.Limits(var backend, var report)) ->
          limited(m, backend, report, env);
      case Event(var id, AgentEvent.Within(var agent, var inner))
          when inner instanceof AgentEvent.Limits(var backend, var report) ->
          limited(m, backend, report, env);
      case LimitsRead(var backend, var read) ->
          read.fold(r -> limited(m, backend, r, env), e -> Next.of(m));
      case LimitsKept(var kept) -> {
        var layout = h.layout();
        for (var e :
            kept.entrySet()) { // what this run heard already stands over what the last one kept
          layout = layout.limits(e.getKey(), e.getValue().merge(layout.limits(e.getKey())));
        }
        yield Next.of(m.harness(h.layout(layout)));
      }
      case Event(var id, AgentEvent.Status(var text)) ->
          Next.of(
              h.byId(id).filter(Session::busy).isPresent()
                  ? m.harness(h.layout(h.layout().status(id, text)))
                  : m);
      case Event(var id, var event) -> {
        var remembered = h.byId(id).map(Session::backend).orElse(Session.Backend.NONE);
        Next<Pad.Model, Pad.Msg> next =
            Next.of(
                h.byId(id)
                    .map(s ->
                        m.harness(
                            event instanceof AgentEvent.Finished f
                                ? ended(h, s, f)
                                : h.put(Session.apply(s, event))))
                    .orElse(m));
        if (event instanceof AgentEvent.Backend(var name, var known)
            && known.isEmpty()
            && remembered.known()) {
          next =
              lost(
                  next, id,
                  env); // the backend forgot the conversation: tell it the whole one next time
        }
        if (event instanceof AgentEvent.Model(var model)) {
          var back = kept(next.state(), id, model, env);
          next = Next.of(back.state(), next.cmd().combine(back.cmd()));
        }
        if (event instanceof AgentEvent.Finished) {
          next = pictures(next, id);
        }
        if (event instanceof AgentEvent.Finished(var error, var stopped)
            && error.isEmpty()
            && !stopped) {
          next = settle(next, id, env); // a summary chosen while the turn ran goes in now
          var after = next.state().harness();
          var s = after.byId(id);
          if (s.isPresent()
              && next.state().prefs().options().bool(GitAiSettings.AUTO_COMPACT)
              && Compaction.wanted(
                  after.layout().summary(id),
                  s.get(),
                  ContextUse.of(
                      s.get().usage(), after.model(), after.layout().chat().models().entries()),
                  next.state().prefs().agent().compactAt(),
                  after.model())) {
            var compacting =
                compact(next.state(), id, Compaction.Reason.FULL, env); // made while it goes on
            next = Next.of(compacting.state(), Cmd.batch(next.cmd(), compacting.cmd()));
          }
          next = drain(next, id, env);
        }
        next = release(next, id, env); // a command started: what waits to steer goes in
        next = askGit(next, id, event, env);
        next = rereadTrees(next, id, event, env);
        next =
            AgentFiles.refresh(
                next, m, id, event, env); // the folder panel and quick open see what it made
        next = Previews.refresh(next, m, id, event); // and the files the panel shows
        next = told(next, id, event);
        next = said(next, id, event);
        // a turn that ended or paused is worth keeping; the text streaming in is not
        yield event instanceof AgentEvent.Finished || event instanceof AgentEvent.Approval
            ? keep(next, id, env)
            : next;
      }
      case AnswerGit(var id, var allow) -> {
        var asked = m.harness(h.layout(h.layout().gitAsk(id, false)));
        if (!allow || h.byId(id).isEmpty()) {
          yield Next.of(asked);
        }
        var root = h.layout().root(id, m.root());
        var backend = port.backend(h.layout().pick(id).orElseGet(port::settings));
        yield Next.of(
            asked,
            Cmd.perform(() -> port.allowGitWrites(backend, root), r -> new GitAllowed(id, r)));
      }
      case GitAllowed(var id, var dir) ->
          dir.fold(
              d -> {
                var s = h.byId(id);
                if (s.isEmpty()) {
                  return Next.<Pad.Model, Pad.Msg>of(m);
                }
                var pick = h.layout().pick(id).orElseGet(port::settings);
                var file =
                    port.sandboxSettings(port.backend(pick)).map(f -> " (" + f + ")").orElse("");
                var told =
                    h.put(
                        Session.apply(
                            s.get(),
                            new AgentEvent.Note(
                                backend(pick) + " may write " + d + " now" + file + ".")));
                var retry = told.layout(queued(told.layout(), id, List.of(RETRY_GIT), true));
                return keep(drain(Next.of(m.harness(retry)), id, env), id, env);
              },
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not let the agent write .git", e));
      case Ended(var id, var outcome) -> {
        var ended =
            h.byId(id)
                .filter(s -> s.phase() == Session.Phase.RUNNING)
                .map(s -> {
                  // the agent ends every run itself; a command that failed outside it ends the
                  // session here
                  var error = outcome.fold(v -> "", e -> e);
                  return m.harness(ended(h, s, new AgentEvent.Finished(error, false)));
                });
        var next =
            ended
                .map(n ->
                    said(
                        keep(Next.of(n), id, env),
                        id,
                        new AgentEvent.Finished(outcome.fold(v -> "", e -> e), false)))
                .orElse(Next.of(m));
        yield h.byId(id).isEmpty()
            ? next
            : Next.of(
                next.state(),
                Cmd.batch(
                    next.cmd(),
                    follow(id, env),
                    McpSignIns.look(h.layout().root(id, m.root()), env)));
      }
      case Woke(var id) -> {
        var s = h.byId(id).filter(x -> !x.busy());
        yield s.map(x ->
                Next.of(
                    m.harness(h.put(x.working()).layout(h.layout().elapsed(id, Optional.of(0)))),
                    Cmd.<Pad.Msg>after(SECOND, new Second(id, 1))))
            .orElse(Next.of(m));
      }
      case Followed(var id, var woke, var outcome) ->
          woke
              ? update(m, new Ended(id, outcome), env)
              : h.byId(id).isPresent() && port.follows(id)
                  ? Next.of(m, Cmd.after(FOLLOW_EVERY, new Follow(id)))
                  : Next.of(m);
      case Follow(var id) ->
          h.byId(id).filter(s -> !s.busy()).isPresent() ? Next.of(m, follow(id, env)) : Next.of(m);
      case StoredListed(var entries) ->
          entries.fold(
              list ->
                  Next.<Pad.Model, Pad.Msg>of(
                      m.harness(h.library(h.library().stored(list.entries(), list.now()))),
                      Cmd.after(MINUTE, new Tick())),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not list earlier sessions", e));
      case Reopen(var file) -> {
        var open =
            h.library().files().entrySet().stream()
                .filter(e -> e.getValue().equals(file))
                .findFirst()
                .flatMap(e -> h.byId(e.getKey()));
        if (open.isPresent()) { // already open in this run: show it, do not read it twice
          yield showSession(m, h.current(h.sessions().indexOf(open.get())).view(View.AGENT), env);
        }
        yield Next.of(
            m,
            Cmd.perform(
                () -> env.sessions().load(file), r -> new Reopened(file, r.flatMap(x -> x))));
      }
      case Reopened(var file, var session) ->
          session.fold(
              saved -> showSession(m, h.reopen(saved, file), env),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not open the session", e));
      case Kept(var id, var outcome) ->
          outcome.fold(
              at -> Next.<Pad.Model, Pad.Msg>of(m.harness(h.library(h.library().keptAt(id, at)))),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not update the saved sessions", e));
      case Tick() -> {
        var store = env.sessions();
        yield Next.of(m, Cmd.perform(store::now, r -> new Clock(r.fold(x -> x, e -> 0L))));
      }
      case Clock(var now) -> {
        var read = h.library().now(now);
        yield Next.of(
            read == h.library() ? m : m.harness(h.library(read)), Cmd.after(MINUTE, new Tick()));
      }
      case OpenFile(var path) when h.view() == View.AGENT ->
          Previews.open(m, path, FilePreview.Mode.FILE, 0);
      case OpenDiff(var path) when h.view() == View.AGENT ->
          Previews.open(m, path, FilePreview.Mode.DIFF, 0);
      case Preview _,
          PreviewRead _,
          PreviewShow _,
          PreviewOverview _,
          PreviewTimeline _,
          TimelineToggle _,
          TimelineFold _,
          PreviewClose _,
          ClosePreview _,
          PreviewMode _,
          PreviewBlur _,
          PreviewViewed _,
          PreviewUnmark _,
          PreviewEditor _ ->
          Previews.update(m, msg, env);
      case OpenFile(var path) -> {
        var file = h.layout().root(h.session().id(), m.root()).resolve(path).normalize();
        yield Next.of(
            m,
            Cmd.perform(
                () -> Disk.read(file),
                r ->
                    r.fold(
                        contents ->
                            contents instanceof Disk.Text(var text, var _, var _)
                                ? new FileLoaded(path, Result.ok(text.toString()))
                                : new OpenInEditor(path), // a picture
                        e -> new FileLoaded(path, Result.err(e)))));
      }
      case FileLoaded(var path, var text) ->
          Next.of(
              m.harness(
                  h.dialog(
                      Optional.of(
                          new FileView(
                              path,
                              text.fold(t -> t, e -> "Could not read " + path + ": " + e))))));
      case OpenDiff(var path) -> Next.of(m.harness(h.dialog(Optional.of(new DiffView(path)))));
      case OpenAgent(var session, var agent) ->
          Next.of(m.harness(h.dialog(Optional.of(new AgentView(session, agent)))));
      case StopBackground(var id, var name) -> {
        var root = h.layout().root(id, m.root());
        yield Next.of(
            m,
            Cmd.perform(
                () ->
                    port.stopBackground(root, id, name)
                        .orElseThrow(() ->
                            new IOException(
                                "The agent did not answer in time, or it runs its commands"
                                    + " itself (Codex).")),
                r -> new BackgroundStopped(id, name, r)));
      }
      case BackgroundStopped(var id, var name, var said) ->
          said.fold(
              text -> {
                var s = h.byId(id);
                if (s.isEmpty()) {
                  return Next.<Pad.Model, Pad.Msg>of(m);
                }
                var call = "user-stop-" + s.get().items().size();
                var input =
                    new lotus.agent.Json.Obj(Map.of("name", new lotus.agent.Json.Str(name)))
                        .render();
                var report =
                    text.startsWith("No background command") ? name + " has ended already" : text;
                var next =
                    Session.apply(
                        Session.apply(
                            s.get(), new AgentEvent.ToolCall(call, "stop_background", input, "")),
                        new AgentEvent.ToolResult(call, report, AgentEvent.Outcome.DONE));
                return keep(Next.of(m.harness(h.put(next))), id, env);
              },
              error -> Toasts.show(m, Kit.Tone.WARNING, "Could not stop " + name, error));
      case OpenCommand(var session, var call) ->
          Next.of(m.harness(h.dialog(Optional.of(new CommandView(session, call)))));
      case CloseDialog() when h.dialog().filter(Connect.Open.class::isInstance).isPresent() ->
          Next.of(Connect.closed(m));
      case CloseDialog() ->
          h.dialog()
              .filter(Trusting.Ask.class::isInstance)
              .map(Trusting.Ask.class::cast)
              .map(a -> Trusting.update(m, new Trusting.NotNow(a.questions()), env))
              .orElseGet(() ->
                  Crews.discarded(Next.of(m.harness(h.dialog(Optional.empty()))), h.dialog()));
      case AcceptHunk(var id, var path, var hunk) -> {
        var s = h.byId(id).filter(x -> !x.busy() && x.changes().containsKey(path));
        if (s.isEmpty()) {
          yield Next.of(m);
        }
        var next = s.get().review(s.get().changes().get(path).accept(hunk));
        yield keep(Next.of(m.harness(h.put(next))), id, env);
      }
      case RejectHunk(var id, var path, var hunk) -> {
        var s = h.byId(id).filter(x -> !x.busy() && x.changes().containsKey(path));
        if (s.isEmpty()) {
          yield Next.of(m);
        }
        var change = s.get().changes().get(path);
        var next = change.reject(hunk);
        var file = h.layout().root(id, m.root()).resolve(path).normalize();
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  var now = Files.isRegularFile(file) ? Files.readString(file) : "";
                  var text =
                      Merge.three(change.after(), now, next.after())
                          .orElseThrow(() ->
                              new IOException(
                                  path
                                      + " changed there since the agent's edit;"
                                      + " it was left as it is"));
                  if (text.isEmpty() && next.after().isEmpty()) {
                    Files.deleteIfExists(file); // rejected back to no file
                  } else {
                    Files.createDirectories(file.getParent());
                    AtomicFile.writeString(file, text);
                  }
                  return true;
                },
                r -> new Rejected(id, next, r)));
      }
      case Rejected(var id, var change, var outcome) -> {
        if (outcome instanceof Result.Err<Boolean>(var e)) {
          yield Toasts.show(m, Kit.Tone.ERROR, "Could not reject the change", e);
        }
        var s = h.byId(id);
        if (s.isEmpty()) {
          yield Next.of(m);
        }
        yield keep(Next.of(m.harness(h.put(s.get().review(change)))), id, env);
      }
      case AskRewind(var id, var index) -> {
        var ok =
            h.byId(id)
                .filter(s ->
                    !s.busy()
                        && index >= 0
                        && index < s.items().size()
                        && s.items().get(index) instanceof Session.User);
        yield Next.of(
            ok.isEmpty() ? m : m.harness(h.dialog(Optional.of(new RewindView(id, index)))));
      }
      case Rewind(var id, var index) -> {
        var closed = m.harness(h.dialog(Optional.empty()));
        var s =
            h.byId(id)
                .filter(x ->
                    !x.busy()
                        && index < x.items().size()
                        && x.items().get(index) instanceof Session.User);
        if (s.isEmpty()) {
          yield Next.of(closed);
        }
        var files = s.get().rewind(index).files();
        var root = h.layout().root(id, m.root());
        yield Next.of(
            closed,
            Cmd.perform(() -> Checkpoints.restore(root, files), r -> new Rewound(id, index, r)));
      }
      case Rewound(var id, var index, var report) -> {
        var s =
            h.byId(id)
                .filter(x ->
                    !x.busy()
                        && index < x.items().size()
                        && x.items().get(index) instanceof Session.User);
        if (s.isEmpty()) {
          yield Next.of(m);
        }
        if (report instanceof Result.Err<Checkpoints.Report>(var e)) {
          yield Toasts.show(m, Kit.Tone.ERROR, "Could not rewind", e);
        }
        var r = report.fold(x -> x, e -> null);
        var rewind = s.get().rewind(index);
        var next =
            h.put(rewind.session())
                .library(h.library().reopened(id, file(h, id, env.sessions())))
                .draft(id, rewind.request());
        var store = env.sessions();
        var file = file(h, id, store);
        var root = h.layout().root(id, m.root());
        var back = rewind.session();
        var toast =
            r.conflicts().isEmpty()
                ? Toasts.show(m.harness(next), Kit.Tone.SUCCESS, "Rewound", rewound(r))
                : Toasts.show(
                    m.harness(next),
                    Kit.Tone.WARNING,
                    "Rewound, but some files were kept",
                    rewound(r)
                        + " Your later changes to "
                        + String.join(", ", r.conflicts())
                        + " meet the agent's, so they were left as they are.");
        yield Next.of(
            toast.state(),
            Cmd.batch(
                toast.cmd(),
                Cmd.perform(
                    () -> {
                      port.forget(id, file);
                      store.save(file, back, root);
                      return store.now();
                    },
                    at -> new Kept(id, at))));
      }
      case OpenInEditor(var path) -> {
        var opened = m.harness(h.dialog(Optional.empty()).view(View.EDITOR));
        yield Pad.update(
            opened,
            new Pad.Open(h.layout().root(h.session().id(), m.root()).resolve(path).normalize()),
            env);
      }
      case KeyDraft(var text) -> Next.of(m.harness(h.key(text)));
      case SaveKey() -> {
        var key = h.keyDraft().strip();
        if (key.isEmpty()) {
          yield Next.of(m);
        }
        yield Next.of(m, Cmd.perform(() -> port.saveKey(key), KeySaved::new));
      }
      case SignIn() -> {
        if (!port.canSignIn()) {
          yield Toasts.show(
              m,
              Kit.Tone.WARNING,
              "Install the Anthropic command line",
              "Signing in uses Anthropic's ant command. Install it with: "
                  + ConsoleLogin.INSTALL
                  + ", then sign in again.",
              Optional.of(new Toasts.Action("Copy command", new Menus.Copy(ConsoleLogin.INSTALL))));
        }
        var waiting =
            Toasts.show(
                m,
                Kit.Tone.INFO,
                "Finish signing in in your browser",
                "Choose the organization and workspace whose API usage the agent bills to.");
        yield Next.of(
            waiting.state(), waiting.cmd().combine(Cmd.perform(port::signIn, SignedIn::new)));
      }
      case SignedIn(var model) ->
          model.fold(
              name ->
                  listAfterSignIn(
                      Toasts.show(
                          Settings.console(m.harness(h.setUp(name)), AgentSettings.Auth.CONSOLE),
                          Kit.Tone.SUCCESS,
                          "Signed in",
                          "The agent uses your Anthropic Console account."),
                      port),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not sign in", e));
      case SignInCodex() -> {
        if (!port.canUseCodex()) {
          yield Toasts.show(
              m,
              Kit.Tone.WARNING,
              "Install Codex",
              "Lotuspad runs OpenAI's Codex command line, which signs in with your ChatGPT account,"
                  + " and looks for it where your terminal does. Install it with: "
                  + Codex.INSTALL
                  + ", then try again.",
              Optional.of(new Toasts.Action("Copy command", new Menus.Copy(Codex.INSTALL))));
        }
        var waiting =
            Toasts.show(
                m,
                Kit.Tone.INFO,
                "Signing in to Codex",
                "If your browser opens, sign in with your ChatGPT account there.");
        yield Next.of(
            waiting.state(),
            waiting.cmd().combine(Cmd.perform(port::signInCodex, CodexReady::new)));
      }
      case SignInOpenCode() -> {
        if (!port.canUseOpenCode()) {
          yield Toasts.show(
              m,
              Kit.Tone.WARNING,
              "Install OpenCode",
              "Lotuspad runs OpenCode's own server, which signs in with your OpenCode account."
                  + " Install it with: "
                  + OpenCode.INSTALL
                  + ", then try again.",
              Optional.of(new Toasts.Action("Copy command", new Menus.Copy(OpenCode.INSTALL))));
        }
        yield Next.of(m, Cmd.perform(port::startOpenCodeSignIn, OpenCodeAttempt::new));
      }
      case OpenCodeAttempt(var attempt) ->
          attempt.fold(
              a -> {
                var shown =
                    Toasts.show(
                        m,
                        Kit.Tone.INFO,
                        "Signing in to OpenCode",
                        "Finish in your browser"
                            + (a.instructions().isBlank() ? "." : ": " + a.instructions()),
                        Optional.of(new Toasts.Action("Open page", new Code.OpenLink(a.url()))));
                var opened = Code.update(shown.state(), new Code.OpenLink(a.url()), env);
                return Next.of(
                    opened.state(),
                    shown
                        .cmd()
                        .combine(opened.cmd())
                        .combine(
                            Cmd.perform(() -> port.finishOpenCodeSignIn(a), OpenCodeReady::new)));
              },
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not sign in to OpenCode", e));
      case OpenCodeReady(var status) ->
          status.fold(
              s ->
                  switch (s) {
                    case COMPLETE ->
                        listAfterSignIn(
                            Toasts.show(
                                Settings.provider(
                                    m.harness(
                                        h.setUp("")
                                            .layout(
                                                h.layout()
                                                    .chat(
                                                        h.layout()
                                                            .chat()
                                                            .running(
                                                                ModelMenu.Backend.of(
                                                                    port.settings()))))),
                                    AgentSettings.Provider.OPENCODE),
                                Kit.Tone.SUCCESS,
                                "OpenCode is ready",
                                "The agent runs on OpenCode with your OpenCode account."),
                            port);
                    case EXPIRED ->
                        Toasts.show(
                            m,
                            Kit.Tone.WARNING,
                            "The OpenCode sign-in expired",
                            "Sign in again to get a new page.");
                    case FAILED, PENDING ->
                        Toasts.show(
                            m,
                            Kit.Tone.ERROR,
                            "Could not sign in to OpenCode",
                            "OpenCode said the sign-in failed.");
                  },
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not sign in to OpenCode", e));
      case CodexReady(var model) ->
          model.fold(
              name ->
                  Toasts.show(
                      Settings.provider(m.harness(h.setUp(name)), AgentSettings.Provider.CODEX),
                      Kit.Tone.SUCCESS,
                      "Codex is ready",
                      "The agent runs on Codex with your ChatGPT account."),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not use Codex", e));
      case SignOut() ->
          Next.of(
              m,
              Cmd.perform(
                  () -> {
                    port.signOut();
                    return true;
                  },
                  SignedOut::new));
      case SignedOut(var done) ->
          done.fold(
              ok -> {
                var after =
                    port.ready()
                        ? h
                        : new State(
                            h.view(),
                            h.sessions(),
                            h.current(),
                            h.drafts(),
                            h.dialog(),
                            false,
                            h.keyDraft(),
                            h.model(),
                            h.made(),
                            h.effort(),
                            h.layout(),
                            h.library(),
                            h.suggest(),
                            h.drop());
                return Toasts.show(
                    Settings.console(m.harness(after), AgentSettings.Auth.KEY),
                    Kit.Tone.INFO,
                    "Signed out",
                    port.ready()
                        ? "The agent uses your API key again."
                        : "Paste a key or sign in again.");
              },
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not sign out", e));
      case KeySaved(var model) ->
          model.fold(
              name ->
                  listAfterSignIn(
                      Toasts.show(m.harness(h.setUp(name)), Kit.Tone.SUCCESS, "Model ready", name),
                      port),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not save the key", e));
      case Done() -> Next.of(m);
      case PickModel(var model) ->
          configure(m, port, settingsOf(h, port).withModel(model).withEffort(h.effort()));
      case Configured(var settings) ->
          settings.fold(
              s ->
                  settingsOf(h, port).equals(s)
                      ? Next.<Pad.Model, Pad.Msg>of(
                          m.harness(
                              h.layout(
                                  h.layout()
                                      .chat(h.layout().chat().running(ModelMenu.Backend.of(s))))))
                      : Next.<Pad.Model, Pad.Msg>of(m),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not change the model", e));
      case Attach(var folder) ->
          Next.of(
              m,
              Cmd.perform(
                  () ->
                      folder
                          ? env.chooseFolder().call().map(List::of).orElse(List.of())
                          : env.chooseFiles().call(),
                  r -> new Attached(h.session().id(), r)));
      case PasteFiles(var files) -> {
        var root = m.root();
        var into = Attachments.pasted();
        var session = h.session().id();
        yield Next.of(m, Cmd.perform(() -> kept(files, root, into), r -> new Attached(session, r)));
      }
      case Attached(var session, var files) ->
          files.fold(
              list -> {
                if (h.byId(session).isEmpty()) {
                  return Next.<Pad.Model, Pad.Msg>of(m);
                }
                var draft = h.drafts().getOrDefault(session, "");
                for (var f : list) {
                  var rel =
                      f.toAbsolutePath().normalize().startsWith(m.root())
                          ? relative(m.root(), f)
                          : f.toString();
                  draft = mention(draft, rel);
                }
                return Next.<Pad.Model, Pad.Msg>of(m.harness(h.draft(session, draft)));
              },
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not add files", e));
      case MentionOpenFile() ->
          Next.of(
              m.tab()
                  .flatMap(Pad.Tab::path)
                  .map(p -> m.harness(h.draft(mention(h.draft(), relative(m.root(), p)))))
                  .orElse(m));
      case MentionProblems() -> {
        var file = m.tab().flatMap(Pad.Tab::path);
        var found = file.map(f -> m.code().problems().getOrDefault(f, List.of())).orElse(List.of());
        if (found.isEmpty()) {
          yield Toasts.show(
              m,
              Kit.Tone.INFO,
              "No problems here",
              "The language server reports none for this file.");
        }
        yield Next.of(
            m.harness(
                toComposer(h.draft(problems(h.draft(), relative(m.root(), file.get()), found)))));
      }
      case MentionLines() -> {
        var d = m.doc();
        if (d.isEmpty() || d.get().path().isEmpty()) {
          yield Toasts.show(
              m, Kit.Tone.INFO, "Save the file first", "The agent reads files from disk.");
        }
        var doc = d.get();
        var lines = SelectedLines.of(doc.text(), doc.caret().start(), doc.caret().end());
        var file = doc.path().get();
        var shown =
            file.toAbsolutePath().normalize().startsWith(m.root())
                ? relative(m.root(), file)
                : file.toString();
        var next =
            m.harness(
                toComposer(
                    h.draft(mention(h.draft(), shown, lines.first() + 1, lines.last() + 1))));
        yield Next.of(
            doc.dirty()
                ? next.notice("Unsaved changes: save the file so the agent reads these lines")
                : next);
      }
      case PinSession(var id, var on) -> {
        var layout = h.layout().pin(id, on);
        if (layout == h.layout()) {
          yield Next.of(m);
        }
        var next = m.harness(h.layout(on ? layout.rooted(id, m.root()) : layout));
        yield Next.of(!on && h.session().id().equals(id) ? ofWorkingProject(next) : next);
      }
      case CloseTab(var id) -> {
        var tabs = h.layout().closed(id);
        var mine = projectTabs(m);
        var left = mine.stream().filter(t -> !t.equals(id)).toList();
        if (!h.session().id().equals(id) || tabs.tabs().isEmpty()) {
          yield Next.of(m.harness(h.layout(tabs.tabs().isEmpty() ? h.layout() : tabs)));
        }
        if (left.isEmpty()) { // the project's last tab: a new session takes its place
          yield Next.of(m.harness(h.layout(tabs).fresh(m.prefs().defaultMode())));
        }
        int at = Math.max(0, mine.indexOf(id));
        var next = left.get(Math.min(at, left.size() - 1)); // the tab beside it
        int index = 0;
        for (int i = 0; i < h.sessions().size(); i++) {
          if (h.sessions().get(i).id().equals(next)) {
            index = i;
          }
        }
        yield showSession(m, h.layout(tabs).current(index), env);
      }
      case ToggleRight() -> Next.of(m.harness(h.layout(h.layout().right(!h.layout().right()))));
      case ShowRight() -> {
        var shown =
            m.harness(
                h.layout(
                    h.view() == View.AGENT
                        ? h.layout().right(true)
                        : h.layout().right(true).chat(h.layout().chat().overview(true))));
        yield Next.of(shown, Customize.read(shown, env));
      }
      case ShowBeside(var overview) ->
          Next.of(
              m.harness(
                  h.layout(h.layout().right(true).chat(h.layout().chat().overview(overview)))));
      case UiSignal(var key, var signal, var base) ->
          switch (signal) {
            case Signal.Changed c -> {
              var chat = h.layout().chat();
              var model = Data.set(chat.form(key).orElse(base), c.path(), c.value());
              var next = chat.form(key, model);
              yield Next.of(
                  m.harness(h.layout(h.layout().chat(next))),
                  Cmd.perform(
                      () -> {
                        port.saveForms(next.forms());
                        return true;
                      },
                      r -> new Done()));
            }
            case Signal.Acted a -> {
              var sent = submit(m, GenUi.request(a, Instant.now().toString()), env);
              yield Next.of(
                  sent.state().harness(sent.state().harness().draft(h.draft())), sent.cmd());
            }
            case Signal.Opened o -> update(m, new OpenChatLink(o.url()), env);
          };
      case FormsKept(var kept) -> {
        var chat = h.layout().chat();
        for (var e :
            kept.entrySet()) { // what this run entered already stands over what the last one kept
          if (chat.form(e.getKey()).isEmpty()) {
            chat = chat.form(e.getKey(), e.getValue());
          }
        }
        yield Next.of(m.harness(h.layout(h.layout().chat(chat))));
      }
      case PictureFetched(var address, var picture) ->
          picture.fold(
              p ->
                  Next.of(
                      m.harness(h.layout(h.layout().chat(h.layout().chat().picture(address, p))))),
              e -> Next.of(m));
      case Flip(var key) ->
          Next.of(m.harness(h.layout(h.layout().chat(h.layout().chat().flip(key)))));
      case Unclip(var key) ->
          Next.of(m.harness(h.layout(h.layout().chat(h.layout().chat().unclip(key)))));
      case Fold(var section) -> {
        var folded = m.harness(h.layout(h.layout().chat(h.layout().chat().fold(section))));
        yield section == Chat.Section.CUSTOMIZE
                && !folded.harness().layout().chat().folded().contains(section)
            ? Next.of(folded, Customize.read(folded, env))
            : Next.of(folded);
      }
      case SplitPanel(var drag) ->
          Next.of(
              m.harness(
                  h.layout(h.layout().chat(h.layout().chat().split(drag.fraction(Axis.COLUMN))))));
      case ShowModels(var at) -> ModelMenu.open(m, at, env);
      case ModelsListed(var host, var models) -> {
        var chat = h.layout().chat();
        var known = chat.models(host);
        var listed =
            models.fold(
                list -> new Settings.Models(host, false, list, ""),
                // a failed ask leaves a list it had: a provider offline still shows its models
                e ->
                    new Settings.Models(
                        host, false, known.entries(), known.entries().isEmpty() ? e : ""));
        var next = chat.models(listed);
        var shown = Settings.listed(m.harness(h.layout(h.layout().chat(next))), listed);
        if (models instanceof Result.Err<?>) {
          yield Next.of(shown);
        }
        var kept = next.listed();
        yield Next.of(
            shown,
            Cmd.perform(
                () -> {
                  port.keepModels(kept);
                  return true;
                },
                r -> new Done()));
      }
      case ModelsKept(var lists) -> {
        var chat = h.layout().chat();
        for (var e : lists.fold(x -> x, err -> Map.<String, List<Catalog.Entry>>of()).entrySet()) {
          if (chat.models(e.getKey()).entries().isEmpty()) {
            chat = chat.models(new Settings.Models(e.getKey(), false, e.getValue(), ""));
          }
        }
        var shown = Next.<Pad.Model, Pad.Msg>of(m.harness(h.layout(h.layout().chat(chat))));
        yield port.ready()
            ? ModelMenu.fetch(shown, port, port.settings(), ModelMenu.backends(port), false)
            : shown; // nothing set up: nothing to ask until a sign-in or a key
      }
      case FetchModels(var again) ->
          ModelMenu.fetch(Next.of(m), port, port.settings(), ModelMenu.backends(port), again);
      case OpenChatLink(var target, var label, var editor) -> {
        var address = chatLink(h.layout().root(h.session().id(), m.root()), found(m, target));
        var place = filePlace(address);
        if (place.isEmpty()) {
          yield Code.update(m, new Code.OpenLink(address), env);
        }
        boolean preview = !editor && h.view() == View.AGENT;
        var shown = h.view() == View.AGENT && !preview ? m.harness(h.view(View.EDITOR)) : m;
        var file = place.get().getKey();
        int line = place.get().getValue();
        var open =
            shown.texts().stream()
                .filter(d -> d.path().filter(file::equals).isPresent())
                .findFirst();
        if (open.isPresent() && !preview) {
          yield goToElement(shown, file, line, label, open.get().text(), env);
        }
        var places = places(file, h.layout().root(h.session().id(), m.root()), m.root());
        yield Next.of(
            shown,
            Cmd.perform(
                () -> chatPlace(places, line, label, preview),
                r -> r.fold(x -> x, e -> new ChatPlaceKind(file, line, label, false, preview))));
      }
      case ChatPlaceMissing(var file) ->
          Toasts.show(m, Kit.Tone.ERROR, "Nothing at " + file.getFileName(), file.toString());
      case ChatPlaceKind(var file, var line, var label, var folder, var preview) when folder ->
          Menus.inProject(m, file)
              ? Menus.update(
                  m.harness(h.view(View.EDITOR)), new Menus.RevealInPanel(file, true), env)
              : Menus.update(m, new Menus.Reveal(file), env);
      case ChatPlaceKind(var file, var line, var label, var folder, var preview) when preview ->
          Previews.open(m, file.toString(), FilePreview.Mode.FILE, line < 0 ? 0 : line + 1);
      case ChatPlaceKind(var file, var line, var label, var folder, var preview) ->
          Next.of(
              m, Cmd.perform(() -> Disk.read(file), c -> new ChatPlaceRead(file, line, label, c)));
      case ChatPlaceRead(var file, var line, var label, var contents) ->
          contents.fold(
              c ->
                  goToElement(
                      m,
                      file,
                      line,
                      label,
                      c instanceof Disk.Text t ? t.text() : Rope.empty(),
                      env),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not open " + file.getFileName(), e));
      case ResizeRight(var drag) -> {
        if (drag.phase() == Drag.Phase.START) {
          yield Next.of(m.harness(h.layout(h.layout().base(m.prefs().panel(h.view())))));
        }
        // narrower than the least width the panel closes; the same drag can open it again. One
        // width for
        // every tab the panel shows, so switching tabs never moves the conversation or the sidebar
        int most =
            Prefs.most(
                Prefs.PANEL_MAX,
                Prefs.PANEL_MIN,
                drag.within().width(),
                PadView.CONTENT_BASIS + Pad.SPLITTER); // the text keeps its room
        var fit = Prefs.fit(h.layout().base() - drag.dx(), Prefs.PANEL_MIN, most);
        var next =
            fit.isEmpty()
                ? m.harness(h.layout(h.layout().right(false)))
                : m.prefs(m.prefs().panel(h.view(), fit.getAsInt()))
                    .harness(h.layout(h.layout().right(true)));
        var prefs = next.prefs();
        yield drag.phase() == Drag.Phase.END
            ? Next.of(
                next,
                Cmd.perform(
                    () -> {
                      env.savePrefs().accept(prefs);
                      return true;
                    },
                    r -> new Done()))
            : Next.of(next);
      }
      case ShowContext() -> {
        var id = h.session().id();
        var root = h.layout().root(id, m.root());
        yield Next.of(
            m.harness(h.dialog(Optional.of(new ContextView(id, Optional.empty(), "")))),
            Cmd.perform(() -> port.context(id, root), r -> new ContextRead(id, r)));
      }
      case ContextRead(var id, var read) ->
          h.dialog().filter(d -> d instanceof ContextView v && v.session().equals(id)).isEmpty()
              ? Next.of(m)
              : Next.of(
                  m.harness(
                      h.dialog(
                          Optional.of(
                              new ContextView(
                                  id,
                                  read.fold(Optional::of, e -> Optional.empty()),
                                  read.fold(c -> "", e -> e))))));
      case Compact() when !h.ready() -> Connect.ask(m, msg);
      case Compact() -> {
        var id = h.session().id();
        yield switch (h.layout().summary(id)) {
          case Compaction.Ready r ->
              settle(
                  Next.of(m.harness(h.layout(h.layout().summary(id, Compaction.chosen(r))))),
                  id,
                  env);
          case Compaction.Running r ->
              Next.of(
                  m.harness(
                      h.layout(
                          h.layout()
                              .summary(
                                  id,
                                  new Compaction.Running(
                                      r.upTo(), r.last(), Compaction.Reason.ASKED)))));
          default -> compact(m, id, Compaction.Reason.ASKED, env);
        };
      }
      case Compacted(var id, var asked, var summary) -> {
        var s = h.byId(id);
        if (s.isEmpty() || !h.layout().summary(id).equals(asked)) {
          yield Next.of(m); // dropped meanwhile, or another was asked for since
        }
        if (summary instanceof Result.Err<String>(var e)) {
          yield Toasts.show(
              m.harness(h.layout(h.layout().summary(id, Compaction.IDLE))),
              Kit.Tone.WARNING,
              "Could not sum up the conversation",
              e);
        }
        var made = Compaction.made(asked, summary.fold(x -> x, e -> ""), s.get());
        yield settle(Next.of(m.harness(h.layout(h.layout().summary(id, made)))), id, env);
      }
      case UseSummary(var id) ->
          h.byId(id)
              .flatMap(s -> Compaction.waiting(h.layout().summary(id), s))
              .map(r ->
                  settle(
                      Next.of(m.harness(h.layout(h.layout().summary(id, Compaction.chosen(r))))),
                      id,
                      env))
              .orElse(Next.of(m));
      case KeepConversation(var id) ->
          h.layout().summary(id) instanceof Compaction.Ready r
              ? Next.of(
                  m.harness(
                      h.layout(
                          h.layout()
                              .summary(
                                  id,
                                  new Compaction.Declined(
                                      h.byId(id).map(s -> s.usage().context()).orElse(0),
                                      Optional.of(r))))))
              : Next.of(m);
      case DropSummary(var id) ->
          h.layout().summary(id) instanceof Compaction.Declined(var context, var kept)
              ? Next.of(
                  m.harness(h.layout(h.layout().summary(id, new Compaction.Declined(context)))))
              : Next.of(m);
      case RestoreConversation(var id, var at) -> {
        var s = h.byId(id).filter(x -> !x.busy());
        var undone = s.flatMap(x -> Compaction.undo(x, at));
        if (undone.isEmpty() || Compaction.busy(h.layout().summary(id))) {
          yield Next.of(m);
        }
        var use = ContextUse.of(s.get().usage(), h.model(), h.layout().chat().models().entries());
        int share = m.prefs().agent().compactAt().percent(h.model());
        int context = use.known() ? (int) Math.round(share / 100.0 * use.window()) : 0;
        var back =
            h.put(undone.get().session().forgotten())
                .library(h.library().reopened(id, file(h, id, env.sessions())));
        var agent = env.agent();
        var memory = file(h, id, env.sessions());
        yield keep(
            Next.of(
                m.harness(
                    back.layout(
                        back.layout()
                            .summary(
                                id,
                                new Compaction.Declined(
                                    context, Optional.of(undone.get().summary()))))),
                Cmd.perform(
                    () -> {
                      agent.forget(
                          id,
                          memory); // the next request carries the whole conversation again (Replay)
                      return true;
                    },
                    x -> new Done())),
            id,
            env);
      }
      case ShowSummary(var id) ->
          Next.of(
              m.harness(h.layout(h.layout().chat(h.layout().chat().flip(Chat.summaryKey(id))))));
    };
  }

  /**
   * Reads the commands the shown session's backend runs itself in the folder it works in, then the
   * custom commands and skills of the user and of that folder.
   */
  static Cmd<Pad.Msg> listCommands(Pad.Model m, Pad.Env env) {
    var h = m.harness();
    var root = h.layout().root(h.session().id(), m.root());
    var provider = provider(h, h.session().id());
    var home = AgentSettings.file().getParent();
    var agent = env.agent();
    return Cmd.perform(
        () -> {
          var files = new SkillFiles(home, root);
          return Skills.withNative(
              agent.commands(root, provider),
              Skills.invocable(files.commands(), files.skills()),
              ANSWERED);
        },
        CommandsListed::new);
  }

  /** The slash commands that work with no model: they change the window, not the conversation. */
  private static final Set<String> LOCAL = Set.of("new", "clear", "mode", "model", "help");

  /**
   * What {@code /name arguments} does: a built-in command, a custom one sent as its request, or a
   * warning.
   */
  static Next<Pad.Model, Pad.Msg> slash(Pad.Model m, String name, String arguments, Pad.Env env) {
    var h = m.harness();
    return switch (name) {
      case "compact" -> update(m, new Compact(), env);
      case "new", "clear" -> update(m, new NewSession(), env);
      case "mode" -> {
        var mode =
            switch (arguments.strip().toLowerCase(Locale.ROOT)) {
              case "ask" -> Optional.of(Session.Mode.ASK);
              case "edits", "edit", "accept" -> Optional.of(Session.Mode.ACCEPT_EDITS);
              case "plan" -> Optional.of(Session.Mode.PLAN);
              case "auto" -> Optional.of(Session.Mode.AUTO);
              default -> Optional.<Session.Mode>empty();
            };
        yield mode.map(x -> update(m, new ChooseMode(x), env))
            .orElseGet(() ->
                Toasts.show(
                    m,
                    Kit.Tone.WARNING,
                    "Which mode?",
                    "Write /mode ask, /mode edits, /mode plan or /mode auto."));
      }
      case "model" ->
          arguments.isBlank()
              ? Toasts.show(
                  m, Kit.Tone.WARNING, "Which model?", "Write /model and the model's name.")
              : update(m, new PickModel(arguments.strip()), env);
      case "help" ->
          Toasts.show(
              m,
              Kit.Tone.INFO,
              "Commands",
              String.join(
                  "  ·  ",
                  Stream.concat(BUILT_IN.stream(), h.library().commands().stream())
                      .map(c -> "/" + c.name())
                      .toList()));
      default -> {
        var custom = h.library().commands().stream().filter(c -> c.name().equals(name)).findFirst();
        if (custom.isEmpty()) {
          yield Toasts.show(
              m,
              Kit.Tone.WARNING,
              "No command /" + name,
              "Commands are Markdown files in ~/.lotuspad/commands or the project's"
                  + " .lotuspad/commands. /help lists them.");
        }
        yield submit(m, Skills.expand(custom.get().template(), arguments), env);
      }
    };
  }

  /**
   * The project the window works in: the open folder's, or the open folder when no project holds
   * it.
   */
  static Path workingProject(Pad.Model m) {
    return m.projects().owner(m.root()).orElse(m.root());
  }

  /**
   * Whether session {@code id} belongs to the working project: its working folder is the project or
   * one of its worktrees. A session nothing was asked in has no folder yet and belongs to every
   * project.
   */
  static boolean belongs(Pad.Model m, String id) {
    var root = m.harness().layout().root(id, m.root()).toAbsolutePath().normalize();
    return m.projects().owner(root).orElse(root).equals(workingProject(m));
  }

  /**
   * The session tabs of the working project, in their order. A session another started shows with
   * its starter's, wherever it works.
   */
  static List<String> projectTabs(Pad.Model m) {
    return tabs(m, Set.of());
  }

  /** The project's session tabs and any pinned tabs, in tab order. */
  static List<String> shownTabs(Pad.Model m) {
    return tabs(m, m.harness().layout().pinned());
  }

  private static List<String> tabs(Pad.Model m, Set<String> extra) {
    var layout = m.harness().layout();
    var spawned = layout.bots().spawned();
    return layout.tabs().stream()
        .filter(id ->
            extra.contains(id)
                || belongs(m, id)
                || spawned.containsKey(id) && belongs(m, TabGroups.rootOf(id, spawned)))
        .toList();
  }

  /**
   * {@code m} showing a session of the working project: the shown one when it belongs or has a tab
   * here (a session another started there), else the first of the project's tabs, else a new
   * session. A session never moves the window to another project by itself.
   */
  static Pad.Model ofWorkingProject(Pad.Model m) {
    var h = m.harness();
    if (h.sessions().isEmpty()) {
      return m;
    }
    var tabs = projectTabs(m);
    if (tabs.contains(h.session().id()) || belongs(m, h.session().id())) {
      return m;
    }
    for (var id : tabs) {
      var s = h.byId(id);
      if (s.isPresent()) {
        return m.harness(h.current(h.sessions().indexOf(s.get())));
      }
    }
    var fresh = h.fresh(m.prefs().defaultMode());
    return m.harness(fresh.layout(fresh.layout().right(h.layout().right())));
  }

  /**
   * Show a session with its working folder: the editor's tabs become that folder's, the panels
   * stay.
   */
  private static Next<Pad.Model, Pad.Msg> showSession(Pad.Model m, State shown, Pad.Env env) {
    var id = shown.session().id();
    var group = shown.layout().groupOf(id).filter(g -> !g.equals(id));
    var open =
        group
            .map(g ->
                shown.layout(shown.layout().groups(shown.layout().groups().collapsed(g, false))))
            .orElse(shown);
    var root = open.layout().root(id, m.root()).toAbsolutePath().normalize();
    var selected = m.harness(open);
    if (root.equals(m.root())) {
      return Next.of(selected);
    }
    return Next.of(selected, folderCheck(id, root, true));
  }

  /**
   * {@code next}, which may show another session than {@code before} did, also asking whether the
   * newly shown session's working folder is there, so a session whose worktree is gone is read-only
   * however it came to be shown (picked, its neighbour deleted, the project opened, the workspace
   * restored).
   */
  static Next<Pad.Model, Pad.Msg> checked(Pad.Model before, Next<Pad.Model, Pad.Msg> next) {
    var was = before.harness();
    var h = next.state().harness();
    if (h.sessions().isEmpty()
        || was.sessions() == h.sessions() && was.current() == h.current()
        || !was.sessions().isEmpty() && was.session().id().equals(h.session().id())) {
      return next;
    }
    return checked(next);
  }

  private static Next<Pad.Model, Pad.Msg> checked(Next<Pad.Model, Pad.Msg> next) {
    var m = next.state();
    var h = m.harness();
    var id = h.session().id();
    var root = h.layout().root(id, m.root()).toAbsolutePath().normalize();
    if (root.equals(m.root())) {
      return next;
    }
    return Next.of(m, Cmd.batch(next.cmd(), folderCheck(id, root, false)));
  }

  private static Cmd<Pad.Msg> folderCheck(String id, Path root, boolean follow) {
    return Cmd.perform(
        () -> Files.isDirectory(root), there -> new FolderChecked(id, root, there, follow));
  }

  /**
   * {@code m} told whether session {@code id}'s folder {@code root} is there: gone, the session is
   * read-only and the window stays; there, the window moves to it if the session is still shown and
   * still works there.
   */
  private static Next<Pad.Model, Pad.Msg> folderChecked(
      Pad.Model m, String id, Path root, boolean there, boolean follow, Pad.Env env) {
    var h = m.harness();
    var checked = m.harness(h.layout(h.layout().gone(id, !there)));
    if (!there
        || !follow
        || !h.session().id().equals(id)
        || root.equals(m.root())
        || !root.equals(h.layout().root(id, m.root()).toAbsolutePath().normalize())) {
      return Next.of(checked);
    }
    return Pad.folderOpened(Workspace.followed(checked, root, env), env);
  }

  /** What a read-only session says about itself: its worktree is gone. */
  static String goneLine(Path root) {
    return "This session's worktree was removed (" + root + "). Its conversation is read-only.";
  }

  /** {@code m} refusing to send in session {@code id}, whose folder is gone. */
  private static Next<Pad.Model, Pad.Msg> refused(Pad.Model m, String id) {
    return Toasts.show(
        m,
        Kit.Tone.WARNING,
        "This session is read-only",
        goneLine(m.harness().layout().root(id, m.root())));
  }

  /**
   * {@code h} as the chip of the group headed by {@code root} is dragged: while it moves, the pill
   * under the pointer it would land beside; once let go, the whole group beside it ({@link
   * TabGroups#movedGroup}). Pure.
   */
  static State droppingGroup(State h, String root, Drag drag) {
    var tabs = h.layout().tabs();
    var layout = h.layout();
    var members =
        layout.segments(tabs).stream()
            .filter(x -> x instanceof TabGroups.Group g && g.root().equals(root))
            .map(TabGroups.Group.class::cast)
            .findFirst()
            .map(TabGroups.Group::tabs)
            .orElse(List.of());
    var onto =
        drag.over().stream()
            .map(PadView::sessionOf)
            .flatMap(Optional::stream)
            .filter(tabs::contains)
            .findFirst()
            .filter(x -> !members.contains(x));
    if (drag.phase() != Drag.Phase.END) {
      return h.drop(Optional.of(new TabDrop(root, onto, true)));
    }
    var dropped = h.drop(Optional.empty());
    if (onto.isEmpty()) {
      return dropped;
    }
    var moved =
        TabGroups.movedGroup(tabs, root, onto.get(), layout.bots().spawned(), layout.groups());
    return dropped.layout(dropped.layout().arranged(moved));
  }

  /** Whether {@code session} names a session other than the shown one, open or gone. */
  private static boolean elsewhere(State h, Optional<String> session) {
    return session.filter(x -> !x.equals(h.session().id())).isPresent();
  }

  /**
   * {@code msg} of the shown session's composer done in session {@code id}, the shown session shown
   * again after and {@code id}'s tab left as it was; nothing when {@code id} is gone.
   */
  private static Next<Pad.Model, Pad.Msg> in(Pad.Model m, String id, Msg msg, Pad.Env env) {
    var h = m.harness();
    if (h.byId(id).isEmpty()) {
      return Next.of(m);
    }
    var shown = h.session().id();
    boolean open = h.layout().tabs().contains(id);
    var next = update(m.harness(h.current(indexOf(h, id))), msg, env);
    var after = next.state().harness();
    if (after.byId(shown).isEmpty()) {
      return next;
    }
    var back = after.current(indexOf(after, shown));
    return Next.of(
        next.state().harness(open ? back : back.layout(back.layout().closed(id))), next.cmd());
  }

  private static int indexOf(State h, String id) {
    return h.sessions().indexOf(h.byId(id).orElseThrow());
  }

  /**
   * {@code h} as session tab {@code id} is dragged: while it moves, the pill under the pointer it
   * would take the place of ({@link State#drop}); once let go, in that pill's place, or where it
   * was when it is over no other pill. The shown session stays shown. Pure.
   */
  static State dropping(State h, String id, Drag drag) {
    var tabs = h.layout().tabs();
    var onto =
        drag.over().stream()
            .map(PadView::sessionOf)
            .flatMap(Optional::stream)
            .filter(tabs::contains)
            .findFirst()
            .filter(x -> !x.equals(id));
    if (drag.phase() != Drag.Phase.END) {
      return h.drop(Optional.of(new TabDrop(id, onto)));
    }
    var dropped = h.drop(Optional.empty());
    return onto.map(x -> dropped.layout(dropped.layout().moved(id, tabs.indexOf(x))))
        .orElse(dropped);
  }

  /**
   * {@code m} with {@code request} sent in the shown session, into its running turn when it works,
   * the composer emptied; a warning when no model is set up.
   */
  static Next<Pad.Model, Pad.Msg> submit(Pad.Model m, String request, Pad.Env env) {
    var h = m.harness();
    var s = h.session();
    if (h.layout().gone(s.id())) {
      return refused(m, s.id());
    }
    if (s.busy()) {
      var steers = new ArrayList<>(h.layout().steers(s.id()));
      steers.add(request);
      return release(
          Next.of(m.harness(h.draft("").layout(h.layout().steers(s.id(), steers)))), s.id(), env);
    }
    if (!h.ready()) {
      return unready(m);
    }
    return send(m.harness(h.draft("")), s.id(), request, env);
  }

  /** {@code m} asking for a model, as the agent cannot work without one ({@link Connect}). */
  static Next<Pad.Model, Pad.Msg> unready(Pad.Model m) {
    return Connect.ask(m, Optional.empty());
  }

  /**
   * {@code next} also fetching the web pictures session {@code id}'s UI blocks show and the chat
   * has not yet.
   */
  static Next<Pad.Model, Pad.Msg> pictures(Next<Pad.Model, Pad.Msg> next, String id) {
    var h = next.state().harness();
    var s = h.byId(id);
    if (s.isEmpty()) {
      return next;
    }
    var wanted = GenUi.wanted(s.get(), h.layout().chat().pictures().keySet());
    if (wanted.isEmpty()) {
      return next;
    }
    var cmd = next.cmd();
    for (var a : wanted.stream().limit(16).toList()) {
      cmd =
          Cmd.batch(
              cmd,
              Cmd.perform(
                  () ->
                      GenUi.fetch(a)
                          .fold(
                              p -> p,
                              e -> {
                                throw new IllegalStateException(e);
                              }),
                  r -> new PictureFetched(a, r)));
    }
    return Next.of(next.state(), cmd);
  }

  /**
   * {@code m} with a new session titled {@code title}, shown in a tab of its own and working in
   * {@code root}, that sends {@code request} at once: in the user's default mode, so its edits ask
   * as any session's do, on the provider and model new sessions start on.
   */
  static Next<Pad.Model, Pad.Msg> start(
      Pad.Model m, String title, Path root, String request, Pad.Env env) {
    var made = m.harness().fresh(m.prefs().defaultMode(), title);
    var id = made.session().id();
    return send(m.harness(made.layout(made.layout().rooted(id, root))), id, request, env);
  }

  /** {@code m} sending {@code request} in session {@code id}, which is idle. */
  static Next<Pad.Model, Pad.Msg> send(Pad.Model m, String id, String request, Pad.Env env) {
    var h = m.harness();
    if (h.layout().gone(id)) {
      return refused(m, id);
    }
    var s = h.byId(id).orElseThrow();
    var port = env.agent();
    var now = port.settings();
    var pick =
        h.layout()
            .pick(id)
            .map(now::sendingAs)
            .orElse(now); // from now on its own: another's choice is not
    var by = port.backend(pick);
    var started = s.ask(request).runBy(by);
    var root = h.layout().root(id, m.root()); // a session keeps working in the folder it started in
    if (h.layout().branch(id).isEmpty()) { // the branch it starts on, to tell when it moves
      var on = SessionTrees.home(root, m.projects()).map(Projects.Worktree::label);
      if (on.isPresent()) {
        h = h.layout(h.layout().branch(id, new Branch(on.get(), on.get())));
      }
    }
    var mode = s.mode();
    // a model that may have forgotten the conversation (reopened, rewound, compacted, or run by
    // another backend
    // since) is offered it again with this request; a backend that still remembers it sends the
    // request alone,
    // carried on from the conversation's id at it, and reads the replay only if that id is gone
    var elsewhere = s.ranElsewhere(by);
    var forgot = elsewhere || h.library().reopened().contains(id);
    var replay = forgot ? Replay.message(s, request) : "";
    var backend =
        s.backend().known() && s.backend().name().equals(by) ? s.backend() : Session.Backend.NONE;
    var out = new Outgoing(request, replay, backend);
    var library = forgot ? h.library().remembered(id) : h.library();
    var memory = file(h, id, env.sessions());
    long run = RUNS.incrementAndGet();
    return keep(
        Next.of(
            m.harness(
                h.put(started)
                    .layout(
                        h.layout()
                            .rooted(id, root)
                            .elapsed(id, Optional.of(0))
                            .pick(id, pick)
                            .run(id, Optional.of(run)))
                    .library(library)),
            Cmd.batch(
                Cmd.<Pad.Msg>stream(
                    emit -> {
                      if (!Files.isDirectory(root)) {
                        emit.accept(
                            new FolderChecked(
                                id, root.toAbsolutePath().normalize(), Result.ok(false), false));
                        throw new IllegalStateException(goneLine(root));
                      }
                      port.use(id, pick);
                      if (elsewhere) {
                        port.forget(
                            id, memory); // what it kept of the session misses the other's turns
                      }
                      port.run(
                          root,
                          id,
                          memory,
                          out,
                          mode,
                          e -> emit.accept(new Ran(run, new Event(id, e))));
                    },
                    r -> new Ran(run, new Ended(id, r))),
                Cmd.after(SECOND, new Second(id, 1)),
                projectTrust(by, root))),
        id,
        env);
  }

  /**
   * For a run on Claude Code, Lotuspad's own agent or Codex in {@code root}: the project's own
   * files of that backend that would run something and are not trusted, asked about ({@link
   * ClaudeTrust}, {@link CodexTrust}); until they are, the backend loads only the user's settings.
   */
  static Cmd<Pad.Msg> projectTrust(String by, Path root) {
    var home = Path.of(System.getProperty("user.home"));
    if (by.equals(ClaudeCode.NAME) || by.equals(Agents.NAME)) {
      return Cmd.perform(() -> ClaudeTrust.asked(root, home), Trusting.Found::new);
    }
    if (by.equals(Codex.NAME)) {
      return Cmd.perform(() -> CodexTrust.asked(root, home), Trusting.Found::new);
    }
    return Cmd.none();
  }

  /**
   * {@code next} and, when session {@code id}'s agent waits on a call (a command, or a sub-agent it
   * handed work to) and no steer is being handed over, the first request waiting to steer handed
   * into its turn, so the model reads it when the call is done; a sub-agent Claude Code runs in the
   * foreground goes to the background with it ({@link #handOver}), so the agent reads it now and
   * goes on while the sub-agent works.
   */
  static Next<Pad.Model, Pad.Msg> release(Next<Pad.Model, Pad.Msg> next, String id, Pad.Env env) {
    var m = next.state();
    var h = m.harness();
    var waiting = h.layout().steers(id);
    var s = h.byId(id);
    if (waiting.isEmpty()
        || s.isEmpty()
        || s.get().phase() != Session.Phase.RUNNING
        || h.layout().sending(id).isPresent()
        || !waitsOnCall(s.get())) {
      return next;
    }
    var rest = new ArrayList<>(waiting);
    var steered = s.get().steer(rest.removeFirst());
    var handed =
        handOver(
            m.harness(h.put(steered).layout(h.layout().steers(id, rest))),
            id,
            steered.waiting().getLast(),
            env);
    return Next.of(handed.state(), Cmd.batch(next.cmd(), handed.cmd()));
  }

  /** Whether {@code s}'s agent waits on a tool call it made. */
  static boolean runsCommand(Session s) {
    return s.items().stream()
        .anyMatch(i -> i instanceof Session.Tool t && t.state() == Session.ToolState.RUNNING);
  }

  /**
   * The provider session {@code id} runs on: its own model's, else the one the composer shows
   * running.
   */
  static AgentSettings.Provider provider(State h, String id) {
    return h.layout()
        .pick(id)
        .map(AgentSettings::provider)
        .orElse(h.layout().chat().running().provider());
  }

  /** The session whose agent started sub-agent {@code agent} itself, if one did. */
  static Optional<String> parentOf(State h, String agent) {
    return h.sessions().stream()
        .filter(x ->
            x.items().stream()
                .anyMatch(i -> i instanceof Session.SubAgent a && a.id().equals(agent)))
        .map(Session::id)
        .findFirst();
  }

  /**
   * Whether {@code s}'s agent waits on a call: a command, or a sub-agent working in the foreground.
   */
  static boolean waitsOnCall(Session s) {
    return runsCommand(s) || !foreground(s).isEmpty();
  }

  /**
   * The calls of {@code s}'s sub-agents that work in the foreground, the agent waiting for their
   * answers.
   */
  static List<String> foreground(Session s) {
    return s.items().stream()
        .filter(i -> i instanceof Session.SubAgent a && a.state() == Session.AgentState.RUNNING)
        .map(i -> ((Session.SubAgent) i).id())
        .toList();
  }

  /** {@code m} asking session {@code id}'s backend to take {@code steer} into its running turn. */
  static Next<Pad.Model, Pad.Msg> handOver(
      Pad.Model m, String id, Session.Steer steer, Pad.Env env) {
    var h = m.harness();
    var port = env.agent();
    var root = h.layout().root(id, m.root());
    // Claude Code moves a sub-agent it waits for to the background (its Ctrl+B): the agent reads
    // the steer now
    boolean claude = provider(h, id) == AgentSettings.Provider.CLAUDE_CODE;
    var waited = claude ? h.byId(id).map(Harness::foreground).orElse(List.of()) : List.<String>of();
    return Next.of(
        m.harness(h.layout(h.layout().sending(id, Optional.of(steer.id())))),
        Cmd.perform(
            () -> {
              boolean taken = port.steer(root, id, steer.id(), steer.text());
              if (taken) {
                waited.forEach(call -> port.background(root, id, call));
              }
              return taken;
            },
            r -> new SteerAnswered(id, steer.id(), r.fold(taken -> taken, e -> false))));
  }

  /**
   * {@code h} once session {@code s}'s turn ended with {@code end}: the steers the model never read
   * leave the transcript and, with those never handed over, wait first in the queue, or, when the
   * user stopped the turn of the shown session, go back into the composer before what is written
   * there.
   */
  static State ended(State h, Session s, AgentEvent.Finished end) {
    var id = s.id();
    var over = Session.end(s, end);
    var unread = new ArrayList<>(over.requests());
    unread.addAll(h.layout().steers(id));
    var layout = h.layout().status(id, "").sending(id, Optional.empty()).steers(id, List.of());
    layout = layout.chat(layout.chat().settled(id, Set.of()));
    var next = h.put(over.session());
    if (end.stopped() && h.session().id().equals(id) && !unread.isEmpty()) {
      return next.layout(layout).draft(given(unread, h.draft()));
    }
    return next.layout(queued(layout, id, unread, true));
  }

  /**
   * {@code layout} with {@code requests} waiting for session {@code id}'s turn: before those
   * waiting, or after.
   */
  static Layout queued(Layout layout, String id, List<String> requests, boolean first) {
    if (requests.isEmpty()) {
      return layout;
    }
    var list = new ArrayList<>(first ? requests : layout.queue(id));
    list.addAll(first ? layout.queue(id) : requests);
    return layout.queue(id, list);
  }

  /**
   * Request {@code index} waiting in session {@code id} (those waiting to steer first, then the
   * queue), with {@code h} without it; empty when there is no such request.
   */
  static Optional<Map.Entry<String, State>> unqueued(State h, String id, int index) {
    var steers = new ArrayList<>(h.layout().steers(id));
    var list = new ArrayList<>(h.layout().queue(id));
    if (index < 0 || index >= steers.size() + list.size()) {
      return Optional.empty();
    }
    var text = index < steers.size() ? steers.remove(index) : list.remove(index - steers.size());
    return Optional.of(Map.entry(text, h.layout(h.layout().queue(id, list).steers(id, steers))));
  }

  /**
   * The composer's text with {@code requests} given back before {@code draft}, a blank line between
   * each.
   */
  static String given(List<String> requests, String draft) {
    var parts = new ArrayList<>(requests);
    if (!draft.isBlank()) {
      parts.add(draft);
    }
    return String.join("\n\n", parts);
  }

  /**
   * {@code next} and, when session {@code id} is idle with requests waiting, the first of them
   * sent: a request typed while the agent worked goes out when its turn ends.
   */
  static Next<Pad.Model, Pad.Msg> drain(Next<Pad.Model, Pad.Msg> next, String id, Pad.Env env) {
    var m = next.state();
    var h = m.harness();
    var waiting = h.layout().queue(id);
    if (waiting.isEmpty() || h.byId(id).map(Session::busy).orElse(true) || !h.ready()) {
      return next;
    }
    var rest = new ArrayList<>(waiting);
    var request = rest.removeFirst();
    var sent = send(m.harness(h.layout(h.layout().queue(id, rest))), id, request, env);
    return Next.of(sent.state(), Cmd.batch(next.cmd(), sent.cmd()));
  }

  /**
   * {@code m} asking the model, in the background, to sum up session {@code id} as it stands, for
   * {@code reason}; nothing when nothing was said since its last summary.
   */
  static Next<Pad.Model, Pad.Msg> compact(
      Pad.Model m, String id, Compaction.Reason reason, Pad.Env env) {
    var h = m.harness();
    if (h.layout().gone(id)) {
      return reason == Compaction.Reason.ASKED ? refused(m, id) : Next.of(m);
    }
    var s = h.byId(id);
    var running = s.flatMap(x -> Compaction.start(x, reason));
    if (running.isEmpty()) {
      return Next.of(m);
    }
    var asked = running.get();
    var prompt = Compaction.request(s.get(), asked);
    var root = h.layout().root(id, m.root());
    var port = env.agent();
    return Next.of(
        m.harness(h.layout(h.layout().summary(id, asked))),
        Cmd.perform(() -> port.summarize(root, prompt), r -> new Compacted(id, asked, r)));
  }

  /**
   * {@code next} with session {@code id}'s waiting summary taken in when it is due ({@link
   * Compaction#due}): the summary goes into the transcript, the model forgets the conversation, and
   * its next request carries the summary and what followed it instead; a summary whose conversation
   * is gone is dropped.
   */
  static Next<Pad.Model, Pad.Msg> settle(Next<Pad.Model, Pad.Msg> next, String id, Pad.Env env) {
    var m = next.state();
    var h = m.harness();
    var s = h.byId(id);
    if (s.isEmpty() || !(h.layout().summary(id) instanceof Compaction.Ready r)) {
      return next;
    }
    if (!Compaction.fits(r.upTo(), r.last(), s.get())) {
      return Next.of(m.harness(h.layout(h.layout().summary(id, Compaction.IDLE))), next.cmd());
    }
    if (!Compaction.due(
        r,
        s.get(),
        ContextUse.of(s.get().usage(), h.model(), h.layout().chat().models().entries()))) {
      return next;
    }
    var port = env.agent();
    var memory = file(h, id, env.sessions());
    var taken =
        h.put(Compaction.take(r, s.get()).forgotten()).library(h.library().reopened(id, memory));
    var done =
        Next.of(
            m.harness(taken.layout(taken.layout().summary(id, Compaction.IDLE))),
            Cmd.batch(
                next.cmd(),
                Cmd.perform(
                    () -> {
                      port.forget(
                          id,
                          memory); // the next request carries the summary instead (Replay starts
                      // from it)
                      return true;
                    },
                    x -> new Done())));
    return keep(done, id, env);
  }

  /** What a rewind did, in a sentence. */
  static String rewound(Checkpoints.Report r) {
    int back = r.restored().size() + r.merged().size();
    var files =
        back == 0
            ? "No files needed putting back."
            : back == 1 ? "1 file is back as it was." : back + " files are back as they were.";
    var merged =
        r.merged().isEmpty()
            ? ""
            : " Your own later changes to " + String.join(", ", r.merged()) + " were kept.";
    return files + merged + " The request is in the composer, to edit and send again.";
  }

  /** The file session {@code id} is kept in. */
  static String file(State h, String id, SessionStore store) {
    return h.library().files().getOrDefault(id, store.name(id));
  }

  /**
   * {@code next} and, as a command, writing session {@code id} to disk, unless nothing was asked in
   * it yet.
   */
  static Next<Pad.Model, Pad.Msg> keep(Next<Pad.Model, Pad.Msg> next, String id, Pad.Env env) {
    return keep(next, id, env, false);
  }

  private static Next<Pad.Model, Pad.Msg> keep(
      Next<Pad.Model, Pad.Msg> next, String id, Pad.Env env, boolean named) {
    var m = next.state();
    var kept =
        m.harness()
            .byId(id)
            .filter(s -> named || s.items().stream().anyMatch(i -> i instanceof Session.User));
    if (kept.isEmpty()) {
      return next;
    }
    var session = kept.get();
    var store = env.sessions();
    var file = file(m.harness(), id, store);
    var root = m.harness().layout().root(id, m.root());
    var known = m.harness().library().kept(id, file);
    return Next.of(
        m.harness(m.harness().library(known)),
        Cmd.batch(
            next.cmd(),
            Cmd.perform(
                () -> {
                  store.save(file, session, root, known.revision());
                  return store.now();
                },
                at -> new Kept(id, at))));
  }

  /**
   * Writes every session that is working or waiting, as the app closes. Blocks; call it off the UI
   * thread.
   */
  static void keepBusy(Pad.Model m, Pad.Env env) {
    for (var s : m.harness().sessions()) {
      if (s.busy()) {
        try {
          env.sessions()
              .save(
                  file(m.harness(), s.id(), env.sessions()),
                  s,
                  m.harness().layout().root(s.id(), m.root()),
                  Long.MAX_VALUE);
        } catch (IOException e) {
          System.err.println(
              "lotuspad: could not keep session " + s.title() + ": " + e.getMessage());
        }
      }
    }
  }

  /** Reads what was kept, at launch. */
  static Cmd<Pad.Msg> listStored(Pad.Env env) {
    var store = env.sessions();
    return Cmd.perform(() -> new Stored(store.list(), store.now()), StoredListed::new);
  }

  /**
   * What History offers beyond the open sessions: sessions kept for this project and not open,
   * newest first, and files that could not be read (so the user sees why).
   */
  static List<SessionStore.Entry> earlier(Pad.Model m) {
    var h = m.harness();
    var open =
        h.library()
            .files()
            .values(); // what was kept at launch is never a session of this run, unless reopened
    var shown = new ArrayList<SessionStore.Entry>();
    for (var e : h.library().stored()) {
      if (!open.contains(e.file())
          && e.summary().fold(x -> sameProject(m, x.root()), err -> true)) {
        shown.add(e);
      }
    }
    return SessionList.newestFirst(shown);
  }

  private static boolean sameProject(Pad.Model m, String saved) {
    try {
      var there = Path.of(saved);
      return there.equals(m.root())
          || m.projects()
              .owner(there)
              .flatMap(a -> m.projects().owner(m.root()).map(a::equals))
              .orElse(false);
    } catch (InvalidPathException e) {
      return false;
    }
  }

  private static final Pattern EMPTY_ITEM =
      Pattern.compile("(?m)(\\n\\s*([-*\u2022]|\\d+[.)])\\s*)+\\z");

  /** What a draft asks: without the empty list item a last line break left, and trimmed. */
  static String request(String draft) {
    return EMPTY_ITEM.matcher(draft.stripTrailing()).replaceAll("").strip();
  }

  /**
   * {@code draft} with the problems {@code found} in {@code path}, one per line, each with its
   * place to look.
   */
  static String problems(String draft, String path, List<Lsp.Diagnostic> found) {
    var out = new StringBuilder(draft.isBlank() ? "" : draft.endsWith("\n") ? draft : draft + "\n");
    out.append("Problems in @")
        .append(path.contains(" ") ? "\"" + path + "\"" : path)
        .append(":\n");
    for (var d : found) {
      out.append("- ")
          .append(d.span().start().line() + 1)
          .append(':')
          .append(d.span().start().character() + 1)
          .append(' ')
          .append(d.severity().name().toLowerCase(Locale.ROOT))
          .append(": ")
          .append(d.message().strip().replace('\n', ' '))
          .append(d.source().isEmpty() ? "" : " (" + d.source() + ")")
          .append('\n');
    }
    return out.toString();
  }

  /**
   * {@code h} with its composer in sight, the view the user works in kept: in the Agent view as it
   * is, in the Editor view with the right-hand panel open on the conversation.
   */
  static State toComposer(State h) {
    return h.view() == View.AGENT
        ? h
        : h.layout(h.layout().right(true).chat(h.layout().chat().overview(false)));
  }

  /**
   * {@code files} as they are mentioned once pasted: a picture outside {@code root} copied into
   * {@code into}, where the agent may send it from and a temporary file would not last (a name
   * taken gets a number); the rest as they are.
   */
  static List<Path> kept(List<Path> files, Path root, Path into) throws IOException {
    var out = new ArrayList<Path>();
    var dir = root.toAbsolutePath().normalize();
    for (var f : files) {
      var file = f.toAbsolutePath().normalize();
      var name = file.getFileName() == null ? "" : file.getFileName().toString();
      if (file.startsWith(dir)
          || file.startsWith(into.toAbsolutePath().normalize())
          || Attachments.mediaType(name).isEmpty()
          || !Files.isRegularFile(file)) {
        out.add(file);
        continue;
      }
      Files.createDirectories(into);
      int dot = name.lastIndexOf('.');
      var target = into.resolve(name);
      for (int n = 2; Files.exists(target); n++) {
        target = into.resolve(name.substring(0, dot) + " " + n + name.substring(dot));
      }
      out.add(Files.copy(file, target));
    }
    return out;
  }

  /**
   * {@code m} with the composer's popup {@code s}, and the files and folders for what is typed
   * after an {@code @} searched when no search answered it yet: in the update for a small project,
   * on a virtual thread for a large one, whose answer comes as {@link Suggested}.
   */
  private static Next<Pad.Model, Pad.Msg> suggested(Pad.Model m, Suggestions.State s) {
    var h = m.harness();
    var query = s.unanswered();
    if (query.isEmpty()) {
      return Next.of(s == h.suggest() ? m : m.harness(h.suggest(s)));
    }
    var q = query.get();
    var root = m.root();
    var index = Workbench.index(m);
    var open = openFiles(m);
    if (index.size() <= Suggestions.INLINE) {
      return Next.of(
          m.harness(
              h.suggest(s.found(q, Suggestions.find(root, index, open, q, Suggestions.LIMIT)))));
    }
    var asking = s.asking(q);
    int asked = asking.asked();
    return Next.of(
        m.harness(h.suggest(asking)),
        Cmd.perform(
            () -> Suggestions.find(root, index, open, q, Suggestions.LIMIT),
            r -> new Suggested(asked, q, r)));
  }

  /**
   * The files open in the editor's tabs inside the project, as paths in it, the newest tab first.
   */
  private static List<String> openFiles(Pad.Model m) {
    var out = new ArrayList<String>();
    for (int i = m.docs().size() - 1; i >= 0; i--) {
      m.docs()
          .get(i)
          .path()
          .filter(p -> p.startsWith(m.root()))
          .ifPresent(p -> out.add(relative(m.root(), p)));
    }
    return out;
  }

  /**
   * The popup's chosen row taken: a command written with a space after it, or sent at once when
   * {@code send}; a file's mention in place of what is typed, the caret after it; a folder's left
   * open so its files are offered.
   */
  private static Next<Pad.Model, Pad.Msg> take(Pad.Model m, boolean send, Pad.Env env) {
    var h = m.harness();
    var s = h.suggest();
    if (s.offersCommands(h.draft())) {
      var offered = HarnessView.commands(h);
      if (offered.isEmpty()) {
        return Next.of(m);
      }
      var name = "/" + offered.get(Math.clamp(s.chosen(), 0, offered.size() - 1)).name();
      return send
          ? update(m.harness(h.draft(name)), new Send(), env)
          : update(
              m.harness(h.suggest(s.place(name.length() + 1))),
              new Draft(h.session().id(), name + " "),
              env);
    }
    if (!s.offersFiles(h.draft())) {
      return Next.of(m);
    }
    var pick = s.pick().orElseThrow();
    var taken = Mentions.take(h.draft(), s.typing().orElseThrow(), pick.path(), pick.folder());
    var placed = s.place(taken.caret()).read(taken.text(), taken.caret());
    return suggested(m.harness(h.draft(taken.text()).suggest(placed)), placed);
  }

  /** {@code draft} with {@code @path} added, a space apart from what is there. */
  static String mention(String draft, String path) {
    return mention(draft, path, "");
  }

  /**
   * {@code draft} with {@code @path:from-to} added (just {@code @path:from} for one line), a space
   * apart from what is there; {@code from} and {@code to} count lines from 1, both included. A path
   * with spaces is quoted.
   */
  static String mention(String draft, String path, int from, int to) {
    return mention(draft, path, ":" + from + (to > from ? "-" + to : ""));
  }

  private static String mention(String draft, String path, String lines) {
    var at = "@" + Mentions.written(path) + lines + " ";
    return draft.isEmpty() || draft.endsWith(" ") || draft.endsWith("\n")
        ? draft + at
        : draft + " " + at;
  }

  /**
   * {@code next} with session {@code id} marked as one the backend has to be told again ({@link
   * Outgoing#text()}): its backend lost the conversation, so its next request carries it.
   */
  private static Next<Pad.Model, Pad.Msg> lost(
      Next<Pad.Model, Pad.Msg> next, String id, Pad.Env env) {
    var m = next.state();
    var h = m.harness();
    return Next.of(
        m.harness(h.library(h.library().reopened(id, file(h, id, env.sessions())))), next.cmd());
  }

  /**
   * {@code next} telling each session that ran in this launch when its own checkout is on another
   * branch than git last said: whoever switched it (its agent, another session's, the user), the
   * editor and every session working there now see that branch. Told once a switch, in the
   * conversation, and kept with the session.
   */
  static Next<Pad.Model, Pad.Msg> branchesMoved(Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    var out = next;
    for (var s : next.state().harness().sessions()) {
      var m = out.state();
      var h = m.harness();
      var id = s.id();
      var was = h.layout().branch(id);
      if (was.isEmpty()) {
        continue;
      }
      var root = h.layout().root(id, m.root());
      var home = SessionTrees.home(root, m.projects());
      if (home.isEmpty() || home.get().label().equals(was.get().seen())) {
        continue;
      }
      var now = home.get().label();
      var folder =
          home.get().path().getFileName() == null
              ? home.get().path().toString()
              : home.get().path().getFileName().toString();
      var text =
          now.equals(was.get().started())
              ? folder + " is back on " + now + "."
              : folder
                  + " is now on "
                  + now
                  + " (was "
                  + was.get().seen()
                  + "). The editor and every session working in this folder see this branch; a"
                  + " worktree session keeps a branch of its own.";
      var told = h.byId(id).map(x -> h.put(Session.apply(x, new AgentEvent.Note(text)))).orElse(h);
      var moved = told.layout(told.layout().branch(id, new Branch(was.get().started(), now)));
      out = keep(Next.of(m.harness(moved), out.cmd()), id, env);
    }
    return out;
  }

  /**
   * {@code next} asking git again for the checkouts of session {@code id}'s repository when {@code
   * event} may have changed them: a command that ran git ended, or the turn did. The Overview's
   * Worktrees follow ({@link SessionTrees}).
   */
  static Next<Pad.Model, Pad.Msg> rereadTrees(
      Next<Pad.Model, Pad.Msg> next, String id, AgentEvent event, Pad.Env env) {
    var m = next.state();
    var s = m.harness().byId(id);
    boolean git =
        switch (event) {
          case AgentEvent.Finished _ -> true;
          case AgentEvent.ToolResult(var call, var output, var outcome) ->
              s.map(x -> ranGit(x, call)).orElse(false);
          default -> false;
        };
    if (!git || s.isEmpty()) {
      return next;
    }
    var root = m.harness().layout().root(id, m.root());
    var owner =
        SessionTrees.repo(root, m.projects())
            .map(g -> g.worktrees().getFirst().path())
            .flatMap(p -> m.projects().owner(p).or(() -> Optional.of(p)))
            .orElse(m.projects().owner(root).orElse(root));
    return Next.of(m, Cmd.batch(next.cmd(), Projects.read(owner, env)));
  }

  /**
   * Whether call {@code call} of {@code s} is a command that runs git; looked for from the newest
   * item back.
   */
  private static boolean ranGit(Session s, String call) {
    var items = s.items();
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof Session.Tool t && t.call().equals(call)) {
        return t.name().equals("execute") && t.input().contains("git ");
      }
    }
    return false;
  }

  /** What a session tells its agent once its sandbox's settings let it write {@code .git}. */
  static final String RETRY_GIT =
      "Lotuspad let your sandbox write this repository's .git folder. Try again.";

  /**
   * {@code next} asking, in session {@code id}, to let its backend write the repository's {@code
   * .git} when {@code event} says a command failed there ({@link
   * lotus.agent.SandboxWrites#deniedGit}) and the backend runs commands in a sandbox ({@link
   * AgentPort#sandboxSettings}). Once a run: an answered session asks no more.
   */
  static Next<Pad.Model, Pad.Msg> askGit(
      Next<Pad.Model, Pad.Msg> next, String id, AgentEvent event, Pad.Env env) {
    var h = next.state().harness();
    var inner = event;
    while (inner instanceof AgentEvent.Within(var agent, var e)) {
      inner = e;
    }
    if (!(inner instanceof AgentEvent.ToolResult(var call, var output, var outcome))
        || outcome != AgentEvent.Outcome.FAILED
        || h.layout().gitAsks().containsKey(id)
        || !SandboxWrites.deniedGit(output)) {
      return next;
    }
    var port = env.agent();
    var sandboxed =
        port.sandboxSettings(port.backend(h.layout().pick(id).orElseGet(port::settings)))
            .isPresent();
    return sandboxed
        ? Next.of(next.state().harness(h.layout(h.layout().gitAsk(id, true))), next.cmd())
        : next;
  }

  /**
   * {@code next} with a notification when session {@code id}, not the one shown, ended its turn or
   * stopped to ask ({@code event}), unless the settings say never ({@link GitAiSettings#NOTIFY});
   * its button shows the session.
   */
  static Next<Pad.Model, Pad.Msg> told(Next<Pad.Model, Pad.Msg> next, String id, AgentEvent event) {
    var m = next.state();
    var h = m.harness();
    var s = h.byId(id);
    if (s.isEmpty()
        || h.session().id().equals(id)
        || m.prefs().options().text(GitAiSettings.NOTIFY).equals("never")) {
      return next;
    }
    var name =
        s.get().title().isBlank() ? "A session" : "\u201c" + s.get().title().strip() + "\u201d";
    var show =
        Optional.of(
            new Toasts.Action("Show", (Pad.Msg) new PickSession(h.sessions().indexOf(s.get()))));
    var told =
        switch (event) {
          case AgentEvent.Finished(var error, var stopped) when !stopped ->
              error.isEmpty()
                  ? Toasts.show(m, Kit.Tone.SUCCESS, "Session finished", name + " is done.", show)
                  : Toasts.show(m, Kit.Tone.ERROR, "Session stopped", name + ": " + error, show);
          case AgentEvent.Approval _ when s.get().phase() == Session.Phase.ASKING ->
              Toasts.show(
                  m, Kit.Tone.WARNING, "A session needs an answer", name + " waits for you.", show);
          default -> null;
        };
    return told == null ? next : Next.of(told.state(), Cmd.batch(next.cmd(), told.cmd()));
  }

  /**
   * {@code next} with what a screen reader hears of the shown session {@code id} when {@code event}
   * ends its turn or asks the user: no notification shows for it ({@link #told} tells of the
   * others), so the window says that the agent finished, at once when it failed, or that it waits
   * for an answer. A turn the user stopped says nothing.
   */
  static Next<Pad.Model, Pad.Msg> said(Next<Pad.Model, Pad.Msg> next, String id, AgentEvent event) {
    var h = next.state().harness();
    if (!h.session().id().equals(id)) {
      return next;
    }
    var say =
        switch (event) {
          case AgentEvent.Finished(var error, var stopped) when !stopped ->
              error.isBlank()
                  ? Cmd.<Pad.Msg>announce("The agent finished.")
                  : Cmd.<Pad.Msg>announce(
                      "The agent stopped: " + error.strip(), Access.Politeness.ASSERTIVE);
          case AgentEvent.Approval _ when h.session().phase() == Session.Phase.ASKING ->
              Cmd.<Pad.Msg>announce("The agent needs an answer.");
          default -> Cmd.<Pad.Msg>none();
        };
    return say.leaves().isEmpty() ? next : Next.of(next.state(), next.cmd().combine(say));
  }

  /**
   * The shown session runs on {@code next} from its next request on, and new sessions start on it;
   * the other sessions keep theirs ({@link Layout#picks}), a run going on included.
   */
  static Next<Pad.Model, Pad.Msg> configure(Pad.Model m, AgentPort port, AgentSettings next) {
    var options = GitAiSettings.agent(m.prefs());
    var h = m.harness();
    var id = h.session().id();
    return Next.of(
        m.harness(h.model(next.model(), next.effort()).layout(h.layout().pick(id, next))),
        Cmd.perform(
            () -> {
              port.configure(next, options);
              port.use(id, next);
              return next;
            },
            Configured::new));
  }

  /**
   * Session {@code id} set to run {@code model} again, the model its backend kept after it refused
   * another ({@link AgentEvent.Model}): the shown session as if it were picked, another in its own
   * pick.
   */
  static Next<Pad.Model, Pad.Msg> kept(Pad.Model m, String id, String model, Pad.Env env) {
    var h = m.harness();
    var port = env.agent();
    if (h.session().id().equals(id)) {
      return update(m, new PickModel(model), env);
    }
    var now = port.settings();
    var pick = h.layout().pick(id).map(now::sendingAs).orElse(now).withModel(model);
    return Next.of(
        m.harness(h.layout(h.layout().pick(id, pick))),
        Cmd.perform(
            () -> {
              port.use(id, pick);
              return pick;
            },
            r -> new Done()));
  }

  /** The model settings the shown session runs on: its own, or the port's when it has none yet. */
  static AgentSettings settingsOf(State h, AgentPort port) {
    var now =
        port.settings(); // its keys: those of the picks are the ones in use when they were made
    return h.layout().pick(h.session().id()).map(now::sendingAs).orElse(now);
  }

  /**
   * {@code next} showing the model of the session it shows, when another session than in {@code
   * before} is shown: each session has its own ({@link Layout#picks}).
   */
  static Next<Pad.Model, Pad.Msg> followed(
      Pad.Model before, Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    var h = next.state().harness();
    if (h.sessions().isEmpty()
        || before.harness().sessions().isEmpty()
        || h.session().id().equals(before.harness().session().id())) {
      return next;
    }
    var s = settingsOf(h, env.agent());
    var asked =
        Cmd.batch(
            next.cmd(),
            readLimits(env.agent().backend(s), env)); // its backend's limits, kept fresh
    var model =
        s.model().isBlank() && h.layout().pick(h.session().id()).isEmpty()
            ? env.agent().model()
            : s.model();
    if (model.equals(h.model()) && s.effort() == h.effort()) {
      return Next.of(next.state(), asked);
    }
    var shown =
        h.model(model, s.effort())
            .layout(h.layout().chat(h.layout().chat().running(ModelMenu.Backend.of(s))));
    return Next.of(next.state().harness(shown), asked);
  }

  /**
   * Asks backend {@code backend} for its account's limits in the background ({@link
   * AgentPort#readLimits}); what it says comes as {@link LimitsRead}, and nothing when it cannot
   * say.
   */
  static Cmd<Pad.Msg> readLimits(String backend, Pad.Env env) {
    return Cmd.perform(() -> env.agent().readLimits(backend), r -> new LimitsRead(backend, r));
  }

  /**
   * At launch: the limits kept from the last run at once, then the configured backend's asked
   * again.
   */
  static Cmd<Pad.Msg> startLimits(Pad.Env env) {
    var port = env.agent();
    return Cmd.batch(
        Cmd.perform(port::savedLimits, r -> new LimitsKept(r.fold(kept -> kept, e -> Map.of()))),
        port.ready() ? readLimits(port.backend(), env) : Cmd.none(),
        Cmd.perform(port::savedForms, r -> new FormsKept(r.fold(kept -> kept, e -> Map.of()))));
  }

  /**
   * {@code m} with backend {@code backend}'s report {@code report} laid over the limits it knows,
   * and the limits kept for the next launch when they changed.
   */
  static Next<Pad.Model, Pad.Msg> limited(
      Pad.Model m, String backend, RateLimits report, Pad.Env env) {
    var h = m.harness();
    var layout = h.layout().limits(backend, report);
    if (layout == h.layout()) {
      return Next.of(m);
    }
    var all = layout.limits();
    return Next.of(
        m.harness(h.layout(layout)),
        Cmd.perform(
            () -> {
              env.agent().saveLimits(all);
              return true;
            },
            r -> new Done()));
  }

  /**
   * {@code next} after a sign-in or a saved key, asking the provider the settings send to now for
   * its models again: the account may list others than the one before.
   */
  static Next<Pad.Model, Pad.Msg> listAfterSignIn(Next<Pad.Model, Pad.Msg> next, AgentPort port) {
    var s = port.settings();
    return ModelMenu.fetch(next, port, s, List.of(ModelMenu.Backend.of(s)), true);
  }

  /**
   * The name the backend that runs {@code provider}'s models goes by in its events ({@link
   * AgentEvent.Limits}).
   */
  static String engine(AgentSettings.Provider provider) {
    return switch (provider) {
      case CODEX -> Codex.NAME;
      case CLAUDE_CODE -> ClaudeCode.NAME;
      case OPENCODE -> OpenCode.NAME;
      case ANTHROPIC, OPENAI -> Agents.NAME;
    };
  }

  /**
   * What runs the model of {@code s}, as the panel names it: the service's name, Codex, Claude
   * Code, or the host.
   */
  static String backend(AgentSettings s) {
    if (s.provider() == AgentSettings.Provider.CODEX) {
      return "Codex";
    }
    if (s.provider() == AgentSettings.Provider.CLAUDE_CODE) {
      return "Claude Code";
    }
    if (s.provider() == AgentSettings.Provider.OPENCODE) {
      return "OpenCode";
    }
    return Services.of(s).map(Services.Service::name).orElse(s.host());
  }

  private static final Pattern LINE_END =
      Pattern.compile("(?::(\\d+)(?::\\d+)?(?:-\\d+)?|#L(\\d+)(?:-L?\\d+)?)$");

  /**
   * Where a link to {@code file} may be on disk, in order: the file, then, when the session works
   * in a folder of its own ({@code sessionRoot}, a worktree), the same path in the project ({@code
   * projectRoot}). Pure.
   */
  static List<Path> places(Path file, Path sessionRoot, Path projectRoot) {
    var session = sessionRoot.toAbsolutePath().normalize();
    var project = projectRoot.toAbsolutePath().normalize();
    if (session.equals(project) || !file.startsWith(session)) {
      return List.of(file);
    }
    return List.of(file, project.resolve(session.relativize(file)));
  }

  /**
   * The first of {@code places} that is on disk, as what it is ({@link ChatPlaceKind}); {@link
   * ChatPlaceMissing} for the first when none is. Reads the disk.
   */
  private static Msg chatPlace(List<Path> places, int line, String label, boolean preview) {
    for (var place : places) {
      if (Files.isDirectory(place)) {
        return new ChatPlaceKind(place, line, label, true, preview);
      }
      if (Files.isRegularFile(place)) {
        return new ChatPlaceKind(place, line, label, false, preview);
      }
    }
    return new ChatPlaceMissing(places.getFirst());
  }

  /**
   * Where a link the agent wrote leads: an address with a scheme as it is, a path (absolute, or in
   * {@code root}) as a {@code file:} address, its {@code :12} or {@code #L12} as the line (the
   * first of a range, {@code :12-20} or {@code #L12-L20}). Pure.
   */
  static String chatLink(Path root, String target) {
    return chatLink(root, Path.of(System.getProperty("user.home")), target);
  }

  /**
   * {@link #chatLink(Path, String)} with {@code ~/} read as {@code home}, as a shell reads it.
   * Pure.
   */
  static String chatLink(Path root, Path home, String target) {
    var text = target.strip();
    if (text.equals("~") || text.startsWith("~/")) {
      text = home + text.substring(1);
    }
    var line = LINE_END.matcher(text);
    var bare = line.find() ? text.substring(0, line.start()) : text;
    boolean file = bare.regionMatches(true, 0, "file:", 0, 5);
    if (!file
        && bare.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")
        && !bare.matches("^[a-zA-Z]:[\\\\/].*")) {
      return text;
    }
    line.reset();
    String at = "";
    if (line.find()) {
      at = "#L" + (line.group(1) != null ? line.group(1) : line.group(2));
      text = text.substring(0, line.start());
    }
    try {
      if (file) {
        var uri = new URI(text);
        var path = Path.of(new URI("file", uri.getAuthority(), uri.getPath(), null));
        return path.toUri()
            + (at.isEmpty() && uri.getRawFragment() != null ? "#" + uri.getRawFragment() : at);
      }
      return root.resolve(decoded(text)).toAbsolutePath().normalize().toUri() + at;
    } catch (URISyntaxException | RuntimeException e) {
      return text;
    }
  }

  /**
   * {@code text} with each {@code %XX} run read as the UTF-8 bytes it encodes, as a Markdown link's
   * target writes a space ({@code %20}); as it is when a run is no valid UTF-8. Pure.
   */
  static String decoded(String text) {
    if (text.indexOf('%') < 0) {
      return text;
    }
    var bytes = new ByteArrayOutputStream(text.length());
    for (int i = 0; i < text.length(); ) {
      char c = text.charAt(i);
      int hi = i + 2 < text.length() ? Character.digit(text.charAt(i + 1), 16) : -1;
      int lo = hi >= 0 ? Character.digit(text.charAt(i + 2), 16) : -1;
      if (c == '%' && lo >= 0) {
        bytes.write(hi * 16 + lo);
        i += 3;
      } else {
        int cp = text.codePointAt(i);
        bytes.writeBytes(new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8));
        i += Character.charCount(cp);
      }
    }
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .decode(ByteBuffer.wrap(bytes.toByteArray()))
          .toString();
    } catch (CharacterCodingException e) {
      return text;
    }
  }

  private static final Pattern BARE =
      Pattern.compile(
          "[\\w.-]*\\.[A-Za-z0-9]{1,10}(?::\\d+(?::\\d+)?(?:-\\d+)?|#L\\d+(?:-L?\\d+)?)?");

  /**
   * Whether a code span's {@code text} reads as a file a command-press may open: a path ({@code
   * src/A.java}, {@code ~/.lotuspad/limits.tsv}, {@code ./run.sh}), or a file's name with its
   * extension ({@code Harness.java:12}); not a command, a flag or an address. Pure.
   */
  static boolean pathLike(String text) {
    if (text.isEmpty()
        || text.length() > 260
        || text.startsWith("-")
        || text.chars()
            .anyMatch(c -> Character.isWhitespace(c) || "()[]{}<>|;$*?\"'`=,&!".indexOf(c) >= 0)) {
      return false;
    }
    if (text.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
      return false;
    }
    return text.contains("/") || text.startsWith("~") || BARE.matcher(text).matches();
  }

  /**
   * {@code target}, a link's or a code span's, as the file it means: a name with no folder ({@code
   * Deep.java:3}) that is not in the session's folder is the project's file of that name, as its
   * index has it; anything else as it is.
   */
  private static String found(Pad.Model m, String target) {
    var text = target.strip();
    var bare = LINE_END.matcher(text).replaceFirst("");
    if (!BARE.matcher(text).matches() || bare.contains("/")) {
      return target;
    }
    var root = m.harness().layout().root(m.harness().session().id(), m.root());
    return named(Workbench.index(m), root, bare)
        .filter(f -> !f.equals(root.resolve(bare).normalize()))
        .map(f -> f + text.substring(bare.length()))
        .orElse(target);
  }

  /**
   * The file in {@code index} (the project's, relative to {@code root} or not) named {@code name},
   * the one nearest the root when several are; none when none is. Pure.
   */
  static Optional<Path> named(List<Path> index, Path root, String name) {
    return index.stream()
        .map(p -> p.isAbsolute() ? p : root.resolve(p))
        .filter(p -> p.getFileName() != null && p.getFileName().toString().equals(name))
        .min(Comparator.<Path>comparingInt(Path::getNameCount).thenComparing(Path::toString));
  }

  /**
   * The file and the line (from 0; -1 for none) of a {@code file:} address with {@code #L12}, as
   * {@link #chatLink} writes it.
   */
  static Optional<Map.Entry<Path, Integer>> filePlace(String address) {
    try {
      var uri = new URI(address);
      if (!"file".equalsIgnoreCase(uri.getScheme())) {
        return Optional.empty();
      }
      var file = Path.of(new URI("file", uri.getAuthority(), uri.getPath(), null));
      var fragment = uri.getFragment() == null ? "" : uri.getFragment();
      var m = Pattern.compile("^L?(\\d{1,9})").matcher(fragment);
      return Optional.of(
          Map.entry(file, m.find() ? Math.max(0, Integer.parseInt(m.group(1)) - 1) : -1));
    } catch (URISyntaxException | RuntimeException e) {
      return Optional.empty();
    }
  }

  /**
   * {@code file} in the editor with the element {@code label} names near {@code line} selected
   * ({@link ChatPlace}).
   */
  private static Next<Pad.Model, Pad.Msg> goToElement(
      Pad.Model m, Path file, int line, String label, Rope text, Pad.Env env) {
    var name = file.getFileName() == null ? "" : file.getFileName().toString();
    var at =
        ChatPlace.element(text, line, label, name)
            .orElse(
                new Lsp.Span(new Lsp.Pos(Math.max(0, line), 0), new Lsp.Pos(Math.max(0, line), 0)));
    return Code.update(m, new Code.GoTo(file, at), env);
  }

  /** The changed files of the shown session, as the sidebar lists them. */
  static List<FileChange> changes(State h) {
    return h.session().changes().values().stream().filter(c -> !c.reviewed()).toList();
  }

  /** {@code path} relative to {@code root}, as the agent names files. */
  static String relative(Path root, Path path) {
    return root.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/');
  }
}
