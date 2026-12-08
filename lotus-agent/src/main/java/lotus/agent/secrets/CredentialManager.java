package lotus.agent.secrets;

import java.io.IOException;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * Secrets in the Windows Credential Manager as generic credentials named {@code
 * lotuspad:<service>/<account>}, kept for the user on this machine, through advapi32 called in
 * process (FFM). A value is at most {@link #MAX_BYTES} bytes of UTF-8, the system's limit; a longer
 * one is refused with that said. Thread-safe.
 */
@SuppressWarnings("restricted") // native access is the point; Lotuspad runs with it enabled
final class CredentialManager implements Secrets {

  /** The longest value the Credential Manager keeps, in bytes. */
  static final int MAX_BYTES = 2560;

  private static final int GENERIC = 1;
  private static final int PERSIST_LOCAL_MACHINE = 2;
  private static final int ERROR_NOT_FOUND = 1168;

  private static final AddressLayout PTR = ValueLayout.ADDRESS;
  private static final ValueLayout.OfInt DWORD = ValueLayout.JAVA_INT;

  /** {@code CREDENTIALW}, as laid out on 64-bit Windows. */
  static final StructLayout CREDENTIAL =
      MemoryLayout.structLayout(
          DWORD.withName("Flags"),
          DWORD.withName("Type"),
          PTR.withName("TargetName"),
          PTR.withName("Comment"),
          ValueLayout.JAVA_LONG.withName("LastWritten"),
          DWORD.withName("CredentialBlobSize"),
          MemoryLayout.paddingLayout(4),
          PTR.withName("CredentialBlob"),
          DWORD.withName("Persist"),
          DWORD.withName("AttributeCount"),
          PTR.withName("Attributes"),
          PTR.withName("TargetAlias"),
          PTR.withName("UserName"));

  private static final VarHandle TYPE = field("Type");
  private static final VarHandle TARGET = field("TargetName");
  private static final VarHandle BLOB_SIZE = field("CredentialBlobSize");
  private static final VarHandle BLOB = field("CredentialBlob");
  private static final VarHandle PERSIST = field("Persist");
  private static final VarHandle USER = field("UserName");

  private static VarHandle field(String name) {
    return CREDENTIAL.varHandle(MemoryLayout.PathElement.groupElement(name));
  }

  private final StructLayout callState = Linker.Option.captureStateLayout();
  private final VarHandle lastError =
      callState.varHandle(MemoryLayout.PathElement.groupElement("GetLastError"));
  private final MethodHandle write;
  private final MethodHandle read;
  private final MethodHandle delete;
  private final MethodHandle free;

  private CredentialManager(SymbolLookup advapi) {
    var linker = Linker.nativeLinker();
    var capture = Linker.Option.captureCallState("GetLastError");
    write =
        linker.downcallHandle(
            advapi.find("CredWriteW").orElseThrow(),
            FunctionDescriptor.of(DWORD, PTR, DWORD),
            capture);
    read =
        linker.downcallHandle(
            advapi.find("CredReadW").orElseThrow(),
            FunctionDescriptor.of(DWORD, PTR, DWORD, DWORD, PTR),
            capture);
    delete =
        linker.downcallHandle(
            advapi.find("CredDeleteW").orElseThrow(),
            FunctionDescriptor.of(DWORD, PTR, DWORD, DWORD),
            capture);
    free =
        linker.downcallHandle(
            advapi.find("CredFree").orElseThrow(), FunctionDescriptor.ofVoid(PTR));
  }

  /** The Credential Manager, when advapi32 loads. */
  static Optional<CredentialManager> load() {
    try {
      return Optional.of(
          new CredentialManager(SymbolLookup.libraryLookup("advapi32", Arena.global())));
    } catch (IllegalArgumentException | IllegalCallerException | UnsupportedOperationException e) {
      return Optional.empty();
    }
  }

  /** The credential's name: {@code lotuspad:<service>/<account>}. */
  static String target(String service, String account) {
    return "lotuspad:" + service + "/" + account;
  }

  /** Why {@code value} cannot be kept, if it cannot. */
  static Optional<String> tooLong(String account, String value) {
    int n = value.getBytes(StandardCharsets.UTF_8).length;
    return n > MAX_BYTES
        ? Optional.of(
            "The Windows Credential Manager keeps at most "
                + MAX_BYTES
                + " bytes; the value of "
                + account
                + " is "
                + n
                + ". Keep it in the file instead.")
        : Optional.empty();
  }

  private static MemorySegment wide(Arena arena, String text) {
    return arena.allocateFrom(text, StandardCharsets.UTF_16LE);
  }

  @Override
  public void put(String service, String account, String value) throws IOException {
    var refused = tooLong(account, value);
    if (refused.isPresent()) {
      throw new IOException(refused.get());
    }
    try (var arena = Arena.ofConfined()) {
      var bytes = value.getBytes(StandardCharsets.UTF_8);
      var blob = arena.allocate(Math.max(1, bytes.length));
      MemorySegment.copy(bytes, 0, blob, ValueLayout.JAVA_BYTE, 0, bytes.length);
      Arrays.fill(bytes, (byte) 0);
      try {
        var cred = arena.allocate(CREDENTIAL);
        TYPE.set(cred, 0L, GENERIC);
        TARGET.set(cred, 0L, wide(arena, target(service, account)));
        BLOB_SIZE.set(cred, 0L, bytes.length);
        BLOB.set(cred, 0L, blob);
        PERSIST.set(cred, 0L, PERSIST_LOCAL_MACHINE);
        USER.set(cred, 0L, wide(arena, account));
        var state = arena.allocate(callState);
        int ok = (int) write.invokeExact(state, cred, 0);
        if (ok == 0) {
          throw new IOException(
              "The Credential Manager could not keep "
                  + target(service, account)
                  + " (error "
                  + (int) lastError.get(state, 0L)
                  + ")");
        }
      } finally {
        blob.fill((byte) 0);
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The Credential Manager could not keep " + account + ": " + t, t);
    }
  }

  @Override
  public Optional<String> get(String service, String account) throws IOException {
    try (var arena = Arena.ofConfined()) {
      var out = arena.allocate(PTR);
      var state = arena.allocate(callState);
      int ok =
          (int) read.invokeExact(state, wide(arena, target(service, account)), GENERIC, 0, out);
      if (ok == 0) {
        int error = (int) lastError.get(state, 0L);
        if (error == ERROR_NOT_FOUND) {
          return Optional.empty();
        }
        throw new IOException(
            "The Credential Manager could not read "
                + target(service, account)
                + " (error "
                + error
                + ")");
      }
      var cred = out.get(PTR, 0).reinterpret(CREDENTIAL.byteSize());
      try {
        int size = (int) BLOB_SIZE.get(cred, 0L);
        var blob = ((MemorySegment) BLOB.get(cred, 0L)).reinterpret(size);
        return Optional.of(new String(blob.toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8));
      } finally {
        free.invokeExact(out.get(PTR, 0));
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The Credential Manager could not read " + account + ": " + t, t);
    }
  }

  @Override
  public void delete(String service, String account) throws IOException {
    try (var arena = Arena.ofConfined()) {
      var state = arena.allocate(callState);
      int ok = (int) delete.invokeExact(state, wide(arena, target(service, account)), GENERIC, 0);
      if (ok == 0) {
        int error = (int) lastError.get(state, 0L);
        if (error != ERROR_NOT_FOUND) {
          throw new IOException(
              "The Credential Manager could not delete "
                  + target(service, account)
                  + " (error "
                  + error
                  + ")");
        }
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The Credential Manager could not delete " + account + ": " + t, t);
    }
  }

  @Override
  public String where() {
    return "Windows Credential Manager";
  }
}
