package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Example;

class DesktopShellTest {

  /**
   * The clipboard's commands read UTF-8 even when the app was opened with no locale, so "và" stays
   * "và".
   */
  @Example
  void commandsAreToldTheirTextIsUtf8() {
    assertThat(DesktopShell.builder(List.of("pbcopy")).environment().get("LC_ALL"))
        .endsWith("UTF-8");
  }
}
