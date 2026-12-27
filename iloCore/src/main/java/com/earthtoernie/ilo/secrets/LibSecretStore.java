package com.earthtoernie.ilo.secrets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Optional;

/**
 * Native Ubuntu GNOME Keyring / FreeDesktop Secret Service integration using Java 25's
 * Foreign Function & Memory API bound directly to {@code libsecret-1.so.0}.
 *
 * <p>No external CLI tools or extra native wrapper jars are required on Ubuntu desktop.</p>
 */
public final class LibSecretStore implements SecretStore, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(LibSecretStore.class);

    private static final String SCHEMA_NAME = "com.earthtoernie.hpeilonas";
    private static final String APP_ID = "hpe-ilo-nas";
    private static final String COLLECTION_DEFAULT = "default";
    private static final int SECRET_SCHEMA_NONE = 0;
    private static final int SECRET_SCHEMA_ATTRIBUTE_STRING = 0;

    private final Arena lifetimeArena;
    private final MemorySegment schema;
    private final MethodHandle storeSync;
    private final MethodHandle lookupSync;
    private final MethodHandle clearSync;
    private final MethodHandle passwordFree;
    private final MethodHandle schemaUnref;
    private final MethodHandle gErrorFree;

    private LibSecretStore(
            Arena lifetimeArena,
            MemorySegment schema,
            MethodHandle storeSync,
            MethodHandle lookupSync,
            MethodHandle clearSync,
            MethodHandle passwordFree,
            MethodHandle schemaUnref,
            MethodHandle gErrorFree
    ) {
        this.lifetimeArena = lifetimeArena;
        this.schema = schema;
        this.storeSync = storeSync;
        this.lookupSync = lookupSync;
        this.clearSync = clearSync;
        this.passwordFree = passwordFree;
        this.schemaUnref = schemaUnref;
        this.gErrorFree = gErrorFree;
    }

    public static Optional<LibSecretStore> tryCreate() {
        Arena arena = Arena.ofShared();
        try {
            SymbolLookup libsecret = SymbolLookup.libraryLookup("libsecret-1.so.0", arena);
            SymbolLookup libglib = SymbolLookup.libraryLookup("libglib-2.0.so.0", arena);
            Linker linker = Linker.nativeLinker();

            MethodHandle schemaNew = linker.downcallHandle(
                    libsecret.findOrThrow("secret_schema_new"),
                    FunctionDescriptor.of(
                            ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS
                    ),
                    Linker.Option.firstVariadicArg(2)
            );

            MethodHandle schemaUnref = linker.downcallHandle(
                    libsecret.findOrThrow("secret_schema_unref"),
                    FunctionDescriptor.ofVoid(ValueLayout.ADDRESS)
            );

            MethodHandle storeSync = linker.downcallHandle(
                    libsecret.findOrThrow("secret_password_store_sync"),
                    FunctionDescriptor.of(
                            ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, // schema
                            ValueLayout.ADDRESS, // collection
                            ValueLayout.ADDRESS, // label
                            ValueLayout.ADDRESS, // password
                            ValueLayout.ADDRESS, // cancellable
                            ValueLayout.ADDRESS, // GError**
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS  // NULL sentinel
                    ),
                    Linker.Option.firstVariadicArg(6)
            );

            MethodHandle lookupSync = linker.downcallHandle(
                    libsecret.findOrThrow("secret_password_lookup_sync"),
                    FunctionDescriptor.of(
                            ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, // schema
                            ValueLayout.ADDRESS, // cancellable
                            ValueLayout.ADDRESS, // GError**
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS  // NULL sentinel
                    ),
                    Linker.Option.firstVariadicArg(3)
            );

            MethodHandle clearSync = linker.downcallHandle(
                    libsecret.findOrThrow("secret_password_clear_sync"),
                    FunctionDescriptor.of(
                            ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, // schema
                            ValueLayout.ADDRESS, // cancellable
                            ValueLayout.ADDRESS, // GError**
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS  // NULL sentinel
                    ),
                    Linker.Option.firstVariadicArg(3)
            );

            MethodHandle passwordFree = linker.downcallHandle(
                    libsecret.findOrThrow("secret_password_free"),
                    FunctionDescriptor.ofVoid(ValueLayout.ADDRESS)
            );

            MethodHandle gErrorFree = linker.downcallHandle(
                    libglib.findOrThrow("g_error_free"),
                    FunctionDescriptor.ofVoid(ValueLayout.ADDRESS)
            );

            MemorySegment schema;
            try (Arena tmp = Arena.ofConfined()) {
                schema = (MemorySegment) schemaNew.invokeExact(
                        tmp.allocateFrom(SCHEMA_NAME),
                        SECRET_SCHEMA_NONE,
                        tmp.allocateFrom("application"), SECRET_SCHEMA_ATTRIBUTE_STRING,
                        tmp.allocateFrom("host"), SECRET_SCHEMA_ATTRIBUTE_STRING,
                        tmp.allocateFrom("username"), SECRET_SCHEMA_ATTRIBUTE_STRING,
                        tmp.allocateFrom("secret_type"), SECRET_SCHEMA_ATTRIBUTE_STRING,
                        MemorySegment.NULL
                );
            }

            if (schema.equals(MemorySegment.NULL)) {
                arena.close();
                return Optional.empty();
            }

            LibSecretStore store = new LibSecretStore(
                    arena, schema, storeSync, lookupSync, clearSync, passwordFree, schemaUnref, gErrorFree
            );
            log.info("Initialized Ubuntu GNOME Keyring backend via libsecret-1.so.0");
            return Optional.of(store);
        } catch (Throwable t) {
            arena.close();
            log.warn("libsecret-1.so.0 unavailable; falling back to session-only storage: {}", t.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public synchronized Optional<String> lookup(String host, String username, SecretKey key) {
        try (Arena callArena = Arena.ofConfined()) {
            MemorySegment errPtr = callArena.allocate(ValueLayout.ADDRESS);
            errPtr.set(ValueLayout.ADDRESS, 0, MemorySegment.NULL);

            MemorySegment result = (MemorySegment) lookupSync.invokeExact(
                    schema,
                    MemorySegment.NULL,
                    errPtr,
                    callArena.allocateFrom("application"), callArena.allocateFrom(APP_ID),
                    callArena.allocateFrom("host"), callArena.allocateFrom(normalize(host)),
                    callArena.allocateFrom("username"), callArena.allocateFrom(normalize(username)),
                    callArena.allocateFrom("secret_type"), callArena.allocateFrom(key.id()),
                    MemorySegment.NULL
            );

            checkAndThrowGError("lookup", errPtr);

            if (result.equals(MemorySegment.NULL)) {
                return Optional.empty();
            }
            try {
                String value = result.reinterpret(Long.MAX_VALUE).getString(0);
                return Optional.of(value);
            } finally {
                passwordFree.invokeExact(result);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to lookup secret in Ubuntu Keyring: " + t.getMessage(), t);
        }
    }

    @Override
    public synchronized void store(String host, String username, SecretKey key, String secret) {
        if (secret == null || secret.isEmpty()) {
            delete(host, username, key);
            return;
        }
        try (Arena callArena = Arena.ofConfined()) {
            MemorySegment errPtr = callArena.allocate(ValueLayout.ADDRESS);
            errPtr.set(ValueLayout.ADDRESS, 0, MemorySegment.NULL);

            String normHost = normalize(host);
            String normUser = normalize(username);
            int ok = (int) storeSync.invokeExact(
                    schema,
                    callArena.allocateFrom(COLLECTION_DEFAULT),
                    callArena.allocateFrom(key.labelFor(normHost, normUser)),
                    callArena.allocateFrom(secret),
                    MemorySegment.NULL,
                    errPtr,
                    callArena.allocateFrom("application"), callArena.allocateFrom(APP_ID),
                    callArena.allocateFrom("host"), callArena.allocateFrom(normHost),
                    callArena.allocateFrom("username"), callArena.allocateFrom(normUser),
                    callArena.allocateFrom("secret_type"), callArena.allocateFrom(key.id()),
                    MemorySegment.NULL
            );

            checkAndThrowGError("store", errPtr);
            if (ok == 0) {
                throw new IllegalStateException("Ubuntu Keyring refused to store secret for " + key.id());
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to store secret in Ubuntu Keyring: " + t.getMessage(), t);
        }
    }

    @Override
    public synchronized void delete(String host, String username, SecretKey key) {
        try (Arena callArena = Arena.ofConfined()) {
            MemorySegment errPtr = callArena.allocate(ValueLayout.ADDRESS);
            errPtr.set(ValueLayout.ADDRESS, 0, MemorySegment.NULL);

            int ignored = (int) clearSync.invokeExact(
                    schema,
                    MemorySegment.NULL,
                    errPtr,
                    callArena.allocateFrom("application"), callArena.allocateFrom(APP_ID),
                    callArena.allocateFrom("host"), callArena.allocateFrom(normalize(host)),
                    callArena.allocateFrom("username"), callArena.allocateFrom(normalize(username)),
                    callArena.allocateFrom("secret_type"), callArena.allocateFrom(key.id()),
                    MemorySegment.NULL
            );

            checkAndThrowGError("clear", errPtr);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to clear secret from Ubuntu Keyring: " + t.getMessage(), t);
        }
    }

    private void checkAndThrowGError(String operation, MemorySegment errPtr) throws Throwable {
        MemorySegment gError = errPtr.get(ValueLayout.ADDRESS, 0);
        if (!gError.equals(MemorySegment.NULL)) {
            String message = "Unknown libsecret error";
            try {
                // GError layout on 64-bit Linux: uint32 domain (0), int32 code (4), char* message (8)
                MemorySegment errStruct = gError.reinterpret(16);
                MemorySegment msgPtr = errStruct.get(ValueLayout.ADDRESS, 8);
                if (!msgPtr.equals(MemorySegment.NULL)) {
                    message = msgPtr.reinterpret(Long.MAX_VALUE).getString(0);
                }
            } finally {
                gErrorFree.invokeExact(gError);
            }
            throw new IllegalStateException("libsecret " + operation + " failed: " + message);
        }
    }

    @Override
    public boolean isPersistent() {
        return true;
    }

    @Override
    public String backendName() {
        return "Ubuntu GNOME Keyring (libsecret)";
    }

    @Override
    public synchronized void close() {
        try {
            if (!schema.equals(MemorySegment.NULL)) {
                schemaUnref.invokeExact(schema);
            }
        } catch (Throwable t) {
            log.debug("Ignoring error during secret_schema_unref: {}", t.getMessage());
        } finally {
            if (lifetimeArena.scope().isAlive()) {
                lifetimeArena.close();
            }
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }
}
