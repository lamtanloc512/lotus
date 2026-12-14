package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Message;

/** What happens with the language servers and the features they give the editor. Value types. */
public sealed interface LspMessage extends Message {

  /** A server reported something on its own: problems, its state, a notice. */
  record Event(Lsp.Event event) implements LspMessage {}

  /**
   * The servers were told of the documents that opened, changed, were saved or closed; answers the
   * languages of those just opened that no installed server serves.
   */
  record Synced(Result<List<MissingServer>> missing) implements LspMessage {}

  /** Stop every server and start them again with their settings read anew. */
  record Restart() implements LspMessage {}

  /** The servers stopped, and the open documents were given to them again. */
  record Restarted(Result<List<MissingServer>> missing) implements LspMessage {}

  /**
   * A command ended well (an install, say): look on the disk again and open the files of languages
   * that had no server where one is found now.
   */
  record Recheck() implements LspMessage {}

  /** The files waiting for a server were given to those found; answers what is still missing. */
  record Rechecked(Result<List<MissingServer>> missing) implements LspMessage {}

  /** Open the status bar's menu of the language servers, hung from {@code at}. */
  record ServerMenu(Anchor at) implements LspMessage {}

  /** Close the servers' menu. */
  record CloseServerMenu() implements LspMessage {}

  /** Show the Language servers page of Settings. */
  record ShowServers() implements LspMessage {}

  /** Where the shown editor's caret is drawn, which the popups hang from. */
  record CaretAt(Anchor at) implements LspMessage {}

  /** Show the completions at the caret (⌃Space). */
  record Complete() implements LspMessage {}

  /**
   * The server's completions for {@code file} at {@code from}, asked while it held {@code text}.
   */
  record Completed(Path file, int from, Result<List<Lsp.Completion>> items) implements LspMessage {}

  /** The item numbered {@code ref} of {@code file}'s list, filled in by the server. */
  record Resolved(Path file, long ref, Result<Lsp.Completion> item) implements LspMessage {}

  /** Choose the row {@code delta} rows on in the completion list. */
  record Move(int delta) implements LspMessage {}

  /** Type the chosen completion. */
  record Accept() implements LspMessage {}

  /** Type the completion of row {@code index}, pressed. */
  record AcceptAt(int index) implements LspMessage {}

  /** Close the popup over the editor. */
  record Dismiss() implements LspMessage {}

  /**
   * The pointer rested on {@code index} of the shown text, or left it ({@code -1}), or a press or
   * the wheel ended the hover ({@code -2}).
   */
  record Hovered(int index, Anchor at) implements LspMessage {}

  /** While a card is open, the pointer reached {@code index} along the text. */
  record HoverMoved(int index, Anchor at) implements LspMessage {}

  /** The pointer came onto the hover card or left it. */
  record CardOver(boolean over) implements LspMessage {}

  /** The grace after the pointer left for the {@code leaves}th time ended. */
  record HoverGrace(Path file, int leaves) implements LspMessage {}

  /**
   * What the server said of {@code over} of {@code file}, asked for the pointer at {@code index}.
   */
  record HoverShown(Path file, Rope text, TextRange over, int index, Result<Optional<String>> said)
      implements LspMessage {}

  /** A link in a card was pressed. */
  record OpenLink(String target) implements LspMessage {}

  /**
   * Go to the next problem after the caret in the shown file ({@code forward}), or the one before.
   */
  record NextProblem(boolean forward) implements LspMessage {}

  /** Ask the servers where {@code goal} goes from the caret: F12 and its kin. */
  record Find(Goal goal) implements LspMessage {}

  /** The places the servers found for {@code goal} from {@code index} of {@code file}. */
  record Found(Goal goal, Path file, int index, Result<List<Lsp.Location>> places)
      implements LspMessage {}

  /** Go to {@code place}, remembering where the caret was (Go Back comes back to it). */
  record GoTo(Lsp.Location place) implements LspMessage {}

  /** Go back to where the caret was before the last jump (⌃-). */
  record Back() implements LspMessage {}

  /** Go forward to where Go Back came from (⌃⇧-). */
  record Forward() implements LspMessage {}

  /** The command key was held and the text pressed at {@code index}: Go to Definition there. */
  record CommandClicked(int index, Anchor at) implements LspMessage {}

  /** The folder of package {@code name} in the JDK's sources, looked for, or why it was not. */
  record PackageFound(String name, Result<Optional<Path>> folder) implements LspMessage {}

  /**
   * Where the import path {@code path} command-clicked at {@code at} of {@code file} leads, as the
   * servers found.
   */
  record ImportFollowed(Path file, Lsp.Pos at, String path, Result<Followed> found)
      implements LspMessage {}

  /** The command key is held over {@code index} of the shown text, or left it ({@code -1}). */
  record LinkOver(int index, Anchor at) implements LspMessage {}

  /** Rename the symbol at the caret (F2): asks the server whether it can, then opens the bar. */
  record Rename() implements LspMessage {}

  /** The server's answer whether the symbol at {@code at} of {@code file} can be renamed. */
  record RenamePrepared(Path file, Rope text, int at, Result<Lsp.Preparation> answer)
      implements LspMessage {}

  /** The new name, as typed in the rename bar. */
  record RenameText(String name) implements LspMessage {}

  /** Rename with the name typed. */
  record RenameConfirm() implements LspMessage {}

  /** Close the rename bar. */
  record RenameCancel() implements LspMessage {}

  /** The edit of a rename, or of a code action ({@code what} names it). */
  record Edit(String what, Result<Lsp.WorkspaceEdit> edit) implements LspMessage {}

  /**
   * Files no tab holds were changed on disk for {@code what}; those that could not be are named.
   */
  record EditWritten(String what, Result<List<String>> failed) implements LspMessage {}

  /** Show what the server offers to do at the caret (⌘.). */
  record QuickFix() implements LspMessage {}

  /** What the server offers to do in {@code file}, asked while it held {@code text}. */
  record ActionsFound(Path file, Rope text, Result<List<Lsp.Action>> actions)
      implements LspMessage {}

  /** Choose the action {@code delta} rows on. */
  record ActionMove(int delta) implements LspMessage {}

  /** Do the chosen action, or the one of row {@code index} when given. */
  record ActionPick(Optional<Integer> index) implements LspMessage {}

  /** The action chosen, filled in by the server. */
  record ActionResolved(Path file, Result<Lsp.Action> action) implements LspMessage {}

  /** The server ran an action's command. */
  record ActionRan(String title, Result<Boolean> ran) implements LspMessage {}

  /** Show the signature of the call the caret is in (⌘I). */
  record AskSignature() implements LspMessage {}

  /**
   * The signature of the call at {@code caret} of {@code file} while it held {@code text}; {@code
   * byHand} when asked with Show Signature, which says a failure.
   */
  record Signed(
      Path file, Rope text, int caret, boolean byHand, Result<Optional<Lsp.Signature>> sig)
      implements LspMessage {}

  /** The caret rested at {@code caret} of {@code file}: ask for the other uses of its symbol. */
  record HighlightDue(Path file, int caret) implements LspMessage {}

  /** The other uses of the symbol at {@code caret} of {@code file} while it held {@code text}. */
  record Highlighted(Path file, Rope text, int caret, Result<List<Lsp.Span>> spans)
      implements LspMessage {}

  /**
   * Open the project's language server settings ({@code .lotuspad/servers.json}), made from a
   * template when there is none.
   */
  record EditServerSettings() implements LspMessage {}

  /** The project's server settings file is there to open, or could not be made. */
  record ServerSettingsReady(Result<Path> file) implements LspMessage {}

  /** Format the selected lines of the shown file with its server. */
  record FormatSelection() implements LspMessage {}

  /** Format the shown file with its server (⇧⌘I). */
  record Format() implements LspMessage {}

  /** The edits that format {@code file}, asked while it held {@code before}. */
  record Formatted(Path file, Rope before, Result<List<Lsp.Edit>> edits) implements LspMessage {}

  /** Open the symbol picker: the shown file's symbols (⇧⌘O), or the project's (⌘T). */
  record Symbols(boolean project) implements LspMessage {}

  /** What was typed in the symbol picker. */
  record SymbolTyped(String query) implements LspMessage {}

  /** Typing rested in the project's picker: ask for query {@code generation}. */
  record SymbolsDue(long generation) implements LspMessage {}

  /** The symbols the servers found for query {@code generation}. */
  record SymbolsFound(long generation, Result<List<Lsp.Symbol>> found) implements LspMessage {}

  /** Choose the row {@code delta} rows on in the symbol picker. */
  record SymbolMove(int delta) implements LspMessage {}

  /** Go to the chosen symbol, or the one of row {@code index} when given. */
  record SymbolPick(Optional<Integer> index) implements LspMessage {}

  /** Close the symbol picker. */
  record SymbolsClose() implements LspMessage {}

  /** {@code file}'s text rested on {@code text}: ask for its outline, if nothing changed since. */
  record OutlineDue(Path file, Rope text) implements LspMessage {}

  /** The server's outline of {@code file} as its text was {@code text}. */
  record OutlineListed(Path file, Rope text, Result<List<Lsp.Symbol>> symbols)
      implements LspMessage {}
}
