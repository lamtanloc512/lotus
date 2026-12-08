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
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Secrets in the Secret Service (GNOME Keyring, KWallet) on Linux, through libsecret called in
 * process (FFM), under the schema {@code org.lotuspad.Secret} with the attributes {@code service}
 * ({@link #attribute}) and {@code account}, found by the attributes alone so the items {@code
 * secret-tool} keeps ({@link SecretTool}) read here and the other way round; an item kept before
 * the service had its {@code lotuspad:} prefix is still read and deleted. Used only when the
 * service answers a first lookup, so a machine without a session bus falls through to the next
 * store. Thread-safe: libsecret's sync calls are.
 */
@SuppressWarnings("restricted") // native access is the point; Lotuspad runs with it enabled
final class LibSecret implements Secrets {

  private static final AddressLayout PTR = ValueLayout.ADDRESS;
  private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT;

  /** {@code SECRET_SCHEMA_DONT_MATCH_NAME}: items are found by their attributes alone. */
  private static final int DONT_MATCH_NAME = 1 << 1;

  /**
   * The {@code service} attribute an item of {@code service} is kept under, {@code
   * lotuspad:<service>}, as {@link SecretTool} keeps it.
   */
  static String attribute(String service) {
    return "lotuspad:" + service;
  }

  /** {@code sizeof(SecretSchema)} on 64-bit Linux. */
  private static final long SCHEMA_SIZE = 592;

  private static final long ATTRIBUTES = 16;
  private static final long ATTRIBUTE_SIZE = 16;

  private final MethodHandle store;
  private final MethodHandle lookup;
  private final MethodHandle clear;
  private final MethodHandle free;
  private final MethodHandle errorFree;
  private final MemorySegment schema;

  private LibSecret(SymbolLookup lib) {
    var linker = Linker.nativeLinker();
    store =
        linker.downcallHandle(
            lib.find("secret_password_store_sync").orElseThrow(),
            FunctionDescriptor.of(INT, PTR, PTR, PTR, PTR, PTR, PTR, PTR, PTR, PTR, PTR, PTR),
            Linker.Option.firstVariadicArg(6));
    lookup =
        linker.downcallHandle(
            lib.find("secret_password_lookup_sync").orElseThrow(),
            FunctionDescriptor.of(PTR, PTR, PTR, PTR, PTR, PTR, PTR, PTR, PTR),
            Linker.Option.firstVariadicArg(3));
    clear =
        linker.downcallHandle(
            lib.find("secret_password_clear_sync").orElseThrow(),
            FunctionDescriptor.of(INT, PTR, PTR, PTR, PTR, PTR, PTR, PTR, PTR),
            Linker.Option.firstVariadicArg(3));
    free =
        linker.downcallHandle(
            lib.find("secret_password_free").orElseThrow(), FunctionDescriptor.ofVoid(PTR));
    errorFree =
        linker.downcallHandle(
            lib.find("g_error_free").orElseThrow(), FunctionDescriptor.ofVoid(PTR));
    var global = Arena.global();
    schema = global.allocate(SCHEMA_SIZE, 8);
    schema.set(PTR, 0, global.allocateFrom("org.lotuspad.Secret"));
    schema.set(INT, 8, DONT_MATCH_NAME);
    schema.set(PTR, ATTRIBUTES, global.allocateFrom("service"));
    schema.set(INT, ATTRIBUTES + 8, 0);
    schema.set(PTR, ATTRIBUTES + ATTRIBUTE_SIZE, global.allocateFrom("account"));
    schema.set(INT, ATTRIBUTES + ATTRIBUTE_SIZE + 8, 0);
  }

  /** libsecret, when {@code libsecret-1.so.0} loads and the Secret Service answers. */
  static Optional<LibSecret> load() {
    try {
      var lib = SymbolLookup.libraryLookup("libsecret-1.so.0", Arena.global());
      var made = new LibSecret(lib);
      made.get("lotuspad-probe", "probe");
      return Optional.of(made);
    } catch (IllegalArgumentException
        | IllegalCallerException
        | UnsupportedOperationException
        | NoSuchElementException
        | IOException e) {
      return Optional.empty();
    }
  }

  private String failure(MemorySegment error) throws Throwable {
    var e = error.get(PTR, 0);
    if (e.equals(MemorySegment.NULL)) {
      return "";
    }
    var gerror = e.reinterpret(16);
    var message = gerror.get(PTR, 8);
    var text =
        message.equals(MemorySegment.NULL)
            ? "error"
            : message.reinterpret(Integer.MAX_VALUE).getString(0);
    errorFree.invokeExact(e);
    return text;
  }

  @Override
  public void put(String service, String account, String value) throws IOException {
    try (var arena = Arena.ofConfined()) {
      var secret = arena.allocateFrom(value);
      try {
        var error = arena.allocate(PTR);
        int ok =
            (int)
                store.invokeExact(
                    schema,
                    MemorySegment.NULL,
                    arena.allocateFrom("Lotuspad: " + service + " / " + account),
                    secret,
                    MemorySegment.NULL,
                    error,
                    arena.allocateFrom("service"),
                    arena.allocateFrom(attribute(service)),
                    arena.allocateFrom("account"),
                    arena.allocateFrom(account),
                    MemorySegment.NULL);
        var why = failure(error);
        if (ok == 0 || !why.isEmpty()) {
          throw new IOException("The Secret Service could not keep " + account + ": " + why);
        }
      } finally {
        secret.fill((byte) 0);
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The Secret Service could not keep " + account + ": " + t, t);
    }
  }

  @Override
  public Optional<String> get(String service, String account) throws IOException {
    var found = find(attribute(service), account);
    return found.isPresent() ? found : find(service, account);
  }

  private Optional<String> find(String service, String account) throws IOException {
    try (var arena = Arena.ofConfined()) {
      var error = arena.allocate(PTR);
      var found =
          (MemorySegment)
              lookup.invokeExact(
                  schema,
                  MemorySegment.NULL,
                  error,
                  arena.allocateFrom("service"),
                  arena.allocateFrom(service),
                  arena.allocateFrom("account"),
                  arena.allocateFrom(account),
                  MemorySegment.NULL);
      var why = failure(error);
      if (!why.isEmpty()) {
        throw new IOException("The Secret Service could not read " + account + ": " + why);
      }
      if (found.equals(MemorySegment.NULL)) {
        return Optional.empty();
      }
      try {
        return Optional.of(found.reinterpret(Integer.MAX_VALUE).getString(0));
      } finally {
        free.invokeExact(found);
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The Secret Service could not read " + account + ": " + t, t);
    }
  }

  @Override
  public void delete(String service, String account) throws IOException {
    clear(attribute(service), account);
    clear(service, account);
  }

  private void clear(String service, String account) throws IOException {
    try (var arena = Arena.ofConfined()) {
      var error = arena.allocate(PTR);
      int ignored =
          (int)
              clear.invokeExact(
                  schema,
                  MemorySegment.NULL,
                  error,
                  arena.allocateFrom("service"),
                  arena.allocateFrom(service),
                  arena.allocateFrom("account"),
                  arena.allocateFrom(account),
                  MemorySegment.NULL);
      var why = failure(error);
      if (!why.isEmpty()) {
        throw new IOException("The Secret Service could not delete " + account + ": " + why);
      }
    } catch (IOException e) {
      throw e;
    } catch (Throwable t) {
      throw new IOException("The Secret Service could not delete " + account + ": " + t, t);
    }
  }

  @Override
  public String where() {
    return "Secret Service";
  }
}
