package lotus.studio.application.theme;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Look;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.settings.SaveSettings;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.theme.Shelf;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Select Color Theme's handler: opening asks for the themes folder; moving and typing wear a theme
 * without saving; keeping saves; closing puts back what was worn.
 */
class ThemeHandlerTest {

  private final ThemeHandler handler = new ThemeHandler();

  private static final ThemeChoice DARK = new ThemeChoice.Bundled(Look.modern(true).id());

  private static final ThemeChoice.Imported FILE =
      new ThemeChoice.Imported(Path.of("/themes/night.json"));

  private static final Look NIGHT = Look.lotus(true);

  private Next<Studio, Message> send(Studio s, ThemeMessage msg) {
    return handler.update(s, msg);
  }

  private Studio after(Studio s, ThemeMessage... msgs) {
    for (var m : msgs) {
      s = send(s, m).state();
    }
    return s;
  }

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static Studio start(ThemeChoice theme) {
    return Studio.initial(Settings.DEFAULT.theme(theme), false, Platform.MAC);
  }

  @Example
  void openingChoosesTheThemeWornAndAsksForTheFolder() {
    var opened = send(start(DARK), new ThemeMessage.Show());
    var p = opened.state().picker().orElseThrow();
    assertThat(p.rows().get(p.selected()).choice()).isEqualTo(DARK);
    assertThat(asked(opened)).containsExactly(new ListThemes());
    assertThat(asked(send(opened.state(), new ThemeMessage.Show()))).isEmpty();
  }

  @Example
  void movingWearsTheRowWithoutSaving() {
    var opened = after(start(ThemeChoice.AUTO), new ThemeMessage.Show());
    var moved = send(opened, new ThemeMessage.Move(1));
    assertThat(moved.state().settings().theme()).isNotEqualTo(ThemeChoice.AUTO);
    assertThat(asked(moved)).isEmpty();
  }

  @Example
  void enterKeepsAndSavesTheChosenRow() {
    var s = after(start(ThemeChoice.AUTO), new ThemeMessage.Show(), new ThemeMessage.Move(1));
    var chosen = s.settings().theme();
    var kept = send(s, new ThemeMessage.Confirm());
    assertThat(kept.state().picker()).isEmpty();
    assertThat(kept.state().settings().theme()).isEqualTo(chosen);
    assertThat(asked(kept)).containsExactly(new SaveSettings(kept.state().settings()));
  }

  @Example
  void aListedFileIsOfferedAndKeepingItNeedsNoRead() {
    var shelf = new Shelf(List.of(new Shelf.Offer(FILE, NIGHT)));
    var s =
        after(
            start(ThemeChoice.AUTO),
            new ThemeMessage.Show(),
            new ThemeMessage.Listed(Result.ok(shelf)));
    var kept = send(s, new ThemeMessage.Pick(FILE));
    assertThat(kept.state().look()).isEqualTo(NIGHT);
    assertThat(asked(kept)).containsExactly(new SaveSettings(kept.state().settings()));
  }

  @Example
  void keepingAFileWhoseLookIsNotKnownReadsIt() {
    var s = after(start(FILE), new ThemeMessage.Show(), new ThemeMessage.Move(1));
    var back = after(s, new ThemeMessage.Move(-1));
    var kept = send(back, new ThemeMessage.Confirm());
    assertThat(asked(kept))
        .containsExactly(new SaveSettings(kept.state().settings()), new ReadTheme(FILE.file()));
    var read = send(kept.state(), new ThemeMessage.Read(FILE, Result.ok(NIGHT))).state();
    assertThat(read.look()).isEqualTo(NIGHT);
  }

  @Provide
  Arbitrary<List<ThemeMessage>> browsing() {
    Arbitrary<ThemeMessage> one =
        Arbitraries.oneOf(
            Arbitraries.integers().between(-4, 4).map(ThemeMessage.Move::new),
            Arbitraries.of("", "dark", "light", "zz", "mo", "lotus").map(ThemeMessage.Typed::new),
            Arbitraries.just(
                new ThemeMessage.Listed(
                    Result.ok(new Shelf(List.of(new Shelf.Offer(FILE, NIGHT)))))));
    return one.list().ofMaxSize(8);
  }

  @Provide
  Arbitrary<ThemeChoice> worn() {
    return Arbitraries.of(ThemeChoice.AUTO, DARK, FILE);
  }

  /**
   * Law: opening, browsing and closing leaves the settings and the imported look as they were, and
   * nothing is saved on the way.
   */
  @Property
  void closingPutsBackWhatWasWorn(
      @ForAll("worn") ThemeChoice worn, @ForAll("browsing") List<ThemeMessage> browse) {
    var s = start(worn).imported(worn == FILE ? Optional.of(NIGHT) : Optional.empty());
    var opened = send(s, new ThemeMessage.Show()).state();
    for (var m : browse) {
      var next = send(opened, m);
      assertThat(asked(next)).isEmpty();
      opened = next.state();
    }
    var closed = send(opened, new ThemeMessage.Close()).state();
    assertThat(closed.settings()).isEqualTo(s.settings());
    assertThat(closed.imported()).isEqualTo(s.imported());
    assertThat(closed.picker()).isEmpty();
  }

  /** Law: after Enter, the settings' theme is the chosen row's. */
  @Property
  void afterEnterTheSettingsNameTheChosenRow(
      @ForAll("worn") ThemeChoice worn, @ForAll("browsing") List<ThemeMessage> browse) {
    var s = send(start(worn), new ThemeMessage.Show()).state();
    for (var m : browse) {
      s = send(s, m).state();
    }
    var p = s.picker().orElseThrow();
    var rows = p.rows();
    var kept = send(s, new ThemeMessage.Confirm()).state();
    if (!rows.isEmpty()) {
      assertThat(kept.settings().theme()).isEqualTo(rows.get(p.selected()).choice());
    }
    assertThat(kept.picker()).isEmpty();
  }

  /** Law: the settings read back what they print. */
  @Property
  void settingsReadBackWhatTheyPrint(@ForAll("worn") ThemeChoice theme) throws Exception {
    var s = Settings.DEFAULT.theme(theme);
    var p = new Properties();
    p.load(new StringReader(s.print()));
    assertThat(Settings.parse(p)).isEqualTo(s);
    assertThat(ThemeChoice.parse(theme.print())).isEqualTo(theme);
  }
}
