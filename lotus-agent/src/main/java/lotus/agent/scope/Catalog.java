package lotus.agent.scope;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The models a service offers, from its {@code /models} list: OpenAI and the services that copy its API
 * (OpenRouter, Ollama, LM Studio...), Anthropic's {@code /v1/models}, and OpenCode Zen's list, which says for each
 * model which API serves it. Reading the list is pure ({@link #parse}); fetching it is {@link #fetch}.
 */
public final class Catalog {

    private Catalog() {
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The API a model is reached through. */
    public enum Api {
        /** OpenAI's chat completions: the OpenAI-compatible provider runs it. */
        CHAT,
        /** Anthropic's messages: the Anthropic provider runs it. */
        MESSAGES,
        /** Another (OpenAI's Responses, Gemini's...), or not a chat model: Lotuspad cannot run it yet. */
        OTHER
    }

    /**
     * A model.
     *
     * @param id      its name in requests
     * @param name    what the service calls it
     * @param context how many tokens it reads at once, or 0 when the list does not say
     * @param api     how it is reached
     * @param address where that API is for this model, or {@code ""} for the service's usual address
     * @param efforts the efforts it takes, lowest first, or empty when the list does not say
     */
    public record Entry(String id, String name, int context, Api api, String address,
                        List<AgentSettings.Effort> efforts) {
        /** A model whose list does not say which efforts it takes. */
        public Entry(String id, String name, int context, Api api, String address) {
            this(id, name, context, api, address, List.of());
        }

        public Entry {
            efforts = List.copyOf(efforts);
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(api, "api");
            Objects.requireNonNull(address, "address");
        }

        /** Whether Lotuspad can run it. */
        public boolean usable() {
            return api != Api.OTHER;
        }
    }

    /** OpenAI's models that are not for chat, by name. */
    private static final Pattern NOT_CHAT = Pattern.compile(
            ".*(embed|tts|whisper|dall-e|davinci|babbage|moderation|transcribe|realtime|audio|image|search|sora).*");

    /** Where the list of models is for {@code s}. */
    public static String address(AgentSettings s) {
        if (s.host().equals(Services.ZEN.host())) {
            return "https://opencode.ai/zen/v1/models"; // one list for all of Zen's APIs
        }
        if (s.host().equals(Services.GO.host())) {
            return "https://opencode.ai/inference/go/openai/v1/models"; // one list for all of Go's APIs
        }
        var base = s.baseUrl().strip().replaceAll("/+$", "");
        return switch (s.provider()) {
            case ANTHROPIC -> (base.isEmpty() ? "https://api.anthropic.com" : base) + "/v1/models?limit=1000";
            case OPENAI -> (base.isEmpty() ? "https://api.openai.com/v1" : base) + "/models";
            case CODEX, CLAUDE_CODE, OPENCODE -> throw new IllegalArgumentException(s.provider() + " lists its own models");
        };
    }

    /**
     * The models {@code json} lists, in its order; none when it is not such a list. {@code provider} is the
     * protocol of the service it came from, for lists that do not say how each model is reached.
     */
    public static List<Entry> parse(String json, AgentSettings.Provider provider) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (IOException e) {
            return List.of();
        }
        if (root == null) {
            return List.of();
        }
        var data = root.isArray() ? root : root.path("data");
        var out = new ArrayList<Entry>();
        for (var m : data) {
            var id = m.path("id").asText("");
            if (id.isBlank()) {
                continue;
            }
            var type = m.path("type").asText("");
            boolean chat = type.isEmpty() || type.equals("chat") || type.equals("model");
            var name = first(m.path("name"), m.path("display_name")).orElse(id);
            int context = firstInt(m.path("context_length"), m.path("limit").path("context"),
                    m.path("top_provider").path("context_length"), m.path("max_input_tokens"), m.path("context_window"));
            Api api;
            var address = "";
            var apis = m.path("api");
            if (!chat) {
                api = Api.OTHER;
            } else if (apis.isObject()) {
                if (apis.has("chat-completions")) {
                    api = Api.CHAT;
                    address = apis.path("chat-completions").path("base_url").asText("");
                } else if (apis.has("messages")) {
                    api = Api.MESSAGES;
                    address = apis.path("messages").path("base_url").asText("").replaceAll("/v1/?$", "");
                } else {
                    api = Api.OTHER;
                }
            } else if (provider == AgentSettings.Provider.ANTHROPIC) {
                api = Api.MESSAGES;
            } else if (m.has("name") || m.has("architecture")) {
                api = Api.CHAT; // a list that names its models (OpenRouter's) lists chat models
            } else {
                api = NOT_CHAT.matcher(id.toLowerCase(java.util.Locale.ROOT)).matches() ? Api.OTHER : Api.CHAT;
            }
            out.add(new Entry(id, name, context, api, address));
        }
        return List.copyOf(out);
    }

    private static java.util.Optional<String> first(JsonNode... nodes) {
        for (var n : nodes) {
            if (n.isTextual() && !n.asText().isBlank()) {
                return java.util.Optional.of(n.asText());
            }
        }
        return java.util.Optional.empty();
    }

    private static int firstInt(JsonNode... nodes) {
        for (var n : nodes) {
            if (n.canConvertToInt() && n.asInt() > 0) {
                return n.asInt();
            }
        }
        return 0;
    }

    /**
     * {@code s} set to run {@code e}: its protocol and address (Zen serves Claude through Anthropic's API and
     * others through OpenAI's), the key of the same service, and {@code e} as the model.
     */
    public static AgentSettings use(AgentSettings s, Entry e) {
        var provider = e.api() == Api.MESSAGES ? AgentSettings.Provider.ANTHROPIC : AgentSettings.Provider.OPENAI;
        var address = e.address().isBlank() ? (provider == s.provider() ? s.baseUrl() : "") : e.address();
        return s.withAddress(provider, address).withModel(e.id());
    }

    /**
     * The models the service {@code s} names offers, asked over HTTPS with its key ({@code token} gives the
     * Console account's when {@code s} uses it).
     *
     * @throws IOException if the service cannot be reached or refuses
     */
    public static List<Entry> fetch(AgentSettings s, Supplier<String> token) throws IOException {
        var request = HttpRequest.newBuilder(URI.create(address(s))).timeout(Duration.ofSeconds(30)).GET()
                .header("Accept", "application/json");
        boolean opencode = s.host().equals(Services.ZEN.host()) || s.host().equals(Services.GO.host());
        if (s.provider() == AgentSettings.Provider.ANTHROPIC && !opencode) {
            request.header("anthropic-version", "2023-06-01");
            if (s.console()) {
                request.header("Authorization", "Bearer " + token.get());
            } else if (!s.apiKey().isBlank()) {
                request.header("x-api-key", s.apiKey());
            }
        } else if (!s.apiKey().isBlank()) {
            request.header("Authorization", "Bearer " + s.apiKey());
        }
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpResponse<String> response;
        try {
            response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        } catch (IllegalStateException e) {
            throw new IOException(e.getMessage(), e);
        }
        if (response.statusCode() != 200) {
            var body = response.body().strip();
            throw new IOException(s.host() + " answered " + response.statusCode()
                    + (body.isEmpty() ? "" : ": " + (body.length() > 200 ? body.substring(0, 200) + "…" : body)));
        }
        var list = parse(response.body(), s.provider());
        if (list.isEmpty()) {
            throw new IOException(s.host() + " listed no models");
        }
        return list;
    }
}
