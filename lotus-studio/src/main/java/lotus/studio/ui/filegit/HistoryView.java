package lotus.studio.ui.filegit;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.filegit.FileGitMessage;
import lotus.studio.domain.filegit.FileHistory;
import lotus.studio.domain.git.GitRules;

/**
 * View File History's bar over the editor: "History of" the file's path and how many commits, then
 * a row for each commit (its short id, its subject, who and when), a press showing what it did to
 * the file. Pure view.
 */
public final class HistoryView {

  private HistoryView() {}

  /** The bar of {@code s}, while a file's history is listed. */
  public static Optional<Node<Message>> bar(Studio s, Kit<Message> k) {
    return s.history().map(h -> view(h, k));
  }

  private static Node<Message> view(FileHistory h, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    int count = h.commits().size();
    var head =
        ui.row(
                k.text("History of " + h.path(), Type.SM).fontWeight(FontWeight.MEDIUM),
                k.text(String.valueOf(count), Type.XS).color(t.mutedForeground()),
                ui.spacer(),
                k.button(
                    "×",
                    (Message) new FileGitMessage.CloseHistory(),
                    Kit.Variant.GHOST,
                    Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER);
    return ui.column(
            head,
            ui.column(rows(h, k))
                .gap(t.space(0.25f))
                .scrollY()
                .height(Math.min(240, listHeight(k, count))))
        .gap(t.space(1))
        .onKey("escape", (Message) new FileGitMessage.CloseHistory());
  }

  private static float listHeight(Kit<Message> k, int n) {
    return Math.max(1, n) * (k.metrics(Kit.Size.DEFAULT).height() + k.theme().space(0.25f));
  }

  /**
   * A row for each commit: its short id, its subject, who and when; a press shows what it did to
   * the file.
   */
  private static List<Node.Keyed<Message>> rows(FileHistory h, Kit<Message> k) {
    var t = k.theme();
    var out = new ArrayList<Node.Keyed<Message>>();
    for (var c : h.commits()) {
      var subject = c.summary().isEmpty() ? "(no message)" : c.summary();
      out.add(
          k.item(
                  Kit.Size.SM,
                  false,
                  List.of(
                      k.text(GitRules.shortId(c.oid()), Type.SM)
                          .fontFamily(t.fonts().mono())
                          .color(t.info())
                          .maxLines(1),
                      k.text(subject, Type.SM).color(t.foreground()).maxLines(1).grow(1),
                      k.text(
                              c.author()
                                  + " · "
                                  + LocalDate.ofInstant(c.time(), ZoneId.systemDefault()),
                              Type.XS)
                          .color(t.mutedForeground())
                          .maxLines(1)))
              .onPress(new FileGitMessage.OpenCommit(h.top(), h.path(), c))
              .key(c.oid()));
    }
    return out;
  }
}
