package lotus.studio.domain.pickers;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.api.Anchor;
import lotus.api.Result;
import lotus.git.Git;
import lotus.studio.domain.Message;

/** What happens in the title bar's pickers. Value types. */
public sealed interface PickerMessage extends Message {

  /** Open the project picker under the button at {@code at}. */
  record ShowProjects(Anchor at) implements PickerMessage {}

  /** Open the worktree picker for the open checkout; git is asked for its worktrees. */
  record ShowWorktrees(Anchor at) implements PickerMessage {}

  /** The worktrees read for the folder that asked for them. */
  record WorktreesRead(Path folder, Result<List<Git.Worktree>> worktrees)
      implements PickerMessage {}

  /** Open the branch picker under the button at {@code at}; git is asked for the branches. */
  record ShowBranches(Anchor at) implements PickerMessage {}

  /** Git's answer for the branch picker. */
  record BranchesRead(Result<Listing> listing) implements PickerMessage {}

  /** The field's text changed. */
  record Typed(String text) implements PickerMessage {}

  /** Name a new branch in the field (Create Branch…). */
  record Naming() implements PickerMessage {}

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements PickerMessage {}

  /** Choose {@code item} (a click). */
  record Choose(PickerItem item) implements PickerMessage {}

  /** Choose the chosen row (Enter). */
  record Confirm() implements PickerMessage {}

  /** Close (Escape, a click outside). */
  record Close() implements PickerMessage {}

  /**
   * The worktrees of the repository {@code folder}, just opened, is in, or git's complaint outside
   * one: they tell which project on the list the folder belongs to.
   */
  record Joined(Path folder, Result<List<Git.Worktree>> worktrees) implements PickerMessage {
    public Joined {
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(worktrees, "worktrees");
    }
  }

  /** The projects were written for the next launch, or could not be. */
  record Kept(Result<Boolean> result) implements PickerMessage {}
}
