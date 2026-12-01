package cn.omix.util.llm;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Resolved immutable description of one configured LLM provider route. */
public record LlmProviderConfig(
        String id,
        String displayName,
        LlmProtocol protocol,
        String baseUrl,
        String apiKeyEnv,
        List<String> models,
        Map<String, String> headers,
        boolean deepseekOfficial,
        boolean builtin
) {
    public LlmProviderConfig {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(protocol, "protocol");
        Objects.requireNonNull(baseUrl, "baseUrl");
        models = models == null ? List.of() : List.copyOf(models);
        headers = headers == null || headers.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    }
}
