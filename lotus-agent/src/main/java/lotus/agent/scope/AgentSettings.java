package lotus.agent.scope;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;
import lotus.agent.AtomicFile;

/**
 * Which model the agent talks to: the provider, its API key, the model and an optional address (for
 * OpenAI-compatible services such as Ollama, DeepSeek or a proxy). Value type. Read from the
 * environment ({@code ANTHROPIC_API_KEY}, {@code OPENAI_API_KEY}) or {@code
 * ~/.lotuspad/agent.properties}, which the app writes when the user enters a key.
 *
 * @param provider who serves the model
 * @param apiKey the key; empty when none is set yet
 * @param model the model's name
 * @param baseUrl the service's address, or {@code ""} for the provider's own
 * @param effort how hard the model thinks before it answers
 * @param auth how Lotuspad authenticates to Anthropic: the key, or the Console account {@code ant}
 *     signed in
 * @param keys the keys of the other services, by host ({@code openrouter.ai}, {@code
 *     opencode.ai}...), kept for when the user goes back to one ({@link #withAddress})
 * @param search the engine Lotuspad's own agent searches the web with; its key, when it takes one,
 *     is kept with the other secrets ({@link Search#SECRETS}), never in the settings file
 */
public record AgentSettings(
    Provider provider,
    String apiKey,
    String model,
    String baseUrl,
    Effort effort,
    Auth auth,
    Map<String, String> keys,
    Search search) {

  /** Searching with DuckDuckGo. */
  public AgentSettings(
      Provider provider,
      String apiKey,
      String model,
      String baseUrl,
      Effort effort,
      Auth auth,
      Map<String, String> keys) {
    this(provider, apiKey, model, baseUrl, effort, auth, keys, Search.DUCKDUCKGO);
  }

  /**
   * The engine {@code web_search} asks. DuckDuckGo needs no key, so a fresh install can search;
   * Brave Search and Tavily each take the user's key.
   */
  public enum Search {
    DUCKDUCKGO("DuckDuckGo", false),
    BRAVE("Brave Search", true),
    TAVILY("Tavily", true);

    /**
     * The service name its key is kept under in the secrets store, by {@link #name()} lowercase.
     */
    public static final String SECRETS = "lotuspad.web-search";

    private final String label;
    private final boolean keyed;

    Search(String label, boolean keyed) {
      this.label = label;
      this.keyed = keyed;
    }

    /** What Settings calls it. */
    public String label() {
      return label;
    }

    /** Whether it takes a key. */
    public boolean keyed() {
      return keyed;
    }

    /** The account its key is kept under in the secrets store. */
    public String account() {
      return name().toLowerCase(Locale.ROOT);
    }

    /** The engine {@code name} names, without case; DuckDuckGo for any other. */
    public static Search named(String name) {
      for (var s : values()) {
        if (s.name().equalsIgnoreCase(name == null ? "" : name.strip())) {
          return s;
        }
      }
      return DUCKDUCKGO;
    }
  }

  /** Without other services' keys. */
  public AgentSettings(
      Provider provider, String apiKey, String model, String baseUrl, Effort effort, Auth auth) {
    this(provider, apiKey, model, baseUrl, effort, auth, Map.of());
  }

  /**
   * How Lotuspad authenticates to Anthropic: with an API key, or with the Anthropic Console account
   * that the official {@code ant} command line signed in ({@code ant auth login}), billed to that
   * account's API usage.
   */
  public enum Auth {
    /** The API key in these settings. */
    KEY,
    /**
     * The Console account {@code ant auth login} signed in; a short-lived token is fetched per
     * call.
     */
    CONSOLE
  }

  /**
   * How hard the model thinks: Claude's {@code output_config.effort} with adaptive thinking, or
   * OpenAI's reasoning effort.
   */
  public enum Effort {
    LOW("low", "low"),
    MEDIUM("medium", "medium"),
    HIGH("high", "high"),
    EXTRA("xhigh", "high"),
    /** Past extra high: what Codex lists for its newest models. */
    MAX("max", "high"),
    /** The most a model of Codex takes. */
    ULTRA("ultra", "high");

    /** Claude's {@code output_config.effort}. */
    public final String claude;

    /** OpenAI's {@code reasoning_effort}. */
    public final String reasoning;

    Effort(String claude, String reasoning) {
      this.claude = claude;
      this.reasoning = reasoning;
    }

    /** What the picker calls it. */
    public String label() {
      return switch (this) {
        case LOW -> "Low";
        case MEDIUM -> "Medium";
        case HIGH -> "High";
        case EXTRA -> "Extra high";
        case MAX -> "Max";
        case ULTRA -> "Ultra";
      };
    }

    /**
     * The effort a command line calls {@code name} ({@code xhigh}, {@code max}…); empty for a name
     * it does not take.
     */
    public static Optional<Effort> named(String name) {
      return Arrays.stream(values()).filter(e -> e.claude.equals(name)).findFirst();
    }
  }

  /** At medium effort. */
  public AgentSettings(Provider provider, String apiKey, String model, String baseUrl) {
    this(provider, apiKey, model, baseUrl, Effort.MEDIUM);
  }

  /** With an API key. */
  public AgentSettings(
      Provider provider, String apiKey, String model, String baseUrl, Effort effort) {
    this(provider, apiKey, model, baseUrl, effort, Auth.KEY);
  }

  /** The Claude models offered in the composer, best first. */
  public static final List<String> CLAUDE_MODELS =
      List.of("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5");

  /** How many tokens the model can read at once. */
  public int contextWindow() {
    return switch (provider) {
      case ANTHROPIC -> 1_000_000;
      case CODEX -> 272_000;
      case CLAUDE_CODE -> 1_000_000;
      case OPENCODE -> 200_000;
      case OPENAI -> 128_000;
    };
  }

  /** These settings with {@code m} as the model. */
  public AgentSettings withModel(String m) {
    return new AgentSettings(provider, apiKey, m, baseUrl, effort, auth, keys, search);
  }

  /** These settings at effort {@code e}. */
  public AgentSettings withEffort(Effort e) {
    return new AgentSettings(provider, apiKey, model, baseUrl, e, auth, keys, search);
  }

  /** These settings authenticating with {@code a} (Claude only: other providers keep their key). */
  public AgentSettings withAuth(Auth a) {
    return new AgentSettings(provider, apiKey, model, baseUrl, effort, a, keys, search);
  }

  /** These settings searching the web with {@code s}. */
  public AgentSettings withSearch(Search s) {
    return new AgentSettings(provider, apiKey, model, baseUrl, effort, auth, keys, s);
  }

  /** Whether calls go out with the Console account {@code ant} signed in, not a key. */
  public boolean console() {
    return provider == Provider.ANTHROPIC && auth == Auth.CONSOLE;
  }

  /** Who serves the model. */
  public enum Provider {
    /** Anthropic's Claude. */
    ANTHROPIC,
    /** OpenAI, or any service that speaks its chat API. */
    OPENAI,
    /**
     * OpenAI's Codex command line, signed in by itself ({@code codex login}, with a ChatGPT
     * account): it runs the agent, so the model is Codex's and the key is not used.
     */
    CODEX,
    /**
     * Anthropic's Claude Code command line, signed in by itself ({@code claude auth login}, with a
     * Claude subscription or an API key): it runs the agent with its own tools, so the model is one
     * Claude Code offers and the key is not used.
     */
    CLAUDE_CODE,
    /**
     * OpenCode's own server ({@code opencode serve}), signed in by itself (an OpenCode Console
     * account, ADR 0083): it runs the agent with its own tools, on a model named {@code
     * provider/model} or its own default.
     */
    OPENCODE;

    /**
     * Whether a command line runs the agent and signs in by itself, so no key or address is needed.
     */
    public boolean runsItself() {
      return this == CODEX || this == CLAUDE_CODE || this == OPENCODE;
    }
  }

  /** The model used when none is chosen. */
  public static final String DEFAULT_CLAUDE = "claude-sonnet-5-5";

  /** The default OpenAI model. */
  public static final String DEFAULT_OPENAI = "gpt-5";

  public AgentSettings {
    Objects.requireNonNull(provider, "provider");
    Objects.requireNonNull(apiKey, "apiKey");
    Objects.requireNonNull(model, "model");
    Objects.requireNonNull(baseUrl, "baseUrl");
    Objects.requireNonNull(effort, "effort");
    Objects.requireNonNull(auth, "auth");
    keys = Map.copyOf(keys);
    Objects.requireNonNull(search, "search");
  }

  /** The host a provider's own service is at, when no address is set. */
  static String defaultHost(Provider p) {
    return switch (p) {
      case ANTHROPIC -> "api.anthropic.com";
      case OPENAI -> "api.openai.com";
      case CODEX -> "chatgpt.com";
      case CLAUDE_CODE -> "claude.ai";
      case OPENCODE -> "opencode.local"; // OpenCode's own server; not the Zen service's host
    };
  }

  /**
   * The host {@code baseUrl} names ({@code localhost:11434} keeps its port, since two local
   * services are two services), or the provider's own when there is none: what keys are kept by.
   */
  public static String host(Provider p, String baseUrl) {
    var u = baseUrl.strip();
    if (u.isEmpty()) {
      return defaultHost(p);
    }
    u = u.replaceFirst("^[a-zA-Z][a-zA-Z0-9+.-]*://", "");
    var lower = u.toLowerCase(Locale.ROOT);
    if (lower.startsWith(OPENCODE + "/inference/go") || lower.startsWith(OPENCODE + "/zen/go")) {
      return OPENCODE_GO; // OpenCode Go is a service of its own on OpenCode's host, with its own
      // key slot
    }
    int slash = u.indexOf('/');
    if (slash >= 0) {
      u = u.substring(0, slash);
    }
    int at = u.lastIndexOf('@');
    if (at >= 0) {
      u = u.substring(at + 1);
    }
    u = u.toLowerCase(Locale.ROOT);
    return u.isEmpty() ? defaultHost(p) : u;
  }

  /** OpenCode's host, where Zen is. */
  static final String OPENCODE = "opencode.ai";

  /**
   * What OpenCode Go's addresses count as: a host of its own, since its subscription is not Zen's
   * balance.
   */
  public static final String OPENCODE_GO = "opencode.ai/go";

  /** The host these settings send requests to. */
  public String host() {
    return host(provider, baseUrl);
  }

  /**
   * The key kept for {@code host}: this one for its own host, a kept one for another, else {@code
   * ""}.
   */
  public String keyFor(String host) {
    return host.equals(host()) ? apiKey : keys.getOrDefault(host, "");
  }

  /**
   * These settings sending to {@code next} at {@code address}: the current key is kept for the
   * current host and the key kept for the new host, if any, is used. Going back gives the key back.
   * The Console account applies to Anthropic's own service only.
   */
  public AgentSettings withAddress(Provider next, String address) {
    var map = new HashMap<>(keys);
    if (!apiKey.isBlank()) {
      map.put(host(), apiKey);
    }
    var to = host(next, address);
    var key = to.equals(host()) ? apiKey : map.getOrDefault(to, "");
    if (key.isBlank()
        && (to.equals(OPENCODE_GO) || to.equals(OPENCODE))) { // one OpenCode key serves Zen and Go
      key = map.getOrDefault(to.equals(OPENCODE) ? OPENCODE_GO : OPENCODE, "");
    }
    map.remove(to);
    var a = next == Provider.ANTHROPIC && address.isBlank() ? auth : Auth.KEY;
    return new AgentSettings(next, key, model, address.strip(), effort, a, map, search);
  }

  /**
   * Whether a model is set up: a key, a local address (a local service may not need a key), or the
   * Console account (whether {@code ant} is still signed in shows when a call is made).
   */
  public boolean ready() {
    return console() || provider.runsItself() || !apiKey.isBlank() || !baseUrl.isBlank();
  }

  /**
   * These settings, or, when they are not {@link #ready()}, a command line installed here that
   * signs in by itself: Claude Code when {@code claudeCode}, else Codex when {@code codex}, with
   * its own default model. Pure.
   *
   * <p>Laws: ready settings come back as they are; the result is ready whenever either command line
   * is installed; the effort and the kept keys stay.
   */
  public AgentSettings orInstalled(boolean claudeCode, boolean codex) {
    if (ready() || !(claudeCode || codex)) {
      return this;
    }
    return new AgentSettings(
        claudeCode ? Provider.CLAUDE_CODE : Provider.CODEX,
        "",
        "",
        "",
        effort,
        Auth.KEY,
        keys,
        search);
  }

  /**
   * These settings' keys and sign-in, sending where {@code picked} sends (its provider and address)
   * with its model and effort: a session's own model kept apart from the keys, which stay the ones
   * in use. Pure.
   */
  public AgentSettings sendingAs(AgentSettings picked) {
    var base =
        picked.provider() == provider && picked.host().equals(host())
            ? this
            : withAddress(picked.provider(), picked.baseUrl());
    return base.withModel(picked.model()).withEffort(picked.effort());
  }

  /** These settings with {@code key}, which they then use. */
  public AgentSettings withKey(String key) {
    return new AgentSettings(provider, key.strip(), model, baseUrl, effort, Auth.KEY, keys, search);
  }

  /** The file the app keeps the settings in. */
  public static Path file() {
    return Path.of(System.getProperty("user.home"), ".lotuspad", "agent.properties");
  }

  /** The settings from the file, then the environment; Claude with no key when nothing is set. */
  public static AgentSettings load() {
    var p = new Properties();
    try (var in = Files.newBufferedReader(file())) {
      p.load(in);
    } catch (IOException e) {
      // no file yet
    }
    return read(p, System::getenv);
  }

  /**
   * The settings {@code p} holds, keys missing there taken from {@code env} (an environment
   * variable's value, or {@code null}). Pure; {@code read(render(s, env), env)} is {@code s}
   * whenever {@code s} has a key and no kept key for its own host.
   */
  static AgentSettings read(Properties p, Function<String, String> env) {
    var named = p.getProperty("provider", "").strip();
    var provider = Provider.ANTHROPIC;
    for (var v : Provider.values()) {
      if (v.name().equalsIgnoreCase(named)) {
        provider = v;
      }
    }
    var envKey =
        Optional.ofNullable(
                env.apply(provider == Provider.OPENAI ? "OPENAI_API_KEY" : "ANTHROPIC_API_KEY"))
            .orElse("");
    var key = p.getProperty("apiKey", envKey);
    var model =
        p.getProperty(
            "model",
            switch (provider) {
              case OPENAI -> DEFAULT_OPENAI;
              case CODEX, CLAUDE_CODE, OPENCODE -> "";
              case ANTHROPIC -> DEFAULT_CLAUDE;
            });
    var effort = Effort.MEDIUM;
    for (var e : Effort.values()) {
      if (e.name().equalsIgnoreCase(p.getProperty("effort", "").strip())) {
        effort = e;
      }
    }
    var auth =
        "console".equalsIgnoreCase(p.getProperty("auth", "").strip()) ? Auth.CONSOLE : Auth.KEY;
    var keys = new HashMap<String, String>();
    for (var e : ENV_KEYS.entrySet()) {
      var v = env.apply(e.getValue());
      if (v != null && !v.isBlank()) {
        keys.put(e.getKey(), v.strip());
      }
    }
    for (var name : p.stringPropertyNames()) {
      if (name.startsWith("key.") && !p.getProperty(name).isBlank()) {
        keys.put(name.substring("key.".length()), p.getProperty(name).strip());
      }
    }
    var baseUrl = p.getProperty("baseUrl", "");
    var own = host(provider, baseUrl);
    var chosen =
        key.isBlank()
            ? (own.equals(defaultHost(provider)) ? envKey : keys.getOrDefault(own, ""))
            : key;
    keys.remove(own);
    return new AgentSettings(
        provider,
        chosen,
        model,
        baseUrl,
        effort,
        auth,
        keys,
        Search.named(p.getProperty("search")));
  }

  /** The environment variables services' keys are read from when none is saved, by host. */
  static final Map<String, String> ENV_KEYS =
      Map.of(
          "api.anthropic.com",
          "ANTHROPIC_API_KEY",
          "api.openai.com",
          "OPENAI_API_KEY",
          "openrouter.ai",
          "OPENROUTER_API_KEY",
          "opencode.ai",
          "OPENCODE_API_KEY",
          OPENCODE_GO,
          "OPENCODE_API_KEY",
          "api.deepseek.com",
          "DEEPSEEK_API_KEY",
          "api.groq.com",
          "GROQ_API_KEY");

  /**
   * These settings as the file keeps them; a key {@code env} holds for its host stays there. Pure.
   */
  Properties render(Function<String, String> env) {
    var p = new Properties();
    p.setProperty("provider", provider.name().toLowerCase(Locale.ROOT));
    p.setProperty("apiKey", apiKey);
    p.setProperty("model", model);
    p.setProperty("baseUrl", baseUrl);
    p.setProperty("effort", effort.name().toLowerCase(Locale.ROOT));
    p.setProperty("auth", auth.name().toLowerCase(Locale.ROOT));
    p.setProperty("search", search.account());
    for (var e : keys.entrySet()) {
      var fromEnv = Optional.ofNullable(ENV_KEYS.get(e.getKey())).map(env).orElse("");
      if (!e.getValue().equals(fromEnv.strip())) { // a key from the environment stays there
        p.setProperty("key." + e.getKey(), e.getValue());
      }
    }
    return p;
  }

  /** Writes the settings to {@link #file()}, readable by this user only where the system allows. */
  public void save() throws IOException {
    var p = render(System::getenv);
    AtomicFile.privateFolders(file().getParent());
    AtomicFile.writePrivate(
        file(),
        out -> {
          var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
          p.store(writer, "Lotuspad agent settings");
          writer.flush();
        });
  }
}
