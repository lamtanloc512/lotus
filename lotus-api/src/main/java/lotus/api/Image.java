package lotus.api;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * An encoded picture, as its file holds it: the bytes of a PNG, JPEG, GIF, WebP or BMP, with the format and the
 * size in pixels read from its header. Shown with {@code ui.picture(image)}; the renderer decodes it once and
 * keeps the decoded pixels while the picture is on screen.
 *
 * <p>Reading the header is pure Java and cheap (no pixel is decoded), so a picture's size is known to layout,
 * which cannot decode. Make an image once, where the file is read (inside a command), keep it in the state, and
 * pass the same instance to every view: the renderer knows a picture by its instance.
 *
 * <p>Value type: immutable and thread-safe. Two images are equal when their bytes are; the hash is computed once.
 */
public final class Image {

    /** The formats whose header {@link #of} reads. */
    public enum Format {
        PNG("PNG"), JPEG("JPEG"), GIF("GIF"), WEBP("WebP"), BMP("BMP");

        private final String label;

        Format(String label) {
            this.label = label;
        }

        /** How people name it: {@code PNG}, {@code WebP}. */
        public String label() {
            return label;
        }
    }

    private final byte[] bytes;
    private final Format format;
    private final int width;
    private final int height;
    private final int hash;

    private Image(byte[] bytes, Format format, int width, int height) {
        this.bytes = bytes;
        this.format = format;
        this.width = width;
        this.height = height;
        this.hash = Arrays.hashCode(bytes);
    }

    /**
     * A picture of {@code bytes} (copied) when they start like a PNG, JPEG, GIF, WebP or BMP file whose header
     * gives a size of at least one pixel each way; empty otherwise. Only the header is read: bytes with a good
     * header and broken pixels make an image the renderer draws as a placeholder. A GIF is its first frame.
     * Never throws for any bytes.
     */
    public static Optional<Image> of(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        return Headers.read(bytes).map(h -> new Image(bytes.clone(), h.format(), h.width(), h.height()));
    }

    /** The format its header names. */
    public Format format() {
        return format;
    }

    /** Its width in pixels, at least 1. */
    public int width() {
        return width;
    }

    /** Its height in pixels, at least 1. */
    public int height() {
        return height;
    }

    /** How many encoded bytes it holds. */
    public int size() {
        return bytes.length;
    }

    /** Its encoded bytes, read-only. */
    public ByteBuffer bytes() {
        return ByteBuffer.wrap(bytes).asReadOnlyBuffer();
    }

    @Override
    public boolean equals(Object o) {
        return o == this || o instanceof Image other && other.hash == hash && Arrays.equals(other.bytes, bytes);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    /** {@code png 64x48}, as the tree dump prints it. */
    @Override
    public String toString() {
        return format.name().toLowerCase(java.util.Locale.ROOT) + " " + width + "x" + height;
    }

    /** A format and a size read from a header. */
    record Header(Format format, int width, int height) {
    }

    /**
     * Reads the size from the first bytes of each format. Every read is bounds-checked, so no input throws.
     * The layouts are the formats' own: PNG's IHDR chunk, GIF's logical screen, BMP's info header (a negative
     * height is a top-down picture), WebP's VP8, VP8L and VP8X chunks, and the first JPEG start-of-frame
     * segment.
     */
    static final class Headers {

        private Headers() {
        }

        static Optional<Header> read(byte[] b) {
            Header h = png(b);
            if (h == null) {
                h = jpeg(b);
            }
            if (h == null) {
                h = gif(b);
            }
            if (h == null) {
                h = webp(b);
            }
            if (h == null) {
                h = bmp(b);
            }
            return Optional.ofNullable(h).filter(x -> x.width() > 0 && x.height() > 0);
        }

        private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

        private static Header png(byte[] b) {
            if (b.length < 24 || !starts(b, 0, PNG) || !starts(b, 12, ascii("IHDR"))) {
                return null;
            }
            return new Header(Format.PNG, be32(b, 16), be32(b, 20));
        }

        private static Header gif(byte[] b) {
            if (b.length < 10 || !(starts(b, 0, ascii("GIF87a")) || starts(b, 0, ascii("GIF89a")))) {
                return null;
            }
            return new Header(Format.GIF, le16(b, 6), le16(b, 8));
        }

        private static Header bmp(byte[] b) {
            if (b.length < 26 || b[0] != 'B' || b[1] != 'M') {
                return null;
            }
            int info = le32(b, 14);
            if (info == 12) { // the OS/2 core header: 16-bit sizes
                int planes = le16(b, 22);
                return planes == 1 && bits(le16(b, 24)) ? new Header(Format.BMP, le16(b, 18), le16(b, 20)) : null;
            }
            if (b.length < 30 || !(info == 40 || info == 52 || info == 56 || info == 64 || info == 108 || info == 124)) {
                return null;
            }
            int height = le32(b, 22);
            if (le16(b, 26) != 1 || !bits(le16(b, 28)) || height == Integer.MIN_VALUE) {
                return null;
            }
            return new Header(Format.BMP, le32(b, 18), Math.abs(height));
        }

        private static boolean bits(int perPixel) {
            return perPixel == 1 || perPixel == 2 || perPixel == 4 || perPixel == 8 || perPixel == 16 || perPixel == 24
                    || perPixel == 32;
        }

        private static Header webp(byte[] b) {
            if (b.length < 16 || !starts(b, 0, ascii("RIFF")) || !starts(b, 8, ascii("WEBP"))) {
                return null;
            }
            if (starts(b, 12, ascii("VP8 ")) && b.length >= 30 && (b[23] & 0xFF) == 0x9D && (b[24] & 0xFF) == 0x01
                    && (b[25] & 0xFF) == 0x2A) {
                return new Header(Format.WEBP, le16(b, 26) & 0x3FFF, le16(b, 28) & 0x3FFF);
            }
            if (starts(b, 12, ascii("VP8L")) && b.length >= 25 && (b[20] & 0xFF) == 0x2F) {
                int b1 = b[21] & 0xFF;
                int b2 = b[22] & 0xFF;
                int b3 = b[23] & 0xFF;
                int b4 = b[24] & 0xFF;
                int width = 1 + (b1 | (b2 & 0x3F) << 8);
                int height = 1 + ((b2 >> 6) | b3 << 2 | (b4 & 0x0F) << 10);
                return new Header(Format.WEBP, width, height);
            }
            if (starts(b, 12, ascii("VP8X")) && b.length >= 30) {
                return new Header(Format.WEBP, 1 + le24(b, 24), 1 + le24(b, 27));
            }
            return null;
        }

        private static Header jpeg(byte[] b) {
            if (b.length < 4 || (b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8) {
                return null;
            }
            int i = 2;
            while (i + 1 < b.length) {
                if ((b[i] & 0xFF) != 0xFF) {
                    return null;
                }
                int marker = b[i + 1] & 0xFF;
                if (marker == 0xFF) { // a fill byte before the marker
                    i++;
                    continue;
                }
                i += 2;
                if (marker == 0x01 || marker >= 0xD0 && marker <= 0xD8) { // no length follows
                    continue;
                }
                if (marker == 0xD9 || marker == 0xDA || i + 1 >= b.length) { // the end, or pixels before any frame
                    return null;
                }
                int length = be16(b, i);
                if (length < 2) {
                    return null;
                }
                boolean frame = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
                if (frame) {
                    return i + 6 < b.length ? new Header(Format.JPEG, be16(b, i + 5), be16(b, i + 3)) : null;
                }
                i += length;
            }
            return null;
        }

        private static byte[] ascii(String s) {
            return s.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        }

        private static boolean starts(byte[] b, int at, byte[] prefix) {
            if (at + prefix.length > b.length) {
                return false;
            }
            for (int i = 0; i < prefix.length; i++) {
                if (b[at + i] != prefix[i]) {
                    return false;
                }
            }
            return true;
        }

        private static int be16(byte[] b, int at) {
            return (b[at] & 0xFF) << 8 | b[at + 1] & 0xFF;
        }

        private static int be32(byte[] b, int at) {
            return (b[at] & 0xFF) << 24 | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | b[at + 3] & 0xFF;
        }

        private static int le16(byte[] b, int at) {
            return b[at] & 0xFF | (b[at + 1] & 0xFF) << 8;
        }

        private static int le24(byte[] b, int at) {
            return b[at] & 0xFF | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16;
        }

        private static int le32(byte[] b, int at) {
            return le16(b, at) | le16(b, at + 2) << 16;
        }
    }
}
