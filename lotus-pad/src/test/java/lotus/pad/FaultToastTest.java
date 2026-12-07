package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import net.jqwik.api.Example;

/**
 * A fault Lotuspad survives is an error toast with "Copy details", once, and Lotuspad keeps
 * working.
 */
class FaultToastTest {

  @Example
  void aFailingUpdateIsOneErrorToastAndTheNextMessageWorks() {
    var base =
        Lotuspad.program(
            Path.of(System.getProperty("java.io.tmpdir")),
            Theme.light(),
            Optional.empty(),
            Pad.Env.quitting(() -> {}),
            PadView.Chrome.PLAIN,
            Prefs.DEFAULT);
    var failing =
        new Program<Model, Msg>(
            base.init(),
            base.initCmd(),
            base.view(),
            (m, msg) -> {
              if (msg instanceof Pad.ToggleSidebar) {
                throw new IllegalStateException("boom in the sidebar");
              }
              return base.update().apply(m, msg);
            },
            base.faults());
    var app =
        Headless.start(failing, Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
            .lenient()
            .settle();
    boolean sidebar = app.state().sidebar();
    for (int i = 0; i < 5; i++) {
      app.send(new Pad.ToggleSidebar()).settle();
    }
    assertThat(app.faults()).hasSize(5);
    assertThat(app.state().sidebar()).as("the state before the failure").isEqualTo(sidebar);
    var toasts = app.state().toasts().shown();
    assertThat(toasts)
        .singleElement()
        .satisfies(t -> {
          assertThat(t.title()).isEqualTo("Something went wrong");
          assertThat(t.message())
              .contains(
                  "update failed (Pad.ToggleSidebar): IllegalStateException: boom in the sidebar");
          assertThat(t.action()).get().extracting(Toasts.Action::label).isEqualTo("Copy details");
        });
    assertThat(app.dump()).contains("Copy details");
    app.send(new Diagnostics.OpenLog()).settle();
    assertThat(app.faults()).hasSize(5);
  }
}
