package lotus.studio.ui.menus;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Platform;
import lotus.kit.MenuEntry;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.settings.SettingsMessage;
import net.jqwik.api.Example;

/**
 * A setting's dropdown on the Settings page: one row per choice, in its order, the one in use
 * checked, each setting it when picked; a key that names no choice shows nothing.
 */
class SettingChoiceMenuTest {

  private final Studio start = Studio.initial(Settings.DEFAULT, false, Platform.MAC);

  private static List<MenuEntry.Item<Message>> items(Studio s, String key) {
    return MenuView.entries(s, new ContextMenu.SettingChoice(key)).stream()
        .<MenuEntry.Item<Message>>mapMulti((e, out) -> {
          if (e instanceof MenuEntry.Item<Message> i) {
            out.accept(i);
          }
        })
        .toList();
  }

  @Example
  void everyChoiceIsARowAndTheOneInUseIsChecked() {
    var provider = SettingsCatalog.find("ai.provider").orElseThrow();
    var options = ((Setting.Choice) provider.control()).options();
    var rows = items(start, "ai.provider");
    assertThat(rows)
        .extracting(MenuEntry.Item::label)
        .containsExactlyElementsOf(options.stream().map(Setting.Option::label).toList());
    var now = provider.value(start.inUse());
    assertThat(rows)
        .filteredOn(MenuEntry.Item::checked)
        .singleElement()
        .extracting(MenuEntry.Item::message)
        .isEqualTo(new MenuMessage.Pick(new SettingsMessage.Set("ai.provider", now)));
    assertThat(rows)
        .extracting(MenuEntry.Item::message)
        .containsExactlyElementsOf(
            options.stream()
                .map(o ->
                    (Message)
                        new MenuMessage.Pick(new SettingsMessage.Set("ai.provider", o.value())))
                .toList());
  }

  @Example
  void aKeyThatNamesNoChoiceShowsNothing() {
    assertThat(items(start, "no.such.setting")).isEmpty();
    var toggle =
        SettingsCatalog.ALL.stream()
            .filter(x -> x.control() instanceof Setting.Toggle)
            .findFirst()
            .orElseThrow();
    assertThat(items(start, toggle.key())).isEmpty();
  }
}
