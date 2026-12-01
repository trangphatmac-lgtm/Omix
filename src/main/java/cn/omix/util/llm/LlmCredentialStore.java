package cn.omix.util.llm;

import cn.omix.security.SafeStorage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Shared credential store reading and writing {@code $DSH_HOME/.credentials.yaml} in the version-1
 * layout consumed by {@code @deepseek-ai/dsh-credentials-local}, with every {@code refs} secret
 * encrypted on disk using {@link SafeStorage} ({@link SafeStorage.Mode#HEAVY}) and decrypted
 * transparently by both Java and the Harness {@code omix-safe-credentials} plugin.
 *
 * <p>Precedence matches {@code dsh-credentials-local}:
 * <pre>
 *   process environment (read-only) > $DSH_HOME/.credentials.yaml (writable, 0600, SafeStorage) > $DSH_HOME/.env (read-only)
 * </pre>
 */
public final class LlmCredentialStore {
    public static final String FILENAME = ".credentials.yaml";
    private static final Pattern REF_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    private static final Pattern LEGAL_KEY_PATTERN = Pattern.compile("^[\\x21-\\x7E]+$");

    public record Status(String ref, boolean configured, String source, boolean writable) {}

    private final Path credentialsFile;
    private final Path dotenvFile;
    private final Function<String, String> envLookup;

    private LlmYamlFile.FileStamp lastStamp = LlmYamlFile.FileStamp.ABSENT;
    private LlmYamlFile.FileStamp lastDotenvStamp = LlmYamlFile.FileStamp.ABSENT;
    private Map<String, String> fileRefs = Map.of();
    private Map<String, Object> fileRecords = Map.of();
    private Map<String, String> dotenvValues = Map.of();

    public LlmCredentialStore(Path dshHome) {
        this(dshHome, System::getenv);
    }

    public LlmCredentialStore(Path dshHome, Function<String, String> envLookup) {
        Path home = Objects.requireNonNull(dshHome, "dshHome").toAbsolutePath().normalize();
        this.credentialsFile = home.resolve(FILENAME);
        this.dotenvFile = home.resolve(".env");
        this.envLookup = Objects.requireNonNull(envLookup, "envLookup");
        reloadIfChanged();
    }

    public Path file() {
        return credentialsFile;
    }

    /** Reload from disk if mtime or size changed. Returns true when state changed. */
    public synchronized boolean reloadIfChanged() {
        boolean changed = false;
        LlmYamlFile.FileStamp currentStamp = LlmYamlFile.stamp(credentialsFile);
        if (!currentStamp.equals(lastStamp)) {
            loadCredentialsFromDisk(currentStamp);
            changed = true;
        }
        LlmYamlFile.FileStamp currentDotenv = LlmYamlFile.stamp(dotenvFile);
        if (!currentDotenv.equals(lastDotenvStamp)) {
            loadDotenvFromDisk(currentDotenv);
            changed = true;
        }
        return changed;
    }

    public synchronized Optional<String> resolve(String ref) {
        if (!isValidRef(ref)) return Optional.empty();
        reloadIfChanged();
        String inherited = envValue(ref);
        if (inherited != null) return Optional.of(inherited);
        String stored = fileRefs.get(ref);
        if (stored != null && !stored.isEmpty()) return Optional.of(stored);
        String fallback = dotenvValues.get(ref);
        if (fallback != null && !fallback.isEmpty()) return Optional.of(fallback);
        return Optional.empty();
    }

    public synchronized Status describe(String ref) {
        if (!isValidRef(ref)) return new Status(ref == null ? "" : ref, false, "none", false);
        reloadIfChanged();
        if (envValue(ref) != null) return new Status(ref, true, "env", false);
        String stored = fileRefs.get(ref);
        if (stored != null && !stored.isEmpty()) return new Status(ref, true, "file", true);
        String fallback = dotenvValues.get(ref);
        if (fallback != null && !fallback.isEmpty()) return new Status(ref, true, "dotenv", true);
        return new Status(ref, false, "none", true);
    }

    /** Store an API key under {@code ref} in {@code .credentials.yaml} (0600, atomic, locked, SafeStorage-encrypted). */
    public synchronized void set(String ref, String rawValue) {
        validateRef(ref);
        String normalized = normalizeApiKey(rawValue);
        try {
            LlmYamlFile.withFileLock(credentialsFile, () -> {
                ParsedDocument doc = readDocumentUncached();
                doc.plainRefs.put(ref, normalized);
                doc.rawRefs.put(ref, SafeStorage.encrypt(normalized));
                persistDocument(doc);
                return null;
            });
        } catch (IOException error) {
            throw new IllegalStateException("Failed to write credentials store: " + error.getMessage(), error);
        }
    }

    /** Remove {@code ref} from {@code .credentials.yaml}. Returns true if an entry existed. */
    public synchronized boolean unset(String ref) {
        validateRef(ref);
        try {
            return LlmYamlFile.withFileLock(credentialsFile, () -> {
                ParsedDocument doc = readDocumentUncached();
                boolean removed = doc.plainRefs.remove(ref) != null;
                doc.rawRefs.remove(ref);
                if (removed) {
                    persistDocument(doc);
                }
                return removed;
            });
        } catch (IOException error) {
            throw new IllegalStateException("Failed to update credentials store: " + error.getMessage(), error);
        }
    }

    public synchronized Set<String> storedRefs() {
        reloadIfChanged();
        return Set.copyOf(fileRefs.keySet());
    }

    public static boolean isValidRef(String ref) {
        return ref != null && REF_PATTERN.matcher(ref).matches();
    }

    public static String validateRef(String ref) {
        if (!isValidRef(ref)) {
            throw new IllegalArgumentException("Invalid credential reference '" + ref + "': must match [A-Za-z_][A-Za-z0-9_]*.");
        }
        return ref;
    }

    public static String normalizeApiKey(String rawValue) {
        if (rawValue == null) {
            throw new IllegalArgumentException("API key cannot be empty.");
        }
        String trimmed = rawValue.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("API key cannot be empty.");
        }
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2)
                || (trimmed.startsWith("'") && trimmed.endsWith("'") && trimmed.length() >= 2)) {
            throw new IllegalArgumentException("API key must not be wrapped in quotes.");
        }
        if (!LEGAL_KEY_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("API key must contain only printable ASCII characters without spaces.");
        }
        return trimmed;
    }

    private String envValue(String ref) {
        String value = envLookup.apply(ref);
        return value != null && !value.isEmpty() ? value : null;
    }

    private void loadCredentialsFromDisk(LlmYamlFile.FileStamp stamp) {
        lastStamp = stamp;
        if (!stamp.exists()) {
            fileRefs = Map.of();
            fileRecords = Map.of();
            return;
        }
        try {
            ParsedDocument doc = readDocumentUncached();
            fileRefs = Collections.unmodifiableMap(doc.plainRefs);
            fileRecords = Collections.unmodifiableMap(doc.records);
            if (doc.needsEncryptionMigration) {
                migrateUnencryptedRefs();
            }
        } catch (IOException ignored) {
            // Keep last good snapshot on transient external parse errors, matching dsh-credentials-local.
        }
    }

    private void migrateUnencryptedRefs() {
        try {
            LlmYamlFile.withFileLock(credentialsFile, () -> {
                ParsedDocument fresh = readDocumentUncached();
                if (fresh.needsEncryptionMigration) {
                    persistDocument(fresh);
                }
                return null;
            });
        } catch (IOException ignored) {
            // Non-fatal; plaintext values are already loaded in memory and will migrate on next write.
        }
    }

    private void loadDotenvFromDisk(LlmYamlFile.FileStamp stamp) {
        lastDotenvStamp = stamp;
        if (!stamp.exists()) {
            dotenvValues = Map.of();
            return;
        }
        try {
            Map<String, String> parsed = new LinkedHashMap<>();
            for (String rawLine : Files.readAllLines(dotenvFile, StandardCharsets.UTF_8)) {
                String line = rawLine.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (line.startsWith("export ")) line = line.substring("export ".length()).trim();
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                if (!isValidRef(key)) continue;
                String val = line.substring(eq + 1).trim();
                if ((val.startsWith("\"") && val.endsWith("\"") && val.length() >= 2)
                        || (val.startsWith("'") && val.endsWith("'") && val.length() >= 2)) {
                    val = val.substring(1, val.length() - 1);
                }
                if (!val.isEmpty()) parsed.put(key, val);
            }
            dotenvValues = Collections.unmodifiableMap(parsed);
        } catch (IOException ignored) {
            dotenvValues = Map.of();
        }
    }

    private record ParsedDocument(
            Map<String, String> plainRefs,
            Map<String, String> rawRefs,
            Map<String, Object> records,
            boolean needsEncryptionMigration
    ) {}

    private ParsedDocument readDocumentUncached() throws IOException {
        Map<String, Object> root = LlmYamlFile.readMap(credentialsFile);
        Map<String, String> plainRefs = new LinkedHashMap<>();
        Map<String, String> rawRefs = new LinkedHashMap<>();
        Map<String, Object> records = new LinkedHashMap<>();
        boolean needsMigration = false;
        if (root.isEmpty()) return new ParsedDocument(plainRefs, rawRefs, records, false);

        if (!root.containsKey("version")) {
            // Support pre-release flat layout gracefully, upgrading on next write.
            needsMigration = true;
            for (Map.Entry<String, Object> entry : root.entrySet()) {
                if (isValidRef(entry.getKey()) && entry.getValue() instanceof String stored && !stored.isEmpty()) {
                    addDecodedRef(entry.getKey(), stored, plainRefs, rawRefs);
                }
            }
            return new ParsedDocument(plainRefs, rawRefs, records, !plainRefs.isEmpty());
        }

        Object rawRefsObj = root.get("refs");
        if (rawRefsObj instanceof Map<?, ?> refMap) {
            for (Map.Entry<?, ?> entry : refMap.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (isValidRef(key) && entry.getValue() instanceof String stored && !stored.isEmpty()) {
                    if (addDecodedRef(key, stored, plainRefs, rawRefs)) {
                        needsMigration = true;
                    }
                }
            }
        }
        Object rawRecords = root.get("records");
        if (rawRecords instanceof Map<?, ?> recordMap) {
            for (Map.Entry<?, ?> entry : recordMap.entrySet()) {
                records.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        return new ParsedDocument(plainRefs, rawRefs, records, needsMigration);
    }

    /** Decode one stored ref entry. Returns true if the stored representation needs upgrade to SafeStorage HEAVY. */
    private static boolean addDecodedRef(
            String key,
            String stored,
            Map<String, String> plainRefs,
            Map<String, String> rawRefs
    ) {
        String plain = SafeStorage.decrypt(stored);
        if (plain == null || plain.isEmpty()) return false;
        plainRefs.put(key, plain);
        boolean needsUpgrade = !SafeStorage.isEncrypted(stored)
                || SafeStorage.hasLegacyHeader(stored)
                || SafeStorage.modeOf(stored).orElse(null) != SafeStorage.Mode.HEAVY;
        rawRefs.put(key, needsUpgrade ? SafeStorage.encrypt(plain) : stored);
        return needsUpgrade;
    }

    private void persistDocument(ParsedDocument doc) throws IOException {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("version", 1);
        if (!doc.plainRefs.isEmpty()) {
            Map<String, String> encryptedRefs = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : doc.plainRefs.entrySet()) {
                String existingCipher = doc.rawRefs.get(entry.getKey());
                if (existingCipher != null && SafeStorage.modeOf(existingCipher).orElse(null) == SafeStorage.Mode.HEAVY
                        && !SafeStorage.hasLegacyHeader(existingCipher)) {
                    encryptedRefs.put(entry.getKey(), existingCipher);
                } else {
                    encryptedRefs.put(entry.getKey(), SafeStorage.encrypt(entry.getValue()));
                }
            }
            output.put("refs", encryptedRefs);
        }
        if (!doc.records.isEmpty()) {
            output.put("records", new LinkedHashMap<>(doc.records));
        }
        LlmYamlFile.writeAtomic(credentialsFile, LlmYamlFile.dumpMap(output), true);
        fileRefs = Collections.unmodifiableMap(new LinkedHashMap<>(doc.plainRefs));
        fileRecords = Collections.unmodifiableMap(new LinkedHashMap<>(doc.records));
        lastStamp = LlmYamlFile.stamp(credentialsFile);
    }
}
