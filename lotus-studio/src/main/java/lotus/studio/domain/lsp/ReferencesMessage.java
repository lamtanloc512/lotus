package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * What happens with the results tabs (references, calls, places, problems) and the popup of a short
 * choice at the caret. A tab is named by its stand-in path ({@link ResultsTabs}). Value types.
 */
public sealed interface ReferencesMessage extends Message {

  /** Find References (⇧F12): every use of the symbol at the caret, as a results tab. */
  record FindReferences() implements ReferencesMessage {}

  /** Show Usages (⌥⌘F7): every use of the symbol at the caret, in a popup at the caret. */
  record ShowUsages() implements ReferencesMessage {}

  /** The callers of the function at the caret ({@code incoming}), or what it calls. */
  record ShowCalls(boolean incoming) implements ReferencesMessage {}

  /** Show Problems: the Problems tab where it is, else read the problems' files and open it. */
  record ShowProblems() implements ReferencesMessage {}

  /** The places of {@code query} were read; {@code where} says where they go. */
  record Found(
      References.Query query,
      Optional<Path> origin,
      References.Where where,
      Result<References.Loaded> result)
      implements ReferencesMessage {}

  /** Ask the server the tab's question again. */
  record Refresh(Path tab) implements ReferencesMessage {}

  /** The answer to {@link Refresh}. */
  record Refreshed(Path tab, Result<References.Loaded> result) implements ReferencesMessage {}

  /** Close or open the group of {@code file}. */
  record Fold(Path tab, Path file) implements ReferencesMessage {}

  /** Close every group ({@code fold}) or open them all. */
  record FoldAll(Path tab, boolean fold) implements ReferencesMessage {}

  /** Close or open the group of the place the keyboard is on. */
  record FoldSelected(Path tab, boolean fold) implements ReferencesMessage {}

  /** The filter changed. */
  record Filter(Path tab, String text) implements ReferencesMessage {}

  /** Show only problems of the chosen severity. */
  record FilterSeverity(Path tab, References.SeverityFilter severity)
      implements ReferencesMessage {}

  /** Show {@code lines} lines of context. */
  record Context(Path tab, int lines) implements ReferencesMessage {}

  /** Pin the tab, or let the next search replace it. */
  record TogglePin(Path tab) implements ReferencesMessage {}

  /** Go to {@code hit} of tab {@code tab}. */
  record Select(Path tab, References.Hit hit) implements ReferencesMessage {}

  /** Go to the place the keyboard is on. */
  record Enter(Path tab) implements ReferencesMessage {}

  /** Move the keyboard {@code delta} places along the list. */
  record Move(Path tab, int delta) implements ReferencesMessage {}

  /** Go to the next ({@code delta} 1) or previous place of the newest results, from anywhere. */
  record Go(int delta) implements ReferencesMessage {}

  /** Back to the editor the results were asked from. */
  record Escape(Path tab) implements ReferencesMessage {}

  /** Put the keyboard in the filter field. */
  record FocusFilter(Path tab) implements ReferencesMessage {}

  /** The filter typed in the choice popup. */
  record ChoiceText(String text) implements ReferencesMessage {}

  /** The chosen row of the choice popup moved. */
  record ChoiceMove(int delta) implements ReferencesMessage {}

  /** Follow the chosen row of the choice popup. */
  record ChoiceEnter() implements ReferencesMessage {}

  /** Follow {@code hit}, a row of the choice popup. */
  record ChoicePick(References.Hit hit) implements ReferencesMessage {}

  /** Show the choice popup's places in a results tab instead. */
  record ChoiceTab() implements ReferencesMessage {}

  /**
   * The problems were {@code problems} a while ago ({@link ResultsTabs#REST}): read them again if
   * they still are.
   */
  record ProblemsDue(Map<Path, List<Lsp.Diagnostic>> problems) implements ReferencesMessage {}

  /** The lines of the problems' files were read; {@code show} brings the tab forward. */
  record ProblemsRead(boolean show, Result<References.Loaded> result)
      implements ReferencesMessage {}
}
