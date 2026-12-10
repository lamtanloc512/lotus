package lotus.studio.application.extensions;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.extensions.ExtensionIndex;
import lotus.studio.domain.extensions.ExtensionManifest;
import lotus.studio.domain.extensions.ExtensionsMessage;
import lotus.studio.domain.extensions.Installed;
import lotus.studio.domain.extensions.Listing;
import lotus.studio.domain.extensions.Semver;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.theme.ThemeMessage;
import net.jqwik.api.Example;

/**
 * The extensions handler: browsing searches and lists, typing searches again, Enter installs the
 * chosen listing once, an install with a theme opens Select Color Theme, and removing lists again.
 */
class ExtensionsHandlerTest {

  private final ExtensionsHandler handler = new ExtensionsHandler();

  private static final Listing OWL =
      new Listing("sdras", "night-owl", "Night Owl", "", new Semver(2, 0, 1, ""), 5_000_000);

  private static Studio initial() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private static Installed owl(int themes) {
    var version = new Semver(2, 0, 1, "");
    var id = "sdras.night-owl";
    return new Installed(
        new ExtensionIndex.Entry(
            id, version, ExtensionIndex.folderOf(id, version), true, ExtensionIndex.Source.FILE),
        ExtensionManifest.vscode(
                "{\"publisher\":\"sdras\",\"name\":\"night-owl\",\"displayName\":\"Night Owl\","
                    + "\"version\":\"2.0.1\",\"contributes\":{\"themes\":["
                    + (themes == 0
                        ? ""
                        : "{\"label\":\"Night Owl\",\"uiTheme\":\"vs-dark\","
                            + "\"path\":\"themes/owl.json\"}")
                    + "]}}")
            .fold(
                m -> m,
                e -> {
                  throw new AssertionError(e);
                }));
  }

  private static List<Object> out(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, sink) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p) {
            if (p.work() instanceof Requests.Ask<?> a) {
              sink.accept(a.request());
            } else if (p.work() instanceof Requests.Send send) {
              sink.accept(send.message());
            }
          }
        })
        .toList();
  }

  @Example
  void browsingSearchesEverythingAndListsWhatIsInstalled() {
    var opened = handler.update(initial(), new ExtensionsMessage.Browse());
    assertThat(opened.state().extensions()).isPresent();
    assertThat(out(opened)).containsExactlyInAnyOrder(new SearchGallery(""), new ListExtensions());
    assertThat(out(handler.update(opened.state(), new ExtensionsMessage.Browse()))).isEmpty();
    var typed = handler.update(opened.state(), new ExtensionsMessage.Typed("owl"));
    assertThat(out(typed)).containsExactly(new SearchGallery("owl"));
  }

  @Example
  void enterInstallsTheChosenListingOnce() {
    var s = handler.update(initial(), new ExtensionsMessage.Browse()).state();
    s = handler.update(s, new ExtensionsMessage.Searched(1, Result.ok(List.of(OWL)))).state();
    var installing = handler.update(s, new ExtensionsMessage.Confirm());
    assertThat(out(installing)).containsExactly(new InstallListing(OWL));
    assertThat(installing.state().extensions().orElseThrow().busy()).contains(OWL.id());
    assertThat(out(handler.update(installing.state(), new ExtensionsMessage.Confirm()))).isEmpty();
  }

  @Example
  void anInstalledThemeOpensSelectColorTheme() {
    var s = handler.update(initial(), new ExtensionsMessage.Browse()).state();
    var done = handler.update(s, new ExtensionsMessage.Done(Result.ok(owl(1))));
    assertThat(done.state().extensions()).isEmpty();
    assertThat(done.state().notice()).contains("Night Owl").contains("Select Color Theme");
    assertThat(out(done)).containsExactly(new ThemeMessage.Show());
    var none = handler.update(s, new ExtensionsMessage.Done(Result.ok(owl(0))));
    assertThat(out(none)).isEmpty();
    var failed = handler.update(s, new ExtensionsMessage.Done(Result.err("zip slip")));
    assertThat(failed.state().notice()).contains("zip slip");
  }

  @Example
  void aChosenFileIsInstalledAndACancelDoesNothing() {
    var chosen = Path.of("/tmp/owl.vsix");
    var s = initial();
    assertThat(out(handler.update(s, new ExtensionsMessage.Chosen(Result.ok(Optional.of(chosen))))))
        .containsExactly(new InstallExtension(chosen));
    assertThat(out(handler.update(s, new ExtensionsMessage.Chosen(Result.ok(Optional.empty())))))
        .isEmpty();
    assertThat(out(handler.update(s, new ExtensionsMessage.InstallFile())))
        .containsExactly(new ChooseExtension(false));
  }

  @Example
  void removingTheChosenInstalledOneListsAgain() {
    var s = handler.update(initial(), new ExtensionsMessage.Manage()).state();
    s = handler.update(s, new ExtensionsMessage.Listed(Result.ok(List.of(owl(1))))).state();
    var removing = handler.update(s, new ExtensionsMessage.Pick(0));
    assertThat(out(removing)).containsExactly(new UninstallExtension("sdras.night-owl"));
    var removed =
        handler.update(
            removing.state(), new ExtensionsMessage.Removed("sdras.night-owl", Result.ok(true)));
    assertThat(out(removed)).containsExactly(new ListExtensions());
    assertThat(removed.state().extensions().orElseThrow().busy()).isEmpty();
  }
}
