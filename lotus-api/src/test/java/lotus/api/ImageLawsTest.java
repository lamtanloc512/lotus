package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** Reading a picture's format and size from its header: never throws, and gives back the size a header says. */
class ImageLawsTest {

    /** Any bytes, and bytes that start like one of the formats and go on at random. */
    @Provide
    Arbitrary<byte[]> anyBytes() {
        var tails = Arbitraries.bytes().array(byte[].class).ofMaxSize(64);
        var prefixes = Arbitraries.of(
                new byte[0], bytes(0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'),
                bytes(0xFF, 0xD8), bytes(0xFF, 0xD8, 0xFF, 0xC0), ascii("GIF89a"), ascii("GIF87a"),
                ascii("RIFF\0\0\0\0WEBPVP8 "), ascii("RIFF\0\0\0\0WEBPVP8L"), ascii("RIFF\0\0\0\0WEBPVP8X"),
                bytes('B', 'M'), bytes('B', 'M', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 40, 0, 0, 0));
        return net.jqwik.api.Combinators.combine(prefixes, tails).as(ImageLawsTest::concat);
    }

    @Property(tries = 5000)
    void neverThrowsAndNeverReportsAnEmptyPicture(@ForAll("anyBytes") byte[] bytes) {
        var image = Image.of(bytes);
        image.ifPresent(i -> {
            assertThat(i.width()).isPositive();
            assertThat(i.height()).isPositive();
            assertThat(i.size()).isEqualTo(bytes.length);
        });
    }

    @Property
    void randomBytesNeverThrow(@ForAll @Size(max = 200) byte[] bytes) {
        Image.of(bytes);
    }

    @Property
    void aPngHeaderGivesItsSize(@ForAll @IntRange(min = 1) int w, @ForAll @IntRange(min = 1) int h) {
        var b = ByteBuffer.allocate(33);
        b.put(bytes(0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R')).putInt(w).putInt(h);
        assertRead(b.array(), Image.Format.PNG, w, h);
    }

    @Property
    void aGifHeaderGivesItsLogicalScreen(@ForAll @IntRange(min = 1, max = 0xFFFF) int w,
                                         @ForAll @IntRange(min = 1, max = 0xFFFF) int h) {
        var b = le(13).put(ascii("GIF89a")).putShort((short) w).putShort((short) h);
        assertRead(b.array(), Image.Format.GIF, w, h);
    }

    @Property
    void aBmpHeaderGivesItsSizeAndATopDownOneItsHeight(@ForAll @IntRange(min = 1, max = 100_000) int w,
                                                       @ForAll @IntRange(min = 1, max = 100_000) int h,
                                                       @ForAll boolean topDown) {
        var b = le(54).put(ascii("BM")).putInt(54).putInt(0).putInt(54).putInt(40).putInt(w).putInt(topDown ? -h : h)
                .putShort((short) 1).putShort((short) 24);
        assertRead(b.array(), Image.Format.BMP, w, h);
    }

    @Property
    void aWebpHeaderGivesItsSizeInEachOfItsThreeForms(@ForAll @IntRange(min = 1, max = 0x3FFF) int w,
                                                      @ForAll @IntRange(min = 1, max = 0x3FFF) int h) {
        var lossy = le(30).put(ascii("RIFF")).putInt(22).put(ascii("WEBPVP8 ")).putInt(10).put(bytes(0, 0, 0, 0x9D, 0x01, 0x2A))
                .putShort((short) w).putShort((short) h);
        assertRead(lossy.array(), Image.Format.WEBP, w, h);
        int bits = (w - 1) | (h - 1) << 14;
        var lossless = le(25).put(ascii("RIFF")).putInt(17).put(ascii("WEBPVP8L")).putInt(5).put((byte) 0x2F).putInt(bits);
        assertRead(lossless.array(), Image.Format.WEBP, w, h);
        var extended = le(30).put(ascii("RIFF")).putInt(22).put(ascii("WEBPVP8X")).putInt(10).putInt(0)
                .put(le24(w - 1)).put(le24(h - 1));
        assertRead(extended.array(), Image.Format.WEBP, w, h);
    }

    @Property
    void aJpegGivesTheSizeOfItsFirstFrameAfterAnySegments(@ForAll @IntRange(min = 1, max = 0xFFFF) int w,
                                                          @ForAll @IntRange(min = 1, max = 0xFFFF) int h,
                                                          @ForAll @IntRange(max = 300) int app,
                                                          @ForAll("frames") int sof) {
        var b = ByteBuffer.allocate(4 + 4 + app + 2 + 9 + 2);
        b.put(bytes(0xFF, 0xD8, 0xFF, 0xE0)).putShort((short) (app + 2)).put(new byte[app]);
        b.put(bytes(0xFF, 0xFF, sof)).putShort((short) 11).put((byte) 8).putShort((short) h).putShort((short) w).put((byte) 3);
        assertRead(b.array(), Image.Format.JPEG, w, h);
    }

    @Provide
    Arbitrary<Integer> frames() {
        return Arbitraries.of(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF);
    }

    @Example
    void textThatStartsLikeAPictureIsNotOne() {
        assertThat(Image.of(ascii("BM is a band, and this is a text file about it.\n"))).isEmpty();
        assertThat(Image.of(ascii("GIF89a"))).isEmpty();
        assertThat(Image.of(ascii("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"/>"))).isEmpty();
        assertThat(Image.of(new byte[0])).isEmpty();
    }

    @Example
    void equalBytesAreEqualPicturesAndTheBytesCannotBeChangedFromOutside() {
        var header = ByteBuffer.allocate(24).put(bytes(0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'))
                .putInt(3).putInt(2).array();
        var a = Image.of(header).orElseThrow();
        var b = Image.of(header).orElseThrow();
        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b).isNotSameAs(b);
        header[23] = 9;
        assertThat(a.height()).isEqualTo(2);
        assertThat(Image.of(header).orElseThrow()).isNotEqualTo(a);
        assertThat(a.bytes().isReadOnly()).isTrue();
        assertThat(a).hasToString("png 3x2");
    }

    private static void assertRead(byte[] header, Image.Format format, int w, int h) {
        var image = Image.of(header).orElseThrow();
        assertThat(image.format()).isEqualTo(format);
        assertThat(image.width()).isEqualTo(w);
        assertThat(image.height()).isEqualTo(h);
    }

    private static ByteBuffer le(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] le24(int v) {
        return bytes(v & 0xFF, v >> 8 & 0xFF, v >> 16 & 0xFF);
    }

    private static byte[] bytes(int... values) {
        var out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        var out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
