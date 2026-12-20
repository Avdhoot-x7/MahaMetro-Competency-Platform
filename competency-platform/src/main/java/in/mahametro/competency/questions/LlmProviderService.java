package in.mahametro.competency.questions;

import in.mahametro.competency.core.AuditService;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Unified Bring-Your-Own-Key (BYOK) LLM client & encrypted credential manager.
 * Supports Anthropic Claude, Google Gemini, OpenAI, OpenRouter, Groq, Custom OpenAI-compatible
 * endpoints (Azure/Ollama/vLLM), and the built-in deterministic SOP engine.
 */
@Service
public class LlmProviderService {

    public record ProviderSpec(
            String id,
            String displayName,
            String defaultModel,
            List<String> suggestedModels,
            String defaultEndpoint,
            boolean requiresKey
    ) {}

    public record ConnectionCheckResult(
            boolean ok,
            String provider,
            String model,
            long latencyMs,
            String message
    ) {}

    public static final List<ProviderSpec> PROVIDERS = List.of(
            new ProviderSpec("builtin", "Built-in Metro Adaptive Engine (Offline / Zero Key)",
                    "mahametro-adaptive-v3", List.of("mahametro-adaptive-v3"), "", false),
            new ProviderSpec("claude", "Anthropic Claude (Messages API)",
                    "claude-sonnet-4-20250514",
                    List.of("claude-sonnet-4-20250514", "claude-3-7-sonnet-20250219", "claude-3-5-sonnet-latest", "claude-3-5-haiku-latest"),
                    "https://api.anthropic.com/v1/messages", true),
            new ProviderSpec("gemini", "Google Gemini (Generative Language API)",
                    "gemini-2.5-flash",
                    List.of("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
                    "https://generativelanguage.googleapis.com/v1beta/models/", true),
            new ProviderSpec("openai", "OpenAI (GPT / Reasoning Models)",
                    "gpt-4o",
                    List.of("gpt-4o", "gpt-4.1", "gpt-4o-mini", "o3-mini"),
                    "https://api.openai.com/v1/chat/completions", true),
            new ProviderSpec("openrouter", "OpenRouter (Multi-Model Gateway)",
                    "anthropic/claude-3.5-sonnet",
                    List.of("anthropic/claude-3.5-sonnet", "google/gemini-2.5-pro", "openai/gpt-4o"),
                    "https://openrouter.ai/api/v1/chat/completions", true),
            new ProviderSpec("groq", "Groq Cloud (Fast Inference)",
                    "llama-3.3-70b-versatile",
                    List.of("llama-3.3-70b-versatile", "mixtral-8x7b-32768"),
                    "https://api.groq.com/openai/v1/chat/completions", true),
            new ProviderSpec("embedding", "Embeddings for the duplicate check (Gemini or OpenAI embedding key)",
                    "text-embedding-004",
                    List.of("text-embedding-004", "gemini-embedding-001", "text-embedding-3-small", "text-embedding-3-large"),
                    "https://generativelanguage.googleapis.com/v1beta/models/", true),
            new ProviderSpec("custom", "Custom OpenAI-Compatible Endpoint (Ollama / Azure / vLLM)",
                    "llama3.1",
                    List.of("llama3.1", "qwen2.5", "mistral"),
                    "http://localhost:11434/v1/chat/completions", false)
    );

    private static final Logger log = LoggerFactory.getLogger(LlmProviderService.class);
    private static final String DEFAULT_DEV_BYOK_SECRET = "MahaMetro-CoE-BYOK-Key-2026-Local";
    private static final Pattern SAFE_MODEL_NAME = Pattern.compile("^[a-zA-Z0-9._:/-]{1,120}$");
    private static final Map<String, Set<String>> ALLOWED_VENDOR_HOSTS = Map.of(
            "claude", Set.of("api.anthropic.com"),
            "gemini", Set.of("generativelanguage.googleapis.com"),
            "openai", Set.of("api.openai.com"),
            "openrouter", Set.of("openrouter.ai"),
            "groq", Set.of("api.groq.com"),
            "embedding", Set.of("generativelanguage.googleapis.com", "api.openai.com")
    );

    private final AiProviderConfigRepository configRepository;
    private final AuditService audit;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(12))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final SecretKeySpec aesKey;
    private final SecureRandom secureRandom = new SecureRandom();
    private final boolean allowPrivateEndpoints;

    public LlmProviderService(AiProviderConfigRepository configRepository,
                              AuditService audit,
                              @Value("${app.ai.secret:MahaMetro-CoE-BYOK-Key-2026-Local}") String secret,
                              @Value("${app.ai.allow-private-endpoints:false}") boolean allowPrivateEndpoints) {
        this.configRepository = configRepository;
        this.audit = audit;
        this.allowPrivateEndpoints = allowPrivateEndpoints;
        if (DEFAULT_DEV_BYOK_SECRET.equals(secret)) {
            log.warn("BYOK key encryption uses built-in fallback secret; configure APP_AI_SECRET environment property in production.");
        }
        this.aesKey = deriveKey(secret);
    }

    public List<ProviderSpec> getProviders() {
        return PROVIDERS;
    }

    public ProviderSpec findProvider(String id) {
        if (id == null) return PROVIDERS.get(0);
        return PROVIDERS.stream()
                .filter(p -> p.id().equalsIgnoreCase(id.trim()))
                .findFirst()
                .orElse(PROVIDERS.get(0));
    }

    public List<AiProviderConfig> listConfigsForOwner(String ownerEmpId) {
        return configRepository.findByOwnerEmpIdOrderByProviderAsc(ownerEmpId);
    }

    @Transactional
    public AiProviderConfig saveProviderConfig(String ownerEmpId, String provider, String modelName,
                                                 String apiEndpoint, String rawKey) {
        ProviderSpec spec = findProvider(provider);
        String resolvedModel = (modelName != null && !modelName.isBlank()) ? modelName.trim() : spec.defaultModel();
        validateModelName(resolvedModel);

        String resolvedEndpoint = (apiEndpoint != null && !apiEndpoint.isBlank())
                ? apiEndpoint.trim()
                : spec.defaultEndpoint();
        if (!"builtin".equals(spec.id())) {
            validateEndpointUri(spec.id(), resolvedEndpoint);
        }

        AiProviderConfig cfg = configRepository.findByOwnerEmpIdAndProvider(ownerEmpId, spec.id())
                .orElseGet(() -> new AiProviderConfig(ownerEmpId, spec.id()));

        if (spec.requiresKey() && (rawKey == null || rawKey.isBlank()) && (cfg.getEncryptedKey() == null || cfg.getEncryptedKey().isBlank())) {
            throw new IllegalArgumentException("API key is required for " + spec.displayName() + ".");
        }

        cfg.setModelName(resolvedModel);
        cfg.setApiEndpoint(resolvedEndpoint);

        if (rawKey != null && !rawKey.isBlank()) {
            String trimmed = rawKey.trim();
            cfg.setEncryptedKey(encrypt(trimmed));
            cfg.setKeyHint(trimmed.length() > 6
                    ? trimmed.substring(0, 3) + "..." + trimmed.substring(trimmed.length() - 4)
                    : "****");
        }
        cfg.setActive(true);
        cfg = configRepository.save(cfg);
        audit.record(ownerEmpId, "ai_provider_configured", "ai_provider_config", cfg.getId(),
                "provider=" + spec.id() + " model=" + cfg.getModelName());
        return cfg;
    }

    @Transactional
    public void deleteConfig(String ownerEmpId, String provider) {
        configRepository.findByOwnerEmpIdAndProvider(ownerEmpId, provider).ifPresent(cfg -> {
            configRepository.delete(cfg);
            audit.record(ownerEmpId, "ai_provider_removed", "ai_provider_config", cfg.getId(), provider);
        });
    }

    public ConnectionCheckResult testConnection(String ownerEmpId, String provider, String rawKeyOverride,
                                                String modelOverride, String endpointOverride) {
        ProviderSpec spec = findProvider(provider);
        if ("builtin".equals(spec.id())) {
            return new ConnectionCheckResult(true, "builtin", spec.defaultModel(), 1L,
                    "Built-in Metro Adaptive SOP Synthesizer is active and ready offline.");
        }

        long t0 = System.currentTimeMillis();
        try {
            String model = resolveModel(ownerEmpId, spec.id(), modelOverride);
            validateModelName(model);
            String endpoint = resolveEndpoint(ownerEmpId, spec.id(), endpointOverride);
            boolean endpointOverridden = isEndpointOverridden(ownerEmpId, spec, endpointOverride);
            URI validatedUri = validateEndpointUri(spec.id(), endpoint);

            String resolvedKey = resolveKey(ownerEmpId, spec.id(), rawKeyOverride, endpointOverridden);
            if (spec.requiresKey() && (resolvedKey == null || resolvedKey.isBlank())) {
                return new ConnectionCheckResult(false, spec.id(), model, System.currentTimeMillis() - t0,
                        "No API key provided or saved for " + spec.displayName() + ".");
            }

            if ("embedding".equals(spec.id())) {
                double[] v = callEmbedding(resolvedKey, model, validatedUri, "Train door fault at station platform");
                long ms = System.currentTimeMillis() - t0;
                return new ConnectionCheckResult(true, spec.id(), model, ms,
                        "Embedding key works: " + v.length + " numbers per text, " + ms + " ms.");
            }
            String text = callRemoteProvider(spec.id(), resolvedKey, model, validatedUri,
                    "Respond concisely with JSON only.",
                    "Return exact JSON: {\"status\":\"ok\",\"engine\":\"" + spec.id() + "\"}", 64, 0.2);

            long ms = System.currentTimeMillis() - t0;
            return new ConnectionCheckResult(true, spec.id(), model, ms,
                    "Connected cleanly in " + ms + " ms (" + shorten(text, 80) + ").");
        } catch (Exception ex) {
            long ms = System.currentTimeMillis() - t0;
            log.warn("BYOK connection check failed for provider={} user={}: {}", spec.id(), ownerEmpId, ex.getMessage());
            String safeErr = ex instanceof IllegalArgumentException
                    ? ex.getMessage()
                    : "Unable to connect to provider (" + shorten(ex.getClass().getSimpleName(), 40) + ").";
            return new ConnectionCheckResult(false, spec.id(), modelOverride == null ? "" : modelOverride, ms,
                    "Connection check failed: " + safeErr);
        }
    }

    /**
     * Calls the configured external BYOK provider and extracts a parsed JsonNode (array or object).
     */
    public JsonNode generateStructuredJson(String ownerEmpId, String provider, String rawKeyOverride,
                                           String modelOverride, String endpointOverride,
                                           String systemPrompt, String userPrompt) throws Exception {
        return generateStructuredJson(ownerEmpId, provider, rawKeyOverride, modelOverride, endpointOverride,
                systemPrompt, userPrompt, 0.3);
    }

    /**
     * Calls the configured external BYOK provider with explicit temperature and extracts parsed JSON.
     */
    public JsonNode generateStructuredJson(String ownerEmpId, String provider, String rawKeyOverride,
                                           String modelOverride, String endpointOverride,
                                           String systemPrompt, String userPrompt, double temperature) throws Exception {
        ProviderSpec spec = findProvider(provider);
        String model = resolveModel(ownerEmpId, spec.id(), modelOverride);
        validateModelName(model);
        String endpoint = resolveEndpoint(ownerEmpId, spec.id(), endpointOverride);
        boolean endpointOverridden = isEndpointOverridden(ownerEmpId, spec, endpointOverride);
        URI validatedUri = validateEndpointUri(spec.id(), endpoint);

        String resolvedKey = resolveKey(ownerEmpId, spec.id(), rawKeyOverride, endpointOverridden);
        if (spec.requiresKey() && (resolvedKey == null || resolvedKey.isBlank())) {
            throw new IllegalStateException("API key is required for " + spec.displayName()
                    + ". Enter a key above or save one under Provider Keys.");
        }

        String rawText = callRemoteProvider(spec.id(), resolvedKey, model, validatedUri, systemPrompt, userPrompt, 4096, temperature);
        String jsonClean = extractJsonPayload(rawText);
        return mapper.readTree(jsonClean);
    }

    /**
     * Calls the configured external BYOK provider returning raw text (used e.g. for Marathi back-translation QC).
     */
    public String generateText(String ownerEmpId, String provider, String rawKeyOverride,
                               String modelOverride, String endpointOverride,
                               String systemPrompt, String userPrompt, double temperature) throws Exception {
        ProviderSpec spec = findProvider(provider);
        String model = resolveModel(ownerEmpId, spec.id(), modelOverride);
        validateModelName(model);
        String endpoint = resolveEndpoint(ownerEmpId, spec.id(), endpointOverride);
        boolean endpointOverridden = isEndpointOverridden(ownerEmpId, spec, endpointOverride);
        URI validatedUri = validateEndpointUri(spec.id(), endpoint);

        String resolvedKey = resolveKey(ownerEmpId, spec.id(), rawKeyOverride, endpointOverridden);
        if (spec.requiresKey() && (resolvedKey == null || resolvedKey.isBlank())) {
            throw new IllegalStateException("API key is required for " + spec.displayName());
        }
        return callRemoteProvider(spec.id(), resolvedKey, model, validatedUri, systemPrompt, userPrompt, 1024, temperature);
    }

    private String callRemoteProvider(String providerId, String apiKey, String model, URI validatedEndpointUri,
                                      String systemPrompt, String userPrompt, int maxTokens, double temperature) throws Exception {
        double safeTemp = Math.max(0.0, Math.min(1.0, temperature));
        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .timeout(Duration.ofSeconds(45))
                .header("Content-Type", "application/json; charset=UTF-8");

        String bodyJson;
        if ("claude".equals(providerId)) {
            reqBuilder.uri(validatedEndpointUri)
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01");

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("max_tokens", maxTokens);
            payload.put("temperature", safeTemp);
            payload.put("system", systemPrompt);
            payload.put("messages", List.of(Map.of("role", "user", "content", userPrompt)));
            bodyJson = mapper.writeValueAsString(payload);

            HttpResponse<String> resp = httpClient.send(reqBuilder.POST(HttpRequest.BodyPublishers.ofString(bodyJson)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("Claude HTTP " + resp.statusCode() + ": " + shorten(resp.body(), 240));
            }
            JsonNode root = mapper.readTree(resp.body());
            JsonNode content = root.path("content");
            if (content.isArray()) {
                for (JsonNode item : content.values()) {
                    if ("text".equals(item.path("type").asString(""))) {
                        return item.path("text").asString("");
                    }
                }
            }
            return resp.body();

        } else if ("gemini".equals(providerId)) {
            String base = validatedEndpointUri.toString();
            if (!base.endsWith("/")) base += "/";
            String encodedModel = URLEncoder.encode(model, StandardCharsets.UTF_8).replace("+", "%20");
            URI geminiUri = validateEndpointUri(providerId, base + encodedModel + ":generateContent");
            reqBuilder.uri(geminiUri);
            if (apiKey != null && !apiKey.isBlank()) {
                reqBuilder.header("x-goog-api-key", apiKey);
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))));
            payload.put("contents", List.of(Map.of("parts", List.of(Map.of("text", userPrompt)))));
            payload.put("generationConfig", Map.of(
                    "temperature", safeTemp,
                    "responseMimeType", "application/json",
                    "maxOutputTokens", maxTokens
            ));
            bodyJson = mapper.writeValueAsString(payload);

            HttpResponse<String> resp = httpClient.send(reqBuilder.POST(HttpRequest.BodyPublishers.ofString(bodyJson)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("Gemini HTTP " + resp.statusCode() + ": " + shorten(resp.body(), 240));
            }
            JsonNode root = mapper.readTree(resp.body());
            JsonNode cand = root.path("candidates");
            if (cand.isArray() && !cand.isEmpty()) {
                JsonNode parts = cand.get(0).path("content").path("parts");
                if (parts.isArray() && !parts.isEmpty()) {
                    return parts.get(0).path("text").asString("");
                }
            }
            return resp.body();

        } else {
            // OpenAI / OpenRouter / Groq / Custom OpenAI-compatible
            reqBuilder.uri(validatedEndpointUri);
            if (apiKey != null && !apiKey.isBlank()) {
                reqBuilder.header("Authorization", "Bearer " + apiKey);
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            boolean reasoningModel = model.startsWith("o3") || model.startsWith("o1");
            if (!reasoningModel) {
                payload.put("temperature", safeTemp);
                payload.put("max_tokens", maxTokens);
            } else {
                payload.put("max_completion_tokens", maxTokens);
            }
            payload.put("messages", List.of(
                    Map.of("role", "system", "content", systemPrompt),
                    Map.of("role", "user", "content", userPrompt)
            ));
            bodyJson = mapper.writeValueAsString(payload);

            HttpResponse<String> resp = httpClient.send(reqBuilder.POST(HttpRequest.BodyPublishers.ofString(bodyJson)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException(providerId.toUpperCase(Locale.ROOT) + " HTTP " + resp.statusCode() + ": " + shorten(resp.body(), 240));
            }
            JsonNode root = mapper.readTree(resp.body());
            JsonNode choices = root.path("choices");
            if (choices.isArray() && !choices.isEmpty()) {
                return choices.get(0).path("message").path("content").asString("");
            }
            return resp.body();
        }
    }

    public String resolveEffectiveModel(String ownerEmpId, String providerId, String override) {
        return resolveModel(ownerEmpId, providerId, override);
    }

    URI validateEndpointUri(String providerId, String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("Endpoint URL is required for provider '" + providerId + "'.");
        }
        URI uri;
        try {
            uri = URI.create(endpoint.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid endpoint URL format.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isBlank() || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("Endpoint URL must specify a valid host without embedded credentials.");
        }

        if (!"custom".equalsIgnoreCase(providerId)) {
            if (!"https".equals(scheme)) {
                throw new IllegalArgumentException("Cloud provider '" + providerId + "' endpoints must use HTTPS.");
            }
            Set<String> allowedHosts = ALLOWED_VENDOR_HOSTS.getOrDefault(providerId.toLowerCase(Locale.ROOT), Set.of());
            boolean hostAllowed = allowedHosts.stream()
                    .anyMatch(h -> host.equals(h) || host.endsWith("." + h));
            if (!hostAllowed) {
                throw new IllegalArgumentException("Endpoint host '" + host + "' is not permitted for provider '" + providerId + "'.");
            }
        } else {
            if (!"https".equals(scheme) && !(allowPrivateEndpoints && "http".equals(scheme))) {
                throw new IllegalArgumentException("Custom AI endpoints must use HTTPS (HTTP is restricted unless private endpoints are explicitly enabled).");
            }
        }

        boolean allowPriv = "custom".equalsIgnoreCase(providerId) && allowPrivateEndpoints;
        if (!allowPriv && ("localhost".equals(host) || host.endsWith(".local") || host.endsWith(".internal"))) {
            throw new IllegalArgumentException("Private or loopback endpoints are blocked.");
        }

        try {
            InetAddress[] resolved = InetAddress.getAllByName(host);
            for (InetAddress addr : resolved) {
                if (isBlockedAddress(addr, allowPriv)) {
                    throw new IllegalArgumentException("Endpoint resolves to a restricted network address.");
                }
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Endpoint hostname could not be resolved safely.");
        }
        return uri;
    }

    private static boolean isBlockedAddress(InetAddress addr, boolean allowPrivate) {
        if (addr.isAnyLocalAddress() || addr.isLinkLocalAddress() || addr.isMulticastAddress()) {
            return true;
        }
        byte[] raw = addr.getAddress();
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            if (b0 == 169 && b1 == 254) {
                return true;
            }
            if (!allowPrivate && (b0 == 0 || b0 == 127 || b0 == 10
                    || (b0 == 172 && b1 >= 16 && b1 <= 31)
                    || (b0 == 192 && b1 == 168)
                    || (b0 == 100 && b1 >= 64 && b1 <= 127))) {
                return true;
            }
        }
        if (!allowPrivate && (addr.isLoopbackAddress() || addr.isSiteLocalAddress())) {
            return true;
        }
        return false;
    }

    private void validateModelName(String model) {
        if (model == null || !SAFE_MODEL_NAME.matcher(model).matches()) {
            throw new IllegalArgumentException("Model name contains invalid characters.");
        }
    }

    private boolean isEndpointOverridden(String ownerEmpId, ProviderSpec spec, String endpointOverride) {
        if (endpointOverride == null || endpointOverride.isBlank()) {
            return false;
        }
        String trimmed = endpointOverride.trim();
        if (trimmed.equalsIgnoreCase(spec.defaultEndpoint())) {
            return false;
        }
        Optional<AiProviderConfig> mine = configRepository.findByOwnerEmpIdAndProvider(ownerEmpId, spec.id());
        return mine.isEmpty() || !trimmed.equalsIgnoreCase(mine.get().getApiEndpoint());
    }

    /** True when an embedding key is saved (by this person or shared by the Cell) or set in GEMINI_EMBED_API_KEY. */
    public boolean embeddingAvailable(String ownerEmpId) {
        String key = resolveKey(ownerEmpId, "embedding", null, false);
        return key != null && !key.isBlank();
    }

    /** Turns text into an embedding vector with the saved embedding key. Throws if no key or the call fails. */
    public double[] embed(String ownerEmpId, String text) throws Exception {
        String key = resolveKey(ownerEmpId, "embedding", null, false);
        if (key == null || key.isBlank()) throw new IllegalStateException("No embedding key saved.");
        String model = resolveModel(ownerEmpId, "embedding", null);
        validateModelName(model);
        URI uri = validateEndpointUri("embedding", resolveEndpoint(ownerEmpId, "embedding", null));
        return callEmbedding(key, model, uri, text);
    }

    private double[] callEmbedding(String key, String model, URI base, String text) throws Exception {
        String input = text == null ? "" : (text.length() > 6000 ? text.substring(0, 6000) : text);
        HttpRequest.Builder rb;
        String body;
        boolean openai = "api.openai.com".equalsIgnoreCase(base.getHost());
        if (openai) {
            body = mapper.writeValueAsString(Map.of("model", model, "input", input));
            rb = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/embeddings"))
                    .header("Authorization", "Bearer " + key);
        } else {
            String root = base.toString().endsWith("/") ? base.toString() : base + "/";
            body = mapper.writeValueAsString(Map.of("content", Map.of("parts", List.of(Map.of("text", input)))));
            rb = HttpRequest.newBuilder(URI.create(root + model + ":embedContent"))
                    .header("x-goog-api-key", key);
        }
        HttpResponse<String> resp = httpClient.send(rb.header("Content-Type", "application/json")
                        .timeout(java.time.Duration.ofSeconds(30))
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2) {
            throw new IllegalArgumentException("Embedding service answered HTTP " + resp.statusCode() + ".");
        }
        JsonNode root = mapper.readTree(resp.body());
        JsonNode values = openai ? root.path("data").path(0).path("embedding") : root.path("embedding").path("values");
        if (!values.isArray() || values.isEmpty()) throw new IllegalArgumentException("Embedding service returned no vector.");
        double[] v = new double[values.size()];
        for (int i = 0; i < v.length; i++) v[i] = values.get(i).asDouble();
        return v;
    }

    private String resolveKey(String ownerEmpId, String providerId, String rawKeyOverride, boolean endpointOverridden) {
        if (rawKeyOverride != null && !rawKeyOverride.isBlank()) {
            return rawKeyOverride.trim();
        }
        if (endpointOverridden) {
            return "";
        }
        Optional<AiProviderConfig> mine = configRepository.findByOwnerEmpIdAndProvider(ownerEmpId, providerId);
        if (mine.isPresent() && !mine.get().getEncryptedKey().isBlank()) {
            return decrypt(mine.get().getEncryptedKey());
        }
        if ("custom".equalsIgnoreCase(providerId)) {
            return "";
        }
        Optional<AiProviderConfig> shared = configRepository.findByOwnerEmpIdAndProvider("SHARED_CELL", providerId);
        if (shared.isPresent() && !shared.get().getEncryptedKey().isBlank()) {
            return decrypt(shared.get().getEncryptedKey());
        }
        if ("gemini".equals(providerId)) return System.getenv("GEMINI_API_KEY");
        if ("claude".equals(providerId)) return System.getenv("ANTHROPIC_API_KEY");
        if ("openai".equals(providerId)) return System.getenv("OPENAI_API_KEY");
        if ("embedding".equals(providerId)) return System.getenv("GEMINI_EMBED_API_KEY");
        return "";
    }

    private String resolveModel(String ownerEmpId, String providerId, String override) {
        if (override != null && !override.isBlank()) return override.trim();
        Optional<AiProviderConfig> mine = configRepository.findByOwnerEmpIdAndProvider(ownerEmpId, providerId);
        if (mine.isPresent() && !mine.get().getModelName().isBlank()) return mine.get().getModelName();
        Optional<AiProviderConfig> shared = configRepository.findByOwnerEmpIdAndProvider("SHARED_CELL", providerId);
        if (shared.isPresent() && !shared.get().getModelName().isBlank()) return shared.get().getModelName();
        return findProvider(providerId).defaultModel();
    }

    private String resolveEndpoint(String ownerEmpId, String providerId, String override) {
        if (override != null && !override.isBlank()) return override.trim();
        Optional<AiProviderConfig> mine = configRepository.findByOwnerEmpIdAndProvider(ownerEmpId, providerId);
        if (mine.isPresent() && !mine.get().getApiEndpoint().isBlank()) return mine.get().getApiEndpoint();
        if (!"custom".equalsIgnoreCase(providerId)) {
            Optional<AiProviderConfig> shared = configRepository.findByOwnerEmpIdAndProvider("SHARED_CELL", providerId);
            if (shared.isPresent() && !shared.get().getApiEndpoint().isBlank()) return shared.get().getApiEndpoint();
        }
        return findProvider(providerId).defaultEndpoint();
    }

    private String extractJsonPayload(String raw) {
        if (raw == null) return "[]";
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNl = trimmed.indexOf('\n');
            if (firstNl > 0) trimmed = trimmed.substring(firstNl + 1).trim();
            if (trimmed.endsWith("```")) trimmed = trimmed.substring(0, trimmed.length() - 3).trim();
        }
        int arrIdx = trimmed.indexOf('[');
        int objIdx = trimmed.indexOf('{');
        int start = -1;
        char endChar = '}';
        if (arrIdx >= 0 && (objIdx < 0 || arrIdx < objIdx)) {
            start = arrIdx;
            endChar = ']';
        } else if (objIdx >= 0) {
            start = objIdx;
            endChar = '}';
        }
        if (start >= 0) {
            int end = trimmed.lastIndexOf(endChar);
            if (end > start) {
                return trimmed.substring(start, end + 1);
            }
        }
        return trimmed;
    }

    private SecretKeySpec deriveKey(String secret) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(hash, "AES");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[12];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(128, iv));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("Key encryption failed", e);
        }
    }

    private String decrypt(String encoded) {
        try {
            byte[] all = Base64.getDecoder().decode(encoded);
            byte[] iv = new byte[12];
            byte[] ct = new byte[all.length - 12];
            System.arraycopy(all, 0, iv, 0, 12);
            System.arraycopy(all, 12, ct, 0, ct.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private String shorten(String s, int max) {
        if (s == null) return "";
        String clean = s.replaceAll("\\s+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max - 3) + "...";
    }
}
