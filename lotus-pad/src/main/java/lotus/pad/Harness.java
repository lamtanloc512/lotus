package lotus.pad;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;

/**
 * Lotuspad as a coding-agent harness: its sessions with the agent, the request being written, the dialog
 * that shows a file or a diff over the conversation, and the model's setup. Value types and a pure
 * {@link #update}; the agent itself runs in commands through the {@link AgentPort}.
 */
final class Harness {

    private Harness() {
    }

    /** What the main area shows. */
    enum View {
        /** The conversation with the agent. */
        AGENT,
        /** The text editor and its tabs. */
        EDITOR
    }

    /** A window over the conversation. */
    sealed interface Dialog permits FileView, DiffView, Settings.Open {
    }

    /** A file's text, read when the dialog opened. */
    record FileView(String path, String text) implements Dialog {
    }

    /** The changes the session made to a file. */
    record DiffView(String path) implements Dialog {
    }

    /**
     * The harness's part of the editor's state.
     *
     * @param view     what the main area shows
     * @param sessions the sessions, oldest first; never empty
     * @param current  the shown session
     * @param draft    the request being written
     * @param dialog   the dialog open over the conversation, if any
     * @param ready    a model is set up
     * @param keyDraft the API key being typed in the setup card
     * @param model    the model's name
     * @param made     sessions made so far, for their ids
     */
    record State(View view, List<Session> sessions, int current, String draft, Optional<Dialog> dialog, boolean ready,
                 String keyDraft, String model, int made) {

        State {
            sessions = List.copyOf(sessions);
            if (sessions.isEmpty()) {
                throw new IllegalArgumentException("a harness has at least one session");
            }
            current = Math.clamp(current, 0, sessions.size() - 1);
            Objects.requireNonNull(view, "view");
            Objects.requireNonNull(draft, "draft");
            Objects.requireNonNull(dialog, "dialog");
            Objects.requireNonNull(keyDraft, "keyDraft");
            Objects.requireNonNull(model, "model");
        }

        static State initial(boolean ready, String model) {
            return initial(ready, model, Session.Mode.ASK);
        }

        static State initial(boolean ready, String model, Session.Mode mode) {
            return new State(View.AGENT, List.of(Session.start("s1", mode)), 0, "", Optional.empty(), ready, "", model, 1);
        }

        Session session() {
            return sessions.get(current);
        }

        State view(View v) {
            return new State(v, sessions, current, draft, dialog, ready, keyDraft, model, made);
        }

        State draft(String d) {
            return new State(view, sessions, current, d, dialog, ready, keyDraft, model, made);
        }

        State dialog(Optional<Dialog> d) {
            return new State(view, sessions, current, draft, d, ready, keyDraft, model, made);
        }

        State key(String k) {
            return new State(view, sessions, current, draft, dialog, ready, k, model, made);
        }

        State setUp(String modelName) {
            return new State(view, sessions, current, draft, dialog, true, "", modelName, made);
        }

        State current(int i) {
            return new State(view, sessions, i, draft, dialog, ready, keyDraft, model, made);
        }

        /** {@code s} in place of the session with its id. */
        State put(Session s) {
            var list = new ArrayList<>(sessions);
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id().equals(s.id())) {
                    list.set(i, s);
                }
            }
            return new State(view, list, current, draft, dialog, ready, keyDraft, model, made);
        }

        Optional<Session> byId(String id) {
            return sessions.stream().filter(s -> s.id().equals(id)).findFirst();
        }

        /** Without session {@code i}; the last one left gives way to a new, empty session in {@code mode}. */
        State without(int i, Session.Mode mode) {
            var list = new ArrayList<>(sessions);
            list.remove(i);
            int n = made;
            if (list.isEmpty()) {
                list.add(Session.start("s" + (++n), mode));
            }
            int shown = i < current ? current - 1 : Math.min(current, list.size() - 1);
            return new State(view, list, shown, draft, dialog, ready, keyDraft, model, n);
        }

        /** A new, empty session in {@code mode}, shown. */
        State fresh(Session.Mode mode) {
            var list = new ArrayList<>(sessions);
            list.add(Session.start("s" + (made + 1), mode));
            return new State(View.AGENT, list, list.size() - 1, "", Optional.empty(), ready, keyDraft, model, made + 1);
        }
    }

    /** Messages of the harness. */
    sealed interface Msg extends Pad.Msg {
    }

    /** Show the conversation or the editor. */
    record ShowView(View view) implements Msg {
    }

    /** The request being written changed. */
    record Draft(String text) implements Msg {
    }

    /** Send the request to the agent. */
    record Send() implements Msg {
    }

    /** Stop the agent's run. */
    record Stop() implements Msg {
    }

    /** Start a new session. */
    record NewSession() implements Msg {
    }

    /** Show session {@code index}. */
    record PickSession(int index) implements Msg {
    }

    /** Allow or deny every call the agent waits on. */
    record Answer(boolean allow) implements Msg {
    }

    /** What the agent may do alone in this session. */
    record ChooseMode(Session.Mode mode) implements Msg {
    }

    /** Something the agent reported in session {@code session}. */
    record Event(String session, AgentEvent event) implements Msg {
    }

    /** A run's command ended (normally the agent has already said so). */
    record Ended(String session, Result<Void> outcome) implements Msg {
    }

    /** Show a file of the folder in a dialog. */
    record OpenFile(String path) implements Msg {
    }

    /** A file for the dialog was read. */
    record FileLoaded(String path, Result<String> text) implements Msg {
    }

    /** Show the session's changes to a file in a dialog. */
    record OpenDiff(String path) implements Msg {
    }

    /** Close the dialog. */
    record CloseDialog() implements Msg {
    }

    /** Close the dialog and open the file in the editor. */
    record OpenInEditor(String path) implements Msg {
    }

    /** The API key being typed changed. */
    record KeyDraft(String text) implements Msg {
    }

    /** Save the typed key. */
    record SaveKey() implements Msg {
    }

    /** The key was saved (the model's name) or not. */
    record KeySaved(Result<String> model) implements Msg {
    }

    /** A command whose outcome needs nothing. */
    record Done() implements Msg {
    }

    /** The next editor state for harness message {@code msg}. */
    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var h = m.harness();
        var port = env.agent();
        return switch (msg) {
            case ShowView(var v) -> Next.of(m.harness(h.view(v)));
            case Draft(var text) -> Next.of(m.harness(h.draft(text)));
            case Send() -> {
                var request = h.draft().strip();
                var s = h.session();
                if (request.isEmpty() || s.busy()) {
                    yield Next.of(m);
                }
                if (!h.ready()) {
                    yield Next.of(m.notice("Set up a model first: paste an API key in the card above the composer"));
                }
                var started = s.ask(request);
                var root = m.root();
                var id = s.id();
                var mode = s.mode();
                yield Next.of(m.harness(h.put(started).draft("")), Cmd.<Pad.Msg>stream(
                        emit -> port.run(root, id, request, mode, e -> emit.accept(new Event(id, e))),
                        r -> new Ended(id, r)));
            }
            case Stop() -> {
                var id = h.session().id();
                yield Next.of(m, Cmd.perform(() -> {
                    port.stop(id);
                    return true;
                }, r -> new Done()));
            }
            case NewSession() -> Next.of(m.harness(h.fresh(m.prefs().defaultMode())));
            case PickSession(var i) -> Next.of(m.harness(h.current(i).view(View.AGENT)));
            case Answer(var allow) -> {
                var s = h.session();
                if (s.phase() != Session.Phase.ASKING) {
                    yield Next.of(m);
                }
                var answers = new HashMap<String, Boolean>();
                s.asking().forEach(t -> answers.put(t.call(), allow));
                var root = m.root();
                var id = s.id();
                var mode = s.mode();
                yield Next.of(m.harness(h.put(s.answered())), Cmd.<Pad.Msg>stream(
                        emit -> port.answer(root, id, answers, mode, e -> emit.accept(new Event(id, e))),
                        r -> new Ended(id, r)));
            }
            case ChooseMode(var mode) -> Next.of(m.harness(h.put(h.session().mode(mode))));
            case Event(var id, var event) -> Next.of(h.byId(id).map(s -> m.harness(h.put(Session.apply(s, event))))
                    .orElse(m));
            case Ended(var id, var outcome) -> Next.of(h.byId(id).map(s -> {
                // the agent ends every run itself; a command that failed outside it ends the session here
                if (s.phase() == Session.Phase.RUNNING) {
                    var error = outcome.fold(v -> "", e -> e);
                    return m.harness(h.put(Session.apply(s, new AgentEvent.Finished(error, false))));
                }
                return m;
            }).orElse(m));
            case OpenFile(var path) -> {
                var file = m.root().resolve(path).normalize();
                yield Next.of(m, Cmd.perform(() -> Files.readString(file), r -> new FileLoaded(path, r)));
            }
            case FileLoaded(var path, var text) -> Next.of(m.harness(h.dialog(Optional.of(new FileView(path,
                    text.fold(t -> t, e -> "Could not read " + path + ": " + e))))));
            case OpenDiff(var path) -> Next.of(m.harness(h.dialog(Optional.of(new DiffView(path)))));
            case CloseDialog() -> Next.of(m.harness(h.dialog(Optional.empty())));
            case OpenInEditor(var path) -> {
                var opened = m.harness(h.dialog(Optional.empty()).view(View.EDITOR));
                yield Pad.update(opened, new Pad.Open(m.root().resolve(path).normalize()), env);
            }
            case KeyDraft(var text) -> Next.of(m.harness(h.key(text)));
            case SaveKey() -> {
                var key = h.keyDraft().strip();
                if (key.isEmpty()) {
                    yield Next.of(m);
                }
                yield Next.of(m, Cmd.perform(() -> port.saveKey(key), KeySaved::new));
            }
            case KeySaved(var model) -> model.fold(name -> Next.<Pad.Model, Pad.Msg>of(m.harness(h.setUp(name))
                            .notice("Model ready: " + name)),
                    e -> Next.of(m.notice("Could not save the key: " + e)));
            case Done() -> Next.of(m);
        };
    }

    /** The changed files of the shown session, as the sidebar lists them. */
    static List<lotus.agent.FileChange> changes(State h) {
        return List.copyOf(h.session().changes().values());
    }

    /** {@code path} relative to {@code root}, as the agent names files. */
    static String relative(Path root, Path path) {
        return root.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }
}
