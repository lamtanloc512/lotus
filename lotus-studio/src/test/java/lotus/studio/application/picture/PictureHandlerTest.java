package lotus.studio.application.picture;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.api.Cmd;
import lotus.api.Image;
import lotus.api.Platform;
import lotus.studio.Pngs;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.picture.PictureMessage;
import lotus.studio.domain.picture.PictureRules;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/** A picture's tab zooms by steps, by a gesture, and back to fitted, asking for nothing. */
class PictureHandlerTest {

  private final PictureHandler handler = new PictureHandler();

  private static final Path FILE = Path.of("/p/a.png");

  private static Studio open() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var image = Image.of(Pngs.png(8, 6)).orElseThrow();
    return s.editors(EditorRules.opened(s.editors(), FILE, new Contents.Picture(image, 10)));
  }

  private static float scale(Studio s) {
    return ((Tab.Picture) s.editors().tab(FILE).orElseThrow()).scale();
  }

  @Example
  void zoomingStepsFromFittedToItsOwnSizeAndBack() {
    var in = handler.update(open(), new PictureMessage.Zoom(FILE, 1));
    assertThat(in.cmd()).isInstanceOf(Cmd.None.class);
    assertThat(scale(in.state())).isEqualTo(1);
    var more = handler.update(in.state(), new PictureMessage.Zoom(FILE, 1)).state();
    assertThat(scale(more)).isEqualTo(1.1f);
    var fit = handler.update(more, new PictureMessage.Scale(FILE, PictureRules.FIT)).state();
    assertThat(scale(fit)).isEqualTo(PictureRules.FIT);
  }

  @Example
  void aGestureFromFittedStartsAtTheFittedScale() {
    var pinched = handler.update(open(), new PictureMessage.Magnify(FILE, 2, 0.5f)).state();
    assertThat(scale(pinched)).isEqualTo(1);
    var back = handler.update(pinched, new PictureMessage.Magnify(FILE, 0.4f, 0.5f)).state();
    assertThat(scale(back)).isEqualTo(PictureRules.FIT);
  }
}
