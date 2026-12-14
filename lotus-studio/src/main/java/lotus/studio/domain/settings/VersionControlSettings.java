package lotus.studio.domain.settings;

import static lotus.studio.domain.settings.SettingsCatalog.choice;
import static lotus.studio.domain.settings.SettingsCatalog.number;
import static lotus.studio.domain.settings.SettingsCatalog.toggle;

import java.util.List;

/**
 * The settings of the Version Control page kept in {@link Options}, as {@link SettingsCatalog}
 * lists them. Pure data.
 */
final class VersionControlSettings {

  private VersionControlSettings() {}

  static final String DISABLE_GIT = "git.disable_git";
  static final String GIT_STATUS = "git.enable_status";
  static final String GIT_GUTTER = "git.git_gutter";
  static final String STAGE_RESTORE = "git.show_stage_restore_buttons";
  static final String BLAME_SUMMARY = "git.inline_blame.show_commit_summary";
  static final String BLAME_DATE = "git.inline_blame.date_style";
  static final String BLAME_DELAY = "git.inline_blame.delay_ms";
  static final String BLAME_PADDING = "git.inline_blame.padding";
  static final String BLAME_COLUMN = "git.inline_blame.min_column";
  static final String AUTO_FETCH = "git.auto_fetch.enabled";
  static final String FETCH_EVERY = "git.auto_fetch.interval_secs";

  /** How diffs show: {@code unified}, one column, or {@code split}, old and new side by side. */
  static final String DIFF_VIEW = "git.diff_view";

  static List<Setting> all() {
    var v = Setting.Section.GIT;
    return List.of(
        choice(
            DIFF_VIEW,
            v,
            "Diffs",
            "Diff view",
            "How the diff dialog and the review show a file's changes.",
            "unified",
            "unified",
            "Unified (one column)",
            "split",
            "Split (old and new side by side)"),
        toggle(
            BLAME_SUMMARY,
            v,
            "Inline blame",
            "Commit message",
            "The blame ends with the subject of the" + " commit.",
            true),
        choice(
            BLAME_DATE,
            v,
            "Inline blame",
            "Date",
            "When the line was last changed.",
            "absolute",
            "absolute",
            "Date (2026-11-30)",
            "relative",
            "Time ago (3 days ago)"),
        number(
            BLAME_DELAY,
            v,
            "Inline blame",
            "Delay",
            "Milliseconds the caret rests on a line before its" + " blame shows.",
            0,
            0,
            5_000,
            100),
        number(
            BLAME_PADDING,
            v,
            "Inline blame",
            "Space before",
            "Columns between the line's text and its" + " blame.",
            6,
            1,
            40,
            1),
        number(
            BLAME_COLUMN,
            v,
            "Inline blame",
            "Least column",
            "The blame starts at this column at the" + " earliest, so short lines line theirs up.",
            0,
            0,
            240,
            10),
        toggle(
            DISABLE_GIT,
            v,
            "Git",
            "Turn git off",
            "No diff bars, tints, blame or changes on the Git" + " page, even in a repository.",
            false),
        toggle(
            GIT_STATUS,
            v,
            "Git",
            "Tint changed files",
            "Names in the folder panel take the colour of"
                + " their state in git: added, changed, deleted, ignored.",
            true),
        choice(
            GIT_GUTTER,
            v,
            "Git",
            "Diff bars",
            "Bars in the editor's gutter where lines differ from"
                + " HEAD; a press shows the change.",
            "tracked_files",
            "tracked_files",
            "Show",
            "hide",
            "Hide"),
        toggle(
            STAGE_RESTORE,
            v,
            "Git",
            "Stage and Restore buttons",
            "An open change in the editor has" + " buttons to stage it or put HEAD's lines back.",
            true),
        toggle(
            AUTO_FETCH,
            v,
            "Fetch",
            "Fetch by itself",
            "Ask the remotes what they have every so often,"
                + " so the Git page knows what to pull.",
            false),
        number(FETCH_EVERY, v, "Fetch", "Every", "Seconds between fetches.", 60, 15, 3_600, 15));
  }
}
