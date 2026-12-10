package lotus.studio.infrastructure.markdown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import lotus.api.Platform;
import org.junit.jupiter.api.Test;

/** Only a web page's address reaches the system's opener, as one argument. */
class BrowserTest {

  @Test
  void onlyWebAddressesWithAHostAreOpened() throws IOException {
    assertThat(Browser.web(" https://example.org/a?b=1 ").getHost()).isEqualTo("example.org");
    for (var bad :
        new String[] {"file:///etc/passwd", "javascript:alert(1)", "https:/x", "notes.md"}) {
      assertThatThrownBy(() -> Browser.web(bad)).isInstanceOf(IOException.class);
    }
  }

  @Test
  void theAddressIsOneArgument() {
    var uri = URI.create("https://example.org/a?b=1&c=2");
    assertThat(Browser.command(Platform.MAC, uri)).containsExactly("open", uri.toString());
    assertThat(Browser.command(Platform.LINUX, uri)).containsExactly("xdg-open", uri.toString());
    assertThat(Browser.command(Platform.WINDOWS, uri)).last().isEqualTo(uri.toString());
  }
}
