package lotus.studio.domain.git;

import java.util.List;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Result;
import lotus.git.Git;
import lotus.git.Patch;
import lotus.studio.domain.Message;

/** What happens on the sidebar's Git page and in its diff dialog. Value types. */
public sealed interface GitPageMessage extends Message {

  /** Show the Git page ({@code true}) or give the sidebar back to the folder panel. */
  record Show(boolean git) implements GitPageMessage {}

  /** The commit message was edited. */
  record Typed(String text) implements GitPageMessage {}

  /** Turn amending the last commit on or off. */
  record Amend() implements GitPageMessage {}

  /** Stage these files, relative to the repository's top folder. */
  record Stage(List<String> paths) implements GitPageMessage {
    public Stage {
      paths = List.copyOf(paths);
    }
  }

  /** Unstage these files. */
  record Unstage(List<String> paths) implements GitPageMessage {
    public Unstage {
      paths = List.copyOf(paths);
    }
  }

  /** Ask before discarding the changes of {@code paths} that are not staged. */
  record DiscardAsk(List<String> paths) implements GitPageMessage {
    public DiscardAsk {
      paths = List.copyOf(paths);
    }
  }

  /**
   * Discard the changes of {@code paths} that are not staged, as {@link GitRules#discarding} says:
   * the alert was confirmed.
   */
  record Discard(List<String> paths) implements GitPageMessage {
    public Discard {
      paths = List.copyOf(paths);
    }
  }

  /** Commit what is staged (⌘Enter in the message). */
  record Commit() implements GitPageMessage {}

  /** The commit of {@code message} ended: its object id, or git's complaint. */
  record Committed(String message, Result<String> result) implements GitPageMessage {}

  /**
   * A change to the repository ended; {@code what} names it for a failure, and {@code reopen} is
   * the diff to read again when it was made from one.
   */
  record Wrote(String what, Result<Boolean> result, Optional<DiffView> reopen)
      implements GitPageMessage {}

  /** Open the branch menu at {@code at}: the branches are read first. */
  record ShowBranches(Anchor at) implements GitPageMessage {}

  /** The branches were read for the menu at {@code at}. */
  record BranchesRead(Anchor at, Result<List<Git.Branch>> result) implements GitPageMessage {}

  /** Open the menu of how the changes are shown, at {@code at}. */
  record ShowOptions(Anchor at) implements GitPageMessage {}

  /** Open {@code menu}, a right click's menu on a row of the page. */
  record ShowMenu(GitPage.Menu menu) implements GitPageMessage {}

  /** A row of the menu open over the page was picked: the menu closes and {@code then} is sent. */
  record Pick(Message then) implements GitPageMessage {}

  /** Close the menu open over the page. */
  record CloseMenu() implements GitPageMessage {}

  /** Check out {@code branch}, first making it at HEAD with {@code create}. */
  record SwitchTo(String branch, boolean create) implements GitPageMessage {}

  /**
   * Check out {@code branch}, asking first when the working tree has changes to tracked files
   * ({@link GitRules#dirty}): git carries them over to the branch, or refuses when they would be
   * overwritten.
   */
  record Ask(String branch) implements GitPageMessage {}

  /** Open the field for a new branch's name. */
  record NewBranch() implements GitPageMessage {}

  /** The new branch's name was edited. */
  record BranchName(String name) implements GitPageMessage {}

  /** Make the branch named in the field and check it out. */
  record CreateBranch() implements GitPageMessage {}

  /** Close the new branch's field. */
  record CancelBranch() implements GitPageMessage {}

  /** Open {@code path}'s diff on one side of the index. */
  record OpenDiff(String path, boolean staged) implements GitPageMessage {}

  /** The diff of {@code path} on {@code side} was read. */
  record DiffRead(String path, DiffView.Side side, Result<Patch> result)
      implements GitPageMessage {}

  /** Stage hunk {@code index} of the open diff, or unstage it when the diff is of the index. */
  record Hunk(int index) implements GitPageMessage {}

  /** Open {@code path}, relative to the repository's top folder, in the editor. */
  record OpenFile(String path) implements GitPageMessage {}

  /** Ask before taking hunk {@code index} of the diff dialog's file out of the file on disk. */
  record DiscardHunkAsk(int index) implements GitPageMessage {}

  /** Take hunk {@code index} of the diff dialog's file out of the file on disk: the answer. */
  record DiscardHunk(int index) implements GitPageMessage {}

  /** List the changes as {@code listing} says. */
  record SetListing(GitPage.Listing listing) implements GitPageMessage {}

  /** Group the changes as {@code grouping} says. */
  record SetGrouping(GitPage.Grouping grouping) implements GitPageMessage {}

  /** Open or close a folder of the tree, by {@link GitRules#foldKey}. */
  record Fold(String key) implements GitPageMessage {}

  /** Show a tab of the page; History reads the commits again. */
  record ShowTab(GitPage.Tab tab) implements GitPageMessage {}

  /** The commits of HEAD were read. */
  record LogRead(Result<List<Git.Commit>> result) implements GitPageMessage {}

  /** Show the files of commit {@code oid}, or hide them when they are shown. */
  record Expand(String oid) implements GitPageMessage {}

  /** The files of commit {@code oid} were read. */
  record TouchedRead(String oid, Result<List<Git.Touched>> result) implements GitPageMessage {}

  /** Talk to the remote as {@code sync} says. */
  record SyncNow(GitPage.Sync sync) implements GitPageMessage {}

  /** It ended; {@code detail} says what it did. */
  record Synced(GitPage.Sync sync, String detail, Result<Boolean> result)
      implements GitPageMessage {}
}
