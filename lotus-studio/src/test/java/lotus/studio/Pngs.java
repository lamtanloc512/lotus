package lotus.studio;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/** PNG files for tests: real pictures, encoded by hand (RGB, 8 bits a channel). */
public final class Pngs {

  private Pngs() {}

  /** A {@code width} by {@code height} PNG: a blue-to-orange gradient with a white square. */
  public static byte[] png(int width, int height) {
    var raw = new ByteArrayOutputStream();
    for (int y = 0; y < height; y++) {
      raw.write(0);
      for (int x = 0; x < width; x++) {
        boolean square =
            x >= width / 4 && x < width * 3 / 4 && y >= height / 4 && y < height * 3 / 4;
        float f = width == 1 ? 0 : (float) x / (width - 1);
        raw.write(square ? 255 : (int) (255 * (0.2f + 0.7f * f)));
        raw.write(square ? 255 : 102);
        raw.write(square ? 255 : (int) (255 * (0.9f - 0.7f * f)));
      }
    }
    var deflater = new Deflater();
    deflater.setInput(raw.toByteArray());
    deflater.finish();
    var packed = new ByteArrayOutputStream();
    var buffer = new byte[8192];
    while (!deflater.finished()) {
      packed.write(buffer, 0, deflater.deflate(buffer));
    }
    deflater.end();
    var out = new ByteArrayOutputStream();
    out.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
    var header =
        ByteBuffer.allocate(13).putInt(width).putInt(height).put(new byte[] {8, 2, 0, 0, 0});
    chunk(out, "IHDR", header.array());
    chunk(out, "IDAT", packed.toByteArray());
    chunk(out, "IEND", new byte[0]);
    return out.toByteArray();
  }

  private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
    var name = type.getBytes(StandardCharsets.US_ASCII);
    var crc = new CRC32();
    crc.update(name);
    crc.update(data);
    out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
    out.writeBytes(name);
    out.writeBytes(data);
    out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
  }
}
