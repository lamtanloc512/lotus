package lotus.studio.domain.settings;

import static lotus.studio.domain.settings.SettingsCatalog.choice;
import static lotus.studio.domain.settings.SettingsCatalog.text;

import java.util.ArrayList;
import java.util.List;

/**
 * The AI page's settings kept in {@link Options}: who serves the model, its name, the service's
 * address for an OpenAI-compatible one, and how hard it thinks. The key is not here: it is a secret
 * and is never written to the settings file. Pure data.
 */
final class ModelSettings {

  private ModelSettings() {}

  static List<Setting> all() {
    var m = Setting.Section.MODEL;
    var out = new ArrayList<Setting>();
    out.add(
        choice(
            "ai.provider",
            m,
            "Model",
            "Provider",
            "Who serves the model the agent runs on: Anthropic, OpenAI, or one of the command lines"
                + " this machine has.",
            "anthropic",
            "anthropic",
            "Anthropic",
            "openai",
            "OpenAI",
            "claude_code",
            "Claude Code",
            "codex",
            "Codex",
            "opencode",
            "OpenCode"));
    out.add(
        text(
            "ai.model",
            m,
            "Model",
            "Model",
            "The model's name as its provider writes it, such as claude-sonnet-4-5. Nothing runs"
                + " until one is named.",
            "",
            "claude-sonnet-4-5"));
    out.add(
        text(
            "ai.base_url",
            m,
            "Model",
            "Service address",
            "The address of an OpenAI-compatible service, such as a local Ollama or a proxy; empty"
                + " for the provider's own.",
            "",
            "http://localhost:11434/v1"));
    out.add(
        choice(
            "ai.effort",
            m,
            "Model",
            "Thinking",
            "How hard the model thinks before it answers: more takes longer and costs more.",
            "medium",
            "low",
            "Low",
            "medium",
            "Medium",
            "high",
            "High",
            "xhigh",
            "Extra high",
            "max",
            "Max",
            "ultra",
            "Ultra"));
    return out;
  }
}
