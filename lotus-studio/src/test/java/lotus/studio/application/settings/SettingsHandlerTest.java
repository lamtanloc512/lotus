package lotus.studio.application.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.extensions.ListExtensions;
import lotus.studio.application.extensions.SearchGallery;
import lotus.studio.application.extensions.UninstallExtension;
import lotus.studio.application.theme.ListThemes;
import lotus.studio.application.theme.ReadTheme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.settings.SettingsJson;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.theme.ThemeChoice;
import net.jqwik.api.Example;

/**
 * The Settings page's handler: it opens, picks, searches and closes; a setting set applies at once
 * and is written; the folder panel's options follow the settings both ways.
 */
class SettingsHandlerTest {

  private final SettingsHandler handler = new SettingsHandler();
  private final PanelFollowsSettings panel = new PanelFollowsSettings();
  private final Studio start = Studio.initial(Settings.DEFAULT, false, Platform.MAC);

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  @Example
  void thePageOpensPicksSearchesAndCloses() {
    var open = handler.update(start, new SettingsMessage.Show()).state();
    assertThat(open.settingsPage()).contains(SettingsPage.OPENED);
    var editor = handler.update(open, new SettingsMessage.Pick(Setting.Section.EDITOR)).state();
    assertThat(editor.settingsPage().orElseThrow().section()).isEqualTo(Setting.Section.EDITOR);
    var searched = handler.update(editor, new SettingsMessage.Search("trim")).state();
    assertThat(searched.settingsPage().orElseThrow().searching()).isTrue();
    assertThat(handler.update(searched, new SettingsMessage.Close()).state().settingsPage())
        .isEmpty();
    assertThat(handler.update(start, new SettingsMessage.Pick(Setting.Section.EDITOR)).state())
        .isEqualTo(start);
  }

  @Example
  void aSettingSetAppliesAndIsWrittenAndAValueNotAllowedChangesNothing() {
    var set =
        handler.update(
            start, new SettingsMessage.Set("remove_trailing_whitespace_on_save", "true"));
    assertThat(set.state().settings().saving().trim()).isTrue();
    assertThat(asked(set)).containsExactly(new SaveSettings(set.state().settings()));
    var bad = handler.update(start, new SettingsMessage.Set("autosave", "sometimes"));
    assertThat(bad.state()).isEqualTo(start);
    assertThat(asked(bad)).isEmpty();
  }

  @Example
  void showAtOpensThePageAtASectionOrMovesTheOpenPageThere() {
    var keymap = handler.update(start, new SettingsMessage.ShowAt(Setting.Section.KEYMAP)).state();
    assertThat(keymap.settingsPage()).contains(new SettingsPage(Setting.Section.KEYMAP, ""));
    var searched = handler.update(keymap, new SettingsMessage.Search("trim")).state();
    var looks =
        handler.update(searched, new SettingsMessage.ShowAt(Setting.Section.APPEARANCE)).state();
    assertThat(looks.settingsPage()).contains(new SettingsPage(Setting.Section.APPEARANCE, ""));
  }

  @Example
  void theSettingsFilesOpenInAnEditorAndAProjectsAsksForAFolderWithNoneOpen() {
    var open = handler.update(start, new SettingsMessage.Show()).state();
    var user = handler.update(open, new SettingsMessage.EditUser());
    assertThat(asked(user))
        .containsExactly(new OpenSettingsFile(SettingsJson.print(start.settings())));
    assertThat(asked(handler.update(open, new SettingsMessage.ShowDefaults())))
        .containsExactly(new WriteDefaults(SettingsJson.defaults()));
    var file = Path.of("/home/me/.lotus-studio/settings.json");
    var ready = handler.update(open, new SettingsMessage.Ready(Result.ok(file)));
    assertThat(ready.state().settingsPage()).isEmpty();
    assertThat(sent(ready)).containsExactly(new EditorMessage.Open(file));
    var project = handler.update(open, new SettingsMessage.EditProject());
    assertThat(project.state().notice()).startsWith("Open a folder first");
    assertThat(asked(project)).isEmpty();
  }

  @Example
  void resetAsksFirstThenPutsEverySettingBackButTheLookAndFolder() {
    var changed =
        start.settings(
            SettingsCatalog.set(
                start.settings().folder(Optional.of(Path.of("/p"))), "confirm_quit", "true"));
    var open = handler.update(changed, new SettingsMessage.Show()).state();
    var asking = handler.update(open, new SettingsMessage.AskReset()).state();
    assertThat(asking.settingsPage().orElseThrow().resetting()).isTrue();
    var kept = handler.update(asking, new SettingsMessage.Reset(false));
    assertThat(kept.state().settings()).isEqualTo(changed.settings());
    assertThat(kept.state().settingsPage().orElseThrow().resetting()).isFalse();
    var reset = handler.update(asking, new SettingsMessage.Reset(true));
    assertThat(reset.state().settings())
        .isEqualTo(Settings.DEFAULT.folder(Optional.of(Path.of("/p"))));
    assertThat(asked(reset)).containsExactly(new SaveSettings(reset.state().settings()));
  }

  @Example
  void theFileEditedSetsEverySettingAndNamesItsProblems() {
    var on = start.settings(SettingsCatalog.set(start.settings(), "autosave", "after_delay"));
    var edited = handler.update(on, new SettingsMessage.Edited("{\"confirm_quit\": true}"));
    assertThat(edited.state().settings().closing().confirmQuit()).isTrue();
    assertThat(edited.state().settings().saving().autosave()).isFalse();
    assertThat(edited.state().notice()).isEqualTo("Your settings.json is in use");
    var bad = handler.update(start, new SettingsMessage.Edited("{\"nope\": 1}"));
    assertThat(bad.state().settings()).isEqualTo(start.settings());
    assertThat(bad.state().notice()).contains("Unknown setting nope.");
    assertThat(asked(bad)).isEmpty();
  }

  @Example
  void thePanelsOptionsFollowTheSettingsBothWays() {
    var off =
        handler.update(start, new SettingsMessage.Set("project_panel.compact_packages", "false"));
    var shown = panel.react(start, new SettingsMessage.Set("", ""), off).state();
    assertThat(shown.folder().panel().compact()).isFalse();

    var picked = start.folder(start.folder().panel(start.folder().panel().nodeModules(true)));
    var msg = new PanelMessage.SetNodeModules(true);
    var next = panel.react(start, msg, Next.of(picked));
    assertThat(sent(next))
        .containsExactly(new SettingsMessage.Set("project_panel.show_node_modules", "true"));
    var same = Next.<Studio, Message>of(start);
    assertThat(panel.react(start, new SettingsMessage.Close(), same)).isSameAs(same);
  }

  @Example
  void openingThePageListsTheFontsThemesAndExtensions() {
    var open = handler.update(start, new SettingsMessage.Show());
    assertThat(asked(open))
        .containsExactlyInAnyOrder(new ListFonts(), new ListThemes(), new ListExtensions());
    var listed =
        handler.update(open.state(), new SettingsMessage.FontsListed(List.of("Inter"))).state();
    assertThat(listed.settingsPage().orElseThrow().fonts()).containsExactly("Inter");
    assertThat(asked(handler.update(listed, new SettingsMessage.Show()))).isEmpty();
  }

  @Example
  void aFieldTypedIsSetOnReturnAndADraftDroppedWhenSetAnotherWay() {
    var open = handler.update(start, new SettingsMessage.Show()).state();
    var typed = handler.update(open, new SettingsMessage.Typed("tab_size", "2")).state();
    assertThat(typed.settingsPage().orElseThrow().drafts()).containsEntry("tab_size", "2");
    assertThat(typed.settings().options().integer("tab_size")).isEqualTo(4);
    var set = handler.update(typed, new SettingsMessage.Commit("tab_size"));
    assertThat(set.state().settings().options().integer("tab_size")).isEqualTo(2);
    assertThat(set.state().settingsPage().orElseThrow().drafts()).isEmpty();
    assertThat(asked(set)).containsExactly(new SaveSettings(set.state().settings()));
    var again = handler.update(typed, new SettingsMessage.Set("tab_size", "3")).state();
    assertThat(again.settingsPage().orElseThrow().drafts()).isEmpty();
    assertThat(handler.update(open, new SettingsMessage.Commit("tab_size")).state())
        .isEqualTo(open);
  }

  @Example
  void aThemePressedIsWornAndKept() {
    var open = handler.update(start, new SettingsMessage.Show()).state();
    var worn =
        handler.update(open, new SettingsMessage.SetTheme(new ThemeChoice.Bundled("dark-modern")));
    assertThat(worn.state().settings().theme()).isEqualTo(new ThemeChoice.Bundled("dark-modern"));
    assertThat(worn.state().look().theme().darkMode()).isTrue();
    assertThat(asked(worn)).containsExactly(new SaveSettings(worn.state().settings()));
    var file = Path.of("/themes/x.json");
    var imported =
        handler.update(open, new SettingsMessage.SetTheme(new ThemeChoice.Imported(file)));
    assertThat(asked(imported)).contains(new ReadTheme(file));
  }

  @Example
  void removingAnExtensionAsksFirst() {
    var open = handler.update(start, new SettingsMessage.Show()).state();
    var asking = handler.update(open, new SettingsMessage.AskRemove("a.b")).state();
    assertThat(asking.settingsPage().orElseThrow().removing()).contains("a.b");
    var no = handler.update(asking, new SettingsMessage.Remove(false));
    assertThat(no.state().settingsPage().orElseThrow().removing()).isEmpty();
    assertThat(asked(no)).isEmpty();
    var yes = handler.update(asking, new SettingsMessage.Remove(true));
    assertThat(asked(yes)).containsExactly(new UninstallExtension("a.b"));
  }

  @Example
  void anAnswerToAnOlderRegistrySearchIsDropped() {
    var open = handler.update(start, new SettingsMessage.Show()).state();
    var browsing = handler.update(open, new SettingsMessage.BrowseGallery());
    var page = browsing.state().settingsPage().orElseThrow();
    assertThat(page.browse().shown()).isTrue();
    assertThat(asked(browsing)).containsExactly(new SearchGallery(""));
    var typed = handler.update(browsing.state(), new SettingsMessage.BrowseTyped("dra")).state();
    var old =
        handler.update(
            typed, new SettingsMessage.BrowseFound(page.browse().attempt(), Result.ok(List.of())));
    assertThat(old.state()).isEqualTo(typed);
  }
}
