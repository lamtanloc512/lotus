package lotus.parity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.core.Rect;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The laws of the comparison and of the allowlist the parity test stands on. */
class ParityLawsTest {

  private static final Path OUT = Path.of("target", "parity-laws");

  @Property(tries = 30)
  void aPictureMatchesItself(@ForAll("pictures") BufferedImage image) throws IOException {
    var area = Optional.of(new Rect(0, 0, image.getWidth(), image.getHeight()));
    var v = Pixels.compare("self", image, area, image, area, 1, OUT);
    assertThat(v.outcome()).isEqualTo(Pixels.Outcome.MATCH);
  }

  @Property(tries = 30)
  void aRecolouredBlockDiffers(
      @ForAll("pictures") BufferedImage image,
      @ForAll @IntRange(min = 0, max = 0xFFFFFF) int colour)
      throws IOException {
    var changed = copy(image);
    int w = image.getWidth() / 4;
    int h = image.getHeight() / 4;
    for (int y = h; y < 2 * h; y++) {
      for (int x = w; x < 2 * w; x++) {
        int old = changed.getRGB(x, y);
        changed.setRGB(x, y, 0xFF000000 | (old ^ 0x808080 ^ (colour & 0x3F3F3F)));
      }
    }
    var area = Optional.of(new Rect(0, 0, image.getWidth(), image.getHeight()));
    var v = Pixels.compare("block", image, area, changed, area, 1, OUT);
    assertThat(v.outcome()).isEqualTo(Pixels.Outcome.DIFFERS);
  }

  @Property(tries = 30)
  void anotherSizeDiffers(@ForAll("pictures") BufferedImage image) throws IOException {
    var all = Optional.of(new Rect(0, 0, image.getWidth(), image.getHeight()));
    var less = Optional.of(new Rect(0, 0, image.getWidth() - 8, image.getHeight()));
    var v = Pixels.compare("size", image, all, image, less, 1, OUT);
    assertThat(v.outcome()).isEqualTo(Pixels.Outcome.DIFFERS);
    assertThat(v.detail()).startsWith("size ");
  }

  @Example
  void aRegionStudioLacksIsMissing() throws IOException {
    var image = flat(40, 30, 0xFFEEEEEE);
    var v =
        Pixels.compare(
            "missing", image, Optional.of(new Rect(0, 0, 40, 30)), image, Optional.empty(), 1, OUT);
    assertThat(v.outcome()).isEqualTo(Pixels.Outcome.MISSING_IN_STUDIO);
  }

  @Property
  void theListOnlyShrinks(@ForAll boolean listed, @ForAll("outcomes") Pixels.Outcome outcome) {
    var allow = Allowlist.parse(listed ? "tabs light: known\n" : "# nothing\n");
    var failure = allow.judge("tabs", "light", new Pixels.Verdict(outcome, "d"));
    boolean same = outcome == Pixels.Outcome.MATCH;
    assertThat(failure.isPresent()).isEqualTo(same == listed);
  }

  @Example
  void aListedLineNamesItsLookAndReason() {
    var allow = Allowlist.parse("# known\n\ntabs dark: no pills\nfind light: one row\n");
    assertThat(allow.reason("tabs", "dark")).contains("no pills");
    assertThat(allow.reason("tabs", "light")).isEmpty();
    assertThat(allow.reason("find", "light")).contains("one row");
  }

  @Example
  void aMalformedOrRepeatedLineIsRefused() {
    assertThatThrownBy(() -> Allowlist.parse("tabs: no look\n"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Allowlist.parse("tabs light:\n"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Allowlist.parse("tabs light: a\ntabs light: b\n"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Provide
  Arbitrary<Pixels.Outcome> outcomes() {
    return Arbitraries.of(Pixels.Outcome.class);
  }

  /** Pictures of stripes and blocks, a ground with edges as a window has. */
  @Provide
  Arbitrary<BufferedImage> pictures() {
    var size = Arbitraries.integers().between(24, 96);
    var colour = Arbitraries.integers().between(0, 0xFFFFFF);
    return Combinators.combine(size, size, colour, colour)
        .as((w, h, a, b) -> {
          var image = flat(w, h, 0xFF000000 | a);
          for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
              if ((x / 5 + y / 7) % 3 == 0) {
                image.setRGB(x, y, 0xFF000000 | b);
              }
            }
          }
          return image;
        });
  }

  private static BufferedImage flat(int w, int h, int argb) {
    var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        image.setRGB(x, y, argb);
      }
    }
    return image;
  }

  private static BufferedImage copy(BufferedImage image) {
    var c = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
    c.getGraphics().drawImage(image, 0, 0, null);
    return c;
  }

  static {
    try {
      Files.createDirectories(OUT);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
