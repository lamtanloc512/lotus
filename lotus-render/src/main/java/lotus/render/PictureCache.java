package lotus.render;

import io.github.humbleui.skija.Codec;
import io.github.humbleui.skija.Data;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Optional;
import lotus.api.Image;

/**
 * The pictures the painter has decoded, so each is decoded once and not on every frame. A resource holding
 * native memory: a picture is known by its {@link Image} instance, held weakly, and its pixels are freed when
 * that instance is no longer reachable (the program dropped it), when the cache is over {@link #MAX_ENTRIES}
 * pictures or {@link #MAX_BYTES} of pixels (the least recently drawn go first), or never kept when one picture
 * alone is over {@link #MAX_PIXELS}. A picture that fails to decode is remembered as failed, so it is not tried
 * again on every frame.
 *
 * <p>Thread-safe: every method holds the cache's lock. Freed pixels are closed on the thread that paints.
 */
final class PictureCache {

    /** At most this many decoded pictures are kept. */
    static final int MAX_ENTRIES = 64;

    /** At most this many bytes of decoded pixels are kept (four per pixel). */
    static final long MAX_BYTES = 512L << 20;

    /** A picture with more pixels than this is not decoded: it draws as a placeholder. */
    static final long MAX_PIXELS = 1L << 26;

    /** The cache the painter uses. */
    static final PictureCache SHARED = new PictureCache();

    private final ReferenceQueue<Image> gone = new ReferenceQueue<>();
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private long bytes;
    private long decodes;

    /** A weak reference that is equal to another for the same instance. */
    private static final class Key extends WeakReference<Image> {
        private final int hash;

        Key(Image image, ReferenceQueue<Image> queue) {
            super(image, queue);
            hash = System.identityHashCode(image);
        }

        @Override
        public boolean equals(Object o) {
            if (o == this) {
                return true;
            }
            if (!(o instanceof Key other)) {
                return false;
            }
            var mine = get();
            return mine != null && mine == other.get();
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** The decoded pixels, or none when decoding failed. */
    private record Entry(Optional<io.github.humbleui.skija.Image> pixels, long bytes) {
    }

    /** {@code image} decoded, or empty when it cannot be (broken, or too large); decodes at most once. */
    synchronized Optional<io.github.humbleui.skija.Image> get(Image image) {
        drain();
        var found = entries.get(new Key(image, null));
        if (found != null) {
            return found.pixels();
        }
        var entry = decode(image);
        entries.put(new Key(image, gone), entry);
        bytes += entry.bytes();
        evict();
        return entry.pixels();
    }

    /** Frees the pixels of pictures nobody holds any more. */
    synchronized void drain() {
        for (var ref = gone.poll(); ref != null; ref = gone.poll()) {
            var entry = entries.remove((Key) ref);
            if (entry != null) {
                free(entry);
            }
        }
    }

    /** How many pictures are kept. */
    synchronized int size() {
        return entries.size();
    }

    /** How many bytes of pixels are kept. */
    synchronized long bytes() {
        return bytes;
    }

    /** How many times a picture was decoded since the start. */
    synchronized long decodes() {
        return decodes;
    }

    /** Frees everything. */
    synchronized void clear() {
        for (var entry : entries.values()) {
            free(entry);
        }
        entries.clear();
    }

    private Entry decode(Image image) {
        decodes++;
        if ((long) image.width() * image.height() > MAX_PIXELS) {
            return new Entry(Optional.empty(), 0);
        }
        var encoded = new byte[image.size()];
        image.bytes().get(encoded);
        try (var data = Data.makeFromBytes(encoded); var codec = Codec.makeFromData(data);
             var bitmap = codec.readPixels()) {
            bitmap.setImmutable();
            var pixels = io.github.humbleui.skija.Image.makeRasterFromBitmap(bitmap);
            return new Entry(Optional.of(pixels), 4L * pixels.getWidth() * pixels.getHeight());
        } catch (RuntimeException e) { // a broken or unsupported file: the painter draws a placeholder
            return new Entry(Optional.empty(), 0);
        }
    }

    /** Drops the least recently drawn pictures until the cache is within its bounds; the newest always stays. */
    private void evict() {
        var it = entries.entrySet().iterator();
        while ((entries.size() > MAX_ENTRIES || bytes > MAX_BYTES) && entries.size() > 1 && it.hasNext()) {
            var eldest = it.next();
            it.remove();
            free(eldest.getValue());
        }
    }

    private void free(Entry entry) {
        bytes -= entry.bytes();
        entry.pixels().ifPresent(io.github.humbleui.skija.Image::close);
    }
}
