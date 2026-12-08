package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.lsp.ServerConfig;
import lotus.pad.lsp.Trust;
import lotus.pad.lsp.TrustFile;

/**
 * The question asked when a project's configuration names programs to run ({@link Trust}): a dialog
 * naming each file and what it would run, with Trust and Not now. Trust keeps the file's text as
 * trusted in {@code ~/.lotuspad} and applies it whole (the servers start again, the project's
 * settings are read again); Not now keeps the safe parts in use and asks nothing more about that
 * text in this run ({@link Projects.State#declined}). A question that comes while another dialog is
 * open waits behind a notification. Pure: the record is written by a command.
 */
final class Trusting {

  private Trusting() {}

  /** The question about {@code questions}, one per file. */
  record Ask(List<Trust.Question> questions) implements Harness.Dialog {
    Ask {
      questions = List.copyOf(questions);
    }
  }

  /** Messages of the question. */
  sealed interface Msg extends Pad.Msg permits Show, Found, Grant, NotNow, Granted {}

  /** Ask {@code questions} now (a notification's button). */
  record Show(List<Trust.Question> questions) implements Msg {
    Show {
      questions = List.copyOf(questions);
    }
  }

  /**
   * Files found to name programs while something runs (Claude Code's project files as a session
   * starts): asked as {@link #ask} asks.
   */
  record Found(Result<List<Trust.Question>> questions) implements Msg {}

  /** Trust the files of {@code questions} as they were read. */
  record Grant(List<Trust.Question> questions) implements Msg {
    Grant {
      questions = List.copyOf(questions);
    }
  }

  /** Leave the files of {@code questions} untrusted and ask nothing more about them in this run. */
  record NotNow(List<Trust.Question> questions) implements Msg {
    NotNow {
      questions = List.copyOf(questions);
    }
  }

  /** The record was written with {@code questions}' files trusted, or could not be. */
  record Granted(List<Trust.Question> questions, Result<Trust> written) implements Msg {
    Granted {
      questions = List.copyOf(questions);
    }
  }

  /**
   * {@code m} asking {@code q}, unless the user answered Not now about this very text in this run:
   * in the dialog, beside any question it already asks, or behind a notification while another
   * dialog is open.
   */
  static Next<Pad.Model, Pad.Msg> ask(Pad.Model m, Trust.Question q) {
    if (m.projects().declined().contains(q.source())) {
      return Next.of(m);
    }
    var open = m.harness().dialog();
    if (open.isEmpty() || open.get() instanceof Ask) {
      var asked = open.map(d -> ((Ask) d).questions()).orElse(List.of());
      return Next.of(m.harness(m.harness().dialog(Optional.of(new Ask(with(asked, q))))));
    }
    return Toasts.show(
        m,
        Kit.Tone.WARNING,
        "This project's settings run programs",
        q.source().file()
            + " names programs to run. Lotuspad uses its other settings until you trust it.",
        Optional.of(new Toasts.Action("Review", new Show(List.of(q)))));
  }

  /** {@code asked} with {@code q} in place of an earlier question about its file, or at the end. */
  private static List<Trust.Question> with(List<Trust.Question> asked, Trust.Question q) {
    var out = new ArrayList<Trust.Question>();
    boolean placed = false;
    for (var a : asked) {
      if (a.source().file().equals(q.source().file())) {
        if (!placed) {
          out.add(q);
          placed = true;
        }
      } else {
        out.add(a);
      }
    }
    if (!placed) {
      out.add(q);
    }
    return out;
  }

  /** {@code m} with {@code answered} no longer asked: the dialog shows what is left, or closes. */
  private static Pad.Model answered(Pad.Model m, List<Trust.Question> answered) {
    var open = m.harness().dialog();
    if (open.isEmpty() || !(open.get() instanceof Ask a)) {
      return m;
    }
    var left = new ArrayList<>(a.questions());
    left.removeIf(
        q -> answered.stream().anyMatch(x -> x.source().file().equals(q.source().file())));
    return m.harness(
        m.harness().dialog(left.isEmpty() ? Optional.empty() : Optional.of(new Ask(left))));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Show(var questions) -> {
        var out = Next.<Pad.Model, Pad.Msg>of(m.harness(m.harness().dialog(Optional.empty())));
        for (var q : questions) {
          var next = ask(out.state(), q);
          out = Next.of(next.state(), out.cmd().combine(next.cmd()));
        }
        yield out;
      }
      case Found(var found) -> {
        var out = Next.<Pad.Model, Pad.Msg>of(m);
        for (var q : found.fold(qs -> qs, e -> List.<Trust.Question>of())) {
          var next = ask(out.state(), q);
          out = Next.of(next.state(), out.cmd().combine(next.cmd()));
        }
        yield out;
      }
      case NotNow(var questions) -> {
        var projects = m.projects();
        for (var q : questions) {
          projects = projects.declined(q.source());
        }
        yield Next.of(answered(m.projects(projects), questions));
      }
      case Grant(var questions) -> {
        var home = Path.of(System.getProperty("user.home"));
        var sources = questions.stream().map(Trust.Question::source).toList();
        yield Next.of(
            answered(m, questions),
            Cmd.perform(() -> TrustFile.grant(home, sources), r -> new Granted(questions, r)));
      }
      case Granted(var questions, var written) ->
          written.fold(
              trust -> applied(m, questions, env),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not trust the project's settings", e));
    };
  }

  /**
   * After the files of {@code questions} were trusted: the servers start again and the project's
   * settings are read again.
   */
  private static Next<Pad.Model, Pad.Msg> applied(
      Pad.Model m, List<Trust.Question> questions, Pad.Env env) {
    boolean servers = questions.stream().anyMatch(q -> named(q, ServerConfig.FILE));
    boolean settings = questions.stream().anyMatch(q -> named(q, SettingsFile.NAME));
    Next<Pad.Model, Pad.Msg> out = Next.of(m);
    if (servers) {
      out = Code.update(m, new Code.RestartServers(), env);
    }
    Cmd<Pad.Msg> more = settings ? SettingsFile.readProject(m.root()) : Cmd.none();
    return Next.of(out.state(), out.cmd().combine(more));
  }

  private static boolean named(Trust.Question q, String name) {
    var n = q.source().file().getFileName();
    return n != null && n.toString().equals(name);
  }

  /** The question in the middle of the window. */
  static Node<Pad.Msg> dialog(Pad.Model m, Ask a, Kit<Pad.Msg> k, Theme theme) {
    var ui = k.ui();
    var t = k.theme();
    var files = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var q : a.questions()) {
      var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
      rows.add(
          k.text(shown(m.root(), q.source().file()), Type.SM)
              .fontWeight(FontWeight.SEMI_BOLD)
              .color(t.foreground())
              .keepEnd()
              .key("file"));
      for (int i = 0; i < q.programs().size(); i++) {
        var p = q.programs().get(i);
        rows.add(
            ui.column(
                    k.text(p.where(), Type.XS).color(t.mutedForeground()),
                    k.text(p.what(), Type.SM).fontFamily(t.fonts().mono()).color(t.foreground()))
                .gap(t.space(0.5f))
                .key("p" + i));
      }
      files.add(ui.column(rows).gap(t.space(2)).key(q.source().file().toString()));
    }
    var none = new NotNow(a.questions());
    long projects =
        a.questions().stream().map(q -> q.source().file().getParent()).distinct().count();
    var title =
        projects == 1 ? "Trust this project's settings?" : "Trust these projects' settings?";
    var panel =
        ui.column(
                ui.row(
                        k.text(title, Type.LG)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground())
                            .grow(1),
                        k.iconButton(Icons.X, none, Kit.Size.SM))
                    .gap(t.space(3))
                    .align(Align.START),
                k.text(
                        "These settings start programs on your computer. Trust them only if you"
                            + " know where this project comes from.",
                        Type.SM)
                    .color(t.mutedForeground()),
                ui.column(files)
                    .gap(t.space(4))
                    .padding(Insets.of(0, t.space(4), 0, 0))
                    .maxHeight(260)
                    .scrollY(),
                k.text(
                        "Until you trust them, Lotuspad uses the project's other settings, and your"
                            + " own servers and terminal settings for these.",
                        Type.SM)
                    .color(t.mutedForeground()),
                ui.row(
                        ui.spacer(),
                        k.button("Not now", none, Kit.Variant.GHOST),
                        k.button("Trust", new Grant(a.questions()), Kit.Variant.PRIMARY))
                    .gap(t.space(2))
                    .align(Align.CENTER))
            .gap(t.space(4))
            .padding(Insets.all(t.space(6)))
            .width(520)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", none);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90)).onPress(none);
    return k.modal(scrim, panel);
  }

  /** {@code file} as the user knows it: below the open folder, from there. */
  private static String shown(Path root, Path file) {
    return file.startsWith(root) ? root.relativize(file).toString() : file.toString();
  }
}
