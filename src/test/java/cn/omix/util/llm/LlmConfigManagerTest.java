package cn.omix.util.llm;

import cn.omix.security.SafeStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LlmConfigManagerTest {

    @Test
    void exposesDefaultDeepSeekOfficialAndPersistsSafeStorageEncryptedOwnerOnlyCredentials(@TempDir Path home) throws Exception {
        LlmConfigManager manager = new LlmConfigManager(home, key -> null);
        var ds = manager.provider("deepseek-official").orElseThrow();
        assertEquals(LlmProtocol.ANTHROPIC_MESSAGES, ds.protocol());
        assertEquals(LlmBuiltinProviders.DEEPSEEK_MESSAGES_BASE_URL, ds.baseUrl());
        assertEquals("DEEPSEEK_API_KEY", ds.apiKeyEnv());
        assertFalse(manager.hasApiKey("deepseek-official"));

        var status = manager.setApiKey("deepseek-official", "sk-live-test-123");
        assertTrue(status.configured());
        assertEquals("file", status.source());
        assertTrue(manager.hasApiKey("deepseek-official"));
        assertEquals("sk-live-test-123", manager.resolveApiKey(ds).orElseThrow());

        Path credFile = home.resolve(".credentials.yaml");
        assertTrue(Files.isRegularFile(credFile));
        String yaml = Files.readString(credFile, StandardCharsets.UTF_8);
        assertTrue(yaml.contains("version: 1"));
        assertTrue(yaml.contains("DEEPSEEK_API_KEY:"));
        assertFalse(yaml.contains("sk-live-test-123"), "Plaintext API key must not appear on disk");

        @SuppressWarnings("unchecked")
        Map<String, Object> refs = (Map<String, Object>) LlmYamlFile.readMap(credFile).get("refs");
        String storedCipher = (String) refs.get("DEEPSEEK_API_KEY");
        assertEquals(SafeStorage.Mode.HEAVY, SafeStorage.modeOf(storedCipher).orElseThrow());
        assertEquals("sk-live-test-123", SafeStorage.decrypt(storedCipher));

        try {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(credFile);
            assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), perms);
        } catch (UnsupportedOperationException ignored) {
            // Windows non-POSIX filesystem
        }

        assertTrue(manager.clearApiKey("deepseek-official"));
        assertFalse(manager.hasApiKey("deepseek-official"));
    }

    @Test
    void registersBuiltinPiAiProviderOnSetApiKeyAndPreservesUnrelatedYamlSections(@TempDir Path home) throws Exception {
        Files.writeString(home.resolve("settings.yaml"), """
                ui-onboarding:
                  welcomeNoticeVersion: 2
                agent-default-model:
                  provider: deepseek-official
                  model: deepseek-flash
                """, StandardCharsets.UTF_8);
        Files.writeString(home.resolve(".credentials.yaml"), """
                version: 1
                records:
                  llm-pi-ai/codex:
                    kind: grant
                    payload:
                      token: keep-me
                """, StandardCharsets.UTF_8);

        LlmConfigManager manager = new LlmConfigManager(home, key -> null);
        manager.setApiKey("openai", "sk-openai-xyz");

        var openai = manager.provider("openai").orElseThrow();
        assertEquals(LlmProtocol.OPENAI_RESPONSES, openai.protocol());
        assertEquals("https://api.openai.com/v1", openai.baseUrl());
        assertEquals("OPENAI_API_KEY", openai.apiKeyEnv());
        assertEquals("sk-openai-xyz", manager.resolveApiKey(openai).orElseThrow());

        String settingsYaml = Files.readString(home.resolve("settings.yaml"), StandardCharsets.UTF_8);
        assertTrue(settingsYaml.contains("welcomeNoticeVersion: 2"));
        assertTrue(settingsYaml.contains("agent-default-model:"));
        assertTrue(settingsYaml.contains("OPENAI_API_KEY"));

        String credsYaml = Files.readString(home.resolve(".credentials.yaml"), StandardCharsets.UTF_8);
        assertTrue(credsYaml.contains("keep-me"));
        assertTrue(credsYaml.contains("OPENAI_API_KEY:"));
        assertFalse(credsYaml.contains("sk-openai-xyz"));
    }

    @Test
    void hotReloadsExternalDshEditsAndMigratesPlaintextCredentialsToSafeStorage(@TempDir Path home) throws Exception {
        LlmConfigManager manager = new LlmConfigManager(home, key -> null);
        long initialRev = manager.revision();
        assertTrue(manager.provider("custom-gw").isEmpty());

        // Simulate Harness Web UI writing encrypted credentials externally
        String encryptedFromDsh = SafeStorage.encrypt("sk-from-dsh");
        Files.writeString(home.resolve("settings.yaml"), """
                llm-pi-ai:
                  providers:
                    custom-gw:
                      displayName: Custom Gateway
                      api: openai-completions
                      baseURL: https://gateway.example.com/v1
                      apiKeyEnv: CUSTOM_GW_API_KEY
                      models:
                        - id: fast-model
                """, StandardCharsets.UTF_8);
        Files.writeString(home.resolve(".credentials.yaml"), """
                version: 1
                refs:
                  CUSTOM_GW_API_KEY: %s
                  LEGACY_PLAIN_KEY: sk-legacy-plain
                """.formatted(encryptedFromDsh), StandardCharsets.UTF_8);

        assertTrue(manager.revision() > initialRev);
        var gw = manager.provider("custom-gw").orElseThrow();
        assertEquals("Custom Gateway", gw.displayName());
        assertEquals(LlmProtocol.OPENAI_COMPLETIONS, gw.protocol());
        assertEquals("https://gateway.example.com/v1", gw.baseUrl());
        assertEquals(List.of("fast-model"), gw.models());
        assertEquals("sk-from-dsh", manager.resolveApiKey(gw).orElseThrow());
        assertEquals("sk-legacy-plain", manager.credentials().resolve("LEGACY_PLAIN_KEY").orElseThrow());

        // Plaintext entry should be auto-migrated to SafeStorage HEAVY while keeping already-encrypted entries intact
        String migratedYaml = Files.readString(home.resolve(".credentials.yaml"), StandardCharsets.UTF_8);
        assertFalse(migratedYaml.contains("sk-legacy-plain"));
        assertTrue(migratedYaml.contains(encryptedFromDsh));
    }

    @Test
    void respectsCredentialPrecedenceEnvOverFileOverDotenv(@TempDir Path home) throws Exception {
        Map<String, String> env = new HashMap<>();
        Files.writeString(home.resolve(".env"), "DEEPSEEK_API_KEY=from-dotenv\n", StandardCharsets.UTF_8);

        LlmConfigManager manager = new LlmConfigManager(home, env::get);
        var ds = manager.provider("deepseek-official").orElseThrow();
        assertEquals("from-dotenv", manager.resolveApiKey(ds).orElseThrow());
        assertEquals("dotenv", manager.describeApiKey("deepseek-official").source());

        manager.setApiKey("deepseek-official", "from-file");
        assertEquals("from-file", manager.resolveApiKey(ds).orElseThrow());
        assertEquals("file", manager.describeApiKey("deepseek-official").source());

        env.put("DEEPSEEK_API_KEY", "from-env");
        assertEquals("from-env", manager.resolveApiKey(ds).orElseThrow());
        assertEquals("env", manager.describeApiKey("deepseek-official").source());
        assertFalse(manager.describeApiKey("deepseek-official").writable());
    }

    @Test
    void managesCustomProvidersBaseUrlsAndModelsSafely(@TempDir Path home) {
        LlmConfigManager manager = new LlmConfigManager(home, key -> null);

        assertThrows(IllegalArgumentException.class,
                () -> manager.setApiKey("unregistered-custom", "sk-123"));
        assertThrows(IllegalArgumentException.class,
                () -> manager.addOrUpdateProvider("my-custom", "https://api.example.com/v1", LlmProtocol.OPENAI_COMPLETIONS, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> manager.addOrUpdateProvider("my-custom", "https://api.example.com/v1", LlmProtocol.GOOGLE_GENERATIVE_AI, List.of("m1")));
        assertThrows(IllegalArgumentException.class,
                () -> manager.setApiKey("deepseek-official", "\"quoted-key\""));

        var added = manager.addOrUpdateProvider("my-custom", "https://api.example.com/v1/", LlmProtocol.OPENAI_COMPLETIONS, List.of("model-a"));
        assertEquals("https://api.example.com/v1", added.baseUrl());
        assertEquals(List.of("model-a"), added.models());

        manager.setApiKey("my-custom", "sk-custom-key");
        assertEquals("MY_CUSTOM_API_KEY", manager.provider("my-custom").orElseThrow().apiKeyEnv());
        assertTrue(manager.hasApiKey("my-custom"));

        assertEquals(List.of("model-a", "model-b"), manager.addModel("my-custom", "model-b"));
        assertTrue(manager.removeModel("my-custom", "model-a"));
        assertThrows(IllegalArgumentException.class, () -> manager.removeModel("my-custom", "model-b"));

        manager.setBaseUrl("deepseek-official", "https://proxy.example.com/anthropic/");
        assertEquals("https://proxy.example.com/anthropic", manager.provider("deepseek-official").orElseThrow().baseUrl());
        manager.setBaseUrl("deepseek-official", null);
        assertEquals(LlmBuiltinProviders.DEEPSEEK_MESSAGES_BASE_URL, manager.provider("deepseek-official").orElseThrow().baseUrl());

        assertThrows(IllegalArgumentException.class, () -> manager.removeProvider("deepseek-official"));
        assertTrue(manager.removeProvider("my-custom"));
        assertTrue(manager.provider("my-custom").isEmpty());
        assertFalse(manager.credentials().describe("MY_CUSTOM_API_KEY").configured());
    }
}
