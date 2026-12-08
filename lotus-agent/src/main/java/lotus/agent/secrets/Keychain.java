package lotus.agent.secrets;

import java.io.IOException;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * Secrets in the user's login keychain on macOS, as generic passwords whose service is {@code
 * lotuspad:<service>}, through Security.framework called in process (FFM): a value never passes
 * through a command line, where {@code ps} would show it. macOS may ask the user once to let
 * Lotuspad read an item. Thread-safe: the keychain serialises its own calls.
 */
@SuppressWarnings("restricted") // native access is the point; Lotuspad runs with it enabled
final class Keychain implements Secrets {

  private static final int NOT_FOUND = -25300;
  private static final int DUPLICATE = -25299;

  private static final ValueLayout.OfInt U32 = ValueLayout.JAVA_INT;
  private static final AddressLayout PTR = ValueLayout.ADDRESS;

  private final MethodHandle add;
  private final MethodHandle find;
  private final MethodHandle modify;
  private final MethodHandle delete;
  private final MethodHandle free;
  private final MethodHandle release;
  private final MethodHandle message;

  private Keychain(SymbolLookup security, SymbolLookup cf) {
    var linker = Linker.nativeLinker();
    add =
        linker.downcallHandle(
            security.find("SecKeychainAddGenericPassword").orElseThrow(),
            FunctionDescriptor.of(U32, PTR, U32, PTR, U32, PTR, U32, PTR, PTR));
    find =
        linker.downcallHandle(
            security.find("SecKeychainFindGenericPassword").orElseThrow(),
            FunctionDescriptor.of(U32, PTR, U32, PTR, U32, PTR, PTR, PTR, PTR));
    modify =
        linker.downcallHandle(
            security.find("SecKeychainItemModifyAttributesAndData").orElseThrow(),
            FunctionDescriptor.of(U32, PTR, PTR, U32, PTR));
    delete =
        linker.downcallHandle(
            security.find("SecKeychainItemDelete").orElseThrow(), FunctionDescriptor.of(U32, PTR));
    free =
        linker.downcallHandle(
            security.find("SecKeychainItemFreeContent").orElseThrow(),
            FunctionDescriptor.of(U32, PTR, PTR));
    message =
        linker.downcallHandle(
            security.find("SecCopyErrorMessageString").orElseThrow(),
            FunctionDescriptor.of(PTR, U32, PTR));
    release =
        linker.downcallHandle(cf.find("CFRelease").orElseThrow(), FunctionDescriptor.ofVoid(PTR));
  }

  /** The keychain, when Security.framework loads. */
  static Optional<Keychain> load() {
    try {
      var security =
          SymbolLookup.libraryLookup(
              "/System/Library/Frameworks/Security.framework/Security", Arena.global());
      var cf =
          SymbolLookup.libraryLookup(
              "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation", Arena.global());
      return Optional.of(new Keychain(security, cf));
    } catch (IllegalArgumentException | IllegalCallerException | UnsupportedOperationException e) {
      return Optional.empty();
    }
  }

  private static String serviceName(String service) {
    return "lotuspad:" + service;
  }

  /** The item and its data, or the status that said why there is none. */
  private record Found(int status, MemorySegment item, MemorySegment data, int length) {}

  private Found lookup(Arena arena, String service, String account, boolean withData)
      throws Throwable {
    var s = utf8(arena, serviceName(service));
    var a = utf8(arena, account);
    var length = arena.allocate(U32);
    var data = arena.allocate(PTR);
    var item = arena.allocate(PTR);
    MemorySegment lengthOut = withData ? length : MemorySegment.NULL;
    MemorySegment dataOut = withData ? data : MemorySegment.NULL;
    int status =
        (int)
            find.invokeExact(
                MemorySegment.NULL,
                (int) s.byteSize(),
                s,
                (int) a.byteSize(),
                a,
                lengthOut,
                dataOut,
                item);
    if (status != 0) {
      return new Found(status, MemorySegment.NULL, MemorySegment.NULL, 0);
    }
    return new Found(
        0,
        item.get(PTR, 0),
        withData ? data.get(PTR, 0) : MemorySegment.NULL,
        withData ? length.get(U32, 0) : 0);
  }

  @Override
  public void put(String service, String account, String value) throws IOException {
    try (var arena = Arena.ofConfined()) {
      var bytes = value.getBytes(StandardCharsets.UTF_8);
      var secret = arena.allocate(Math.max(1, bytes.length));
      MemorySegment.copy(bytes, 0, secret, ValueLayout.JAVA_BYTE, 0, bytes.length);
      Arrays.fill(bytes, (byte) 0);
      try {
        var s = utf8(arena, serviceName(service));
        var a = utf8(arena, account);
        int status =
            (int)
                add.invokeExact(
                    MemorySegment.NULL,
                    (int) s.byteSize(),
                    s,
                    (int) a.byteSize(),
                    a,
                    bytes.length,
                    secret,
                    MemorySegment.NULL);
        if (status == DUPLICATE) {
          var found = lookup(arena, service, account, false);
          check(found.status(), "find", service, account);
          try {
            status =
                (int) modify.invokeExact(found.item(), MemorySegment.NULL, bytes.length, secret);
          } finally {
            release.invokeExact(found.item());
          }
        }
        check(status, "keep", service, account);
      } finally {
        secret.fill((byte) 0);
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The keychain could not keep " + account + ": " + t, t);
    }
  }

  @Override
  public Optional<String> get(String service, String account) throws IOException {
    try (var arena = Arena.ofConfined()) {
      var found = lookup(arena, service, account, true);
      if (found.status() == NOT_FOUND) {
        return Optional.empty();
      }
      check(found.status(), "read", service, account);
      try {
        var data = found.data().reinterpret(found.length());
        var value = new String(data.toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
        return Optional.of(value);
      } finally {
        int ignored = (int) free.invokeExact(MemorySegment.NULL, found.data());
        release.invokeExact(found.item());
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The keychain could not read " + account + ": " + t, t);
    }
  }

  @Override
  public void delete(String service, String account) throws IOException {
    try (var arena = Arena.ofConfined()) {
      var found = lookup(arena, service, account, false);
      if (found.status() == NOT_FOUND) {
        return;
      }
      check(found.status(), "find", service, account);
      try {
        check((int) delete.invokeExact(found.item()), "delete", service, account);
      } finally {
        release.invokeExact(found.item());
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The keychain could not delete " + account + ": " + t, t);
    }
  }

  @Override
  public String where() {
    return "macOS Keychain";
  }

  private void check(int status, String what, String service, String account) throws IOException {
    if (status != 0) {
      throw new IOException(
          "The keychain could not "
              + what
              + " "
              + serviceName(service)
              + " / "
              + account
              + ": "
              + describe(status)
              + " ("
              + status
              + ")");
    }
  }

  private String describe(int status) {
    try {
      var text = (MemorySegment) message.invokeExact(status, MemorySegment.NULL);
      if (text.equals(MemorySegment.NULL)) {
        return "error";
      }
      try {
        return CoreText.string(text);
      } finally {
        release.invokeExact(text);
      }
    } catch (Throwable t) {
      return "error";
    }
  }

  /** {@code text} as UTF-8 without its terminating zero, as Security.framework takes lengths. */
  private static MemorySegment utf8(Arena arena, String text) {
    var bytes = text.getBytes(StandardCharsets.UTF_8);
    var out = arena.allocate(Math.max(1, bytes.length));
    MemorySegment.copy(bytes, 0, out, ValueLayout.JAVA_BYTE, 0, bytes.length);
    return out.asSlice(0, bytes.length);
  }

  /** Reads a {@code CFStringRef}. */
  private static final class CoreText {
    private static final MethodHandle GET_CSTRING;
    private static final MethodHandle LENGTH;

    static {
      var cf =
          SymbolLookup.libraryLookup(
              "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation", Arena.global());
      var linker = Linker.nativeLinker();
      GET_CSTRING =
          linker.downcallHandle(
              cf.find("CFStringGetCString").orElseThrow(),
              FunctionDescriptor.of(ValueLayout.JAVA_BYTE, PTR, PTR, ValueLayout.JAVA_LONG, U32));
      LENGTH =
          linker.downcallHandle(
              cf.find("CFStringGetLength").orElseThrow(),
              FunctionDescriptor.of(ValueLayout.JAVA_LONG, PTR));
    }

    static String string(MemorySegment cfString) throws Throwable {
      long chars = (long) LENGTH.invokeExact(cfString);
      long size = chars * 4 + 1;
      try (var arena = Arena.ofConfined()) {
        var buffer = arena.allocate(size);
        byte ok = (byte) GET_CSTRING.invokeExact(cfString, buffer, size, 0x08000100);
        return ok == 0 ? "error" : buffer.getString(0);
      }
    }
  }
}
