package lotus.pad;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Makes archives for tests, including the hostile ones. */
final class Archives {

    private Archives() {
    }

    /** A tar being written; entries are what the test says, whatever their names. */
    static final class Tar {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Tar file(String name, String text) {
            return file(name, text, 0644);
        }

        Tar file(String name, String text, int mode) {
            var data = text.getBytes(StandardCharsets.UTF_8);
            header(name, data.length, '0', "", mode);
            out.writeBytes(data);
            out.writeBytes(new byte[(512 - data.length % 512) % 512]);
            return this;
        }

        Tar dir(String name) {
            header(name, 0, '5', "", 0755);
            return this;
        }

        Tar symlink(String name, String target) {
            header(name, 0, '2', target, 0777);
            return this;
        }

        Tar hardlink(String name, String target) {
            header(name, 0, '1', target, 0644);
            return this;
        }

        /** A pax header giving the next entry a long path. */
        Tar paxFile(String longName, String text) {
            var record = " path=" + longName + "\n";
            int length = record.length() + String.valueOf(record.length()).length();
            if (String.valueOf(length).length() != String.valueOf(record.length()).length()) {
                length++;
            }
            var data = (length + record).getBytes(StandardCharsets.UTF_8);
            header("PaxHeader", data.length, 'x', "", 0644);
            out.writeBytes(data);
            out.writeBytes(new byte[(512 - data.length % 512) % 512]);
            return file("short", text);
        }

        private void header(String name, long size, char type, String link, int mode) {
            var h = new byte[512];
            put(h, 0, 100, name);
            put(h, 100, 8, String.format("%07o", mode));
            put(h, 108, 8, "0000000");
            put(h, 116, 8, "0000000");
            put(h, 124, 12, String.format("%011o", size));
            put(h, 136, 12, "00000000000");
            for (int i = 148; i < 156; i++) {
                h[i] = ' ';
            }
            h[156] = (byte) type;
            put(h, 157, 100, link);
            put(h, 257, 6, "ustar");
            put(h, 263, 2, "00");
            long sum = 0;
            for (var b : h) {
                sum += b & 0xff;
            }
            put(h, 148, 7, String.format("%06o", sum) + "\0");
            h[154] = 0;
            h[155] = ' ';
            out.writeBytes(h);
        }

        private static void put(byte[] h, int at, int max, String text) {
            var b = text.getBytes(StandardCharsets.UTF_8);
            System.arraycopy(b, 0, h, at, Math.min(max, b.length));
        }

        /** The whole tar, gzipped, with the end blocks. */
        byte[] gz() {
            return gz(true);
        }

        byte[] gz(boolean ended) {
            try {
                var all = new ByteArrayOutputStream();
                all.writeBytes(out.toByteArray());
                if (ended) {
                    all.writeBytes(new byte[1024]);
                }
                var gz = new ByteArrayOutputStream();
                try (var z = new GZIPOutputStream(gz)) {
                    z.write(all.toByteArray());
                }
                return gz.toByteArray();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        Path write(Path file) throws IOException {
            Files.write(file, gz());
            return file;
        }
    }

    /** A zip with the named entries; a name ending in {@code /} is a folder. */
    static byte[] zip(String... namesAndTexts) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var z = new ZipOutputStream(out)) {
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                z.putNextEntry(new ZipEntry(namesAndTexts[i]));
                z.write(namesAndTexts[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return out.toByteArray();
    }

    /** {@code zip} with the Unix mode of the entry {@code name} set in its central directory, as {@code zip -X} would. */
    static byte[] withMode(byte[] zip, String name, int mode) {
        var out = zip.clone();
        var nameBytes = name.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i + 46 + nameBytes.length <= out.length; i++) {
            if (out[i] == 0x50 && out[i + 1] == 0x4b && out[i + 2] == 1 && out[i + 3] == 2) {
                boolean same = true;
                for (int j = 0; j < nameBytes.length; j++) {
                    same &= out[i + 46 + j] == nameBytes[j];
                }
                int nameLength = (out[i + 28] & 0xff) | ((out[i + 29] & 0xff) << 8);
                if (same && nameLength == nameBytes.length) {
                    out[i + 5] = 3; // made on Unix
                    long attributes = ((long) mode) << 16;
                    for (int k = 0; k < 4; k++) {
                        out[i + 38 + k] = (byte) (attributes >>> (8 * k));
                    }
                }
            }
        }
        return out;
    }
}
