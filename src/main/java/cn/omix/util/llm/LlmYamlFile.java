package cn.omix.util.llm;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.security.SecureRandom;
import java.util.*;

/**
 * Atomic, cross-process locked YAML file I/O compatible with {@code @deepseek-ai/dsh-atomic-write}.
 * Uses {@code <file>.lock} exclusive-create sibling locks and {@code <file>.<hex>.tmp} atomic renames
 * so Java and DeepSeek Harness can safely share {@code settings.yaml} and {@code .credentials.yaml}.
 */
final class LlmYamlFile {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<PosixFilePermission> OWNER_ONLY_FILE = EnumSet.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE
    );
    private static final Set<PosixFilePermission> OWNER_ONLY_DIR = EnumSet.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE
    );
    private static final long LOCK_WAIT_MS = 5_000L;
    private static final long LOCK_RETRY_INITIAL_MS = 20L;
    private static final long LOCK_RETRY_MAX_MS = 200L;

    record FileStamp(boolean exists, long lastModifiedMillis, long size) {
        static final FileStamp ABSENT = new FileStamp(false, -1L, -1L);
    }

    @FunctionalInterface
    interface CheckedSupplier<T> {
        T get() throws IOException;
    }

    private LlmYamlFile() {}

    static FileStamp stamp(Path file) {
        try {
            BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
            if (!attrs.isRegularFile()) return FileStamp.ABSENT;
            return new FileStamp(true, attrs.lastModifiedTime().toMillis(), attrs.size());
        } catch (IOException ignored) {
            return FileStamp.ABSENT;
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> readMap(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return new LinkedHashMap<>();
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.isBlank()) return new LinkedHashMap<>();
        Object loaded = newSafeYaml().load(text);
        if (loaded == null) return new LinkedHashMap<>();
        if (!(loaded instanceof Map<?, ?> raw)) {
            throw new IOException("Expected YAML mapping in " + file.getFileName());
        }
        return normalizeMap((Map<Object, Object>) raw);
    }

    static String dumpMap(Map<String, Object> map) {
        if (map == null || map.isEmpty()) return "{}\n";
        String rendered = newSafeYaml().dump(map);
        return rendered.endsWith("\n") ? rendered : rendered + "\n";
    }

    static void writeAtomic(Path file, String content, boolean ownerOnly) throws IOException {
        Path parent = file.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
            if (ownerOnly) {
                trySetPermissions(parent, OWNER_ONLY_DIR);
            }
        }
        byte[] suffixBytes = new byte[6];
        RANDOM.nextBytes(suffixBytes);
        Path temp = file.resolveSibling(file.getFileName() + "." + HexFormat.of().formatHex(suffixBytes) + ".tmp");
        try {
            Files.writeString(temp, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            if (ownerOnly) {
                trySetPermissions(temp, OWNER_ONLY_FILE);
            }
            moveAtomicWithRetry(temp, file);
        } catch (IOException | RuntimeException error) {
            try { Files.deleteIfExists(temp); } catch (IOException ignored) {}
            throw error;
        }
    }

    static <T> T withFileLock(Path file, CheckedSupplier<T> operation) throws IOException {
        Path parent = file.toAbsolutePath().normalize().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path lock = file.resolveSibling(file.getFileName() + ".lock");
        long deadline = System.currentTimeMillis() + LOCK_WAIT_MS;
        long delay = LOCK_RETRY_INITIAL_MS;
        String payload = ProcessHandle.current().pid() + "\n";
        for (;;) {
            try {
                Files.writeString(lock, payload, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                trySetPermissions(lock, OWNER_ONLY_FILE);
                break;
            } catch (FileAlreadyExistsException contended) {
                if (System.currentTimeMillis() >= deadline) {
                    throw new IOException("Timed out waiting for lock file: " + lock.getFileName(), contended);
                }
            } catch (AccessDeniedException maybeContended) {
                if (!Files.exists(lock) || System.currentTimeMillis() >= deadline) {
                    throw maybeContended;
                }
            }
            try {
                Thread.sleep(delay);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted waiting for lock file: " + lock.getFileName(), interrupted);
            }
            delay = Math.min(delay * 2, LOCK_RETRY_MAX_MS);
        }
        try {
            return operation.get();
        } finally {
            try { Files.deleteIfExists(lock); } catch (IOException ignored) {}
        }
    }

    private static void moveAtomicWithRetry(Path temp, Path target) throws IOException {
        long delay = 20L;
        for (int attempt = 0; ; attempt++) {
            try {
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            } catch (FileSystemException transientError) {
                if (attempt >= 8) throw transientError;
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted during atomic rename", interrupted);
                }
                delay = Math.min(delay * 2, 200L);
            }
        }
    }

    private static void trySetPermissions(Path path, Set<PosixFilePermission> permissions) {
        try {
            Files.setPosixFilePermissions(path, permissions);
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX filesystems (e.g., Windows) do not support POSIX permission bits.
        }
    }

    private static Yaml newSafeYaml() {
        LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        loaderOptions.setMaxAliasesForCollections(50);
        loaderOptions.setCodePointLimit(2 * 1024 * 1024);

        DumperOptions dumperOptions = new DumperOptions();
        dumperOptions.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        dumperOptions.setPrettyFlow(true);
        dumperOptions.setIndent(2);
        dumperOptions.setWidth(120);
        dumperOptions.setAllowUnicode(true);
        dumperOptions.setSplitLines(false);

        Representer representer = new Representer(dumperOptions);
        return new Yaml(new SafeConstructor(loaderOptions), representer, dumperOptions, loaderOptions);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> normalizeMap(Map<Object, Object> raw) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<Object, Object> entry : raw.entrySet()) {
            if (entry.getKey() == null) continue;
            result.put(String.valueOf(entry.getKey()), normalizeValue(entry.getValue()));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Object normalizeValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return normalizeMap((Map<Object, Object>) map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) copy.add(normalizeValue(item));
            return copy;
        }
        return value;
    }
}
