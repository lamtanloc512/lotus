package lotus.studio.application.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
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
}
