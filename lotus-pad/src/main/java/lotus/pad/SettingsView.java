package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Indent;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/** The settings dialog, as macOS lays settings out: sections on the left, labelled rows on the right. */
final class SettingsView {

    private SettingsView() {
    }

    static Node<Pad.Msg> dialog(Pad.Model m, Settings.Open o, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var nav = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (var s : Settings.Section.values()) {
            nav.add(k.sidebarItem(k.icon(icon(s), 15), s.title, "", s == o.section(), new Settings.Pick(s)).key(s.name()));
        }
        var side = ui.column(ui.row(k.text("Settings", Type.SM).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground()))
                        .height(t.space(12)).align(Align.CENTER).padding(Insets.symmetric(0, t.space(3))),
                ui.column(nav).gap(t.space(0.5f)).padding(Insets.symmetric(0, t.space(2))))
                .width(190).background(t.muted().withAlpha(0.5));
        var content = switch (o.section()) {
            case MODEL -> model(o, k);
            case AGENT -> agentSection(m, o, k);
            case APPEARANCE -> appearance(m, k);
            case EDITOR -> editor(m, k);
        };
        var header = ui.row(k.text(o.section().title, Type.LG).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground()).grow(1),
                        k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
                .align(Align.CENTER).height(t.space(12)).padding(Insets.of(0, t.space(3), 0, t.space(6)));
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = 0; i < content.size(); i++) {
            rows.add(content.get(i).key(i));
        }
        var right = ui.column(header, ui.column(rows).gap(t.space(1)).padding(Insets.of(0, t.space(6), t.space(6),
                        t.space(6))).grow(1).scrollY().key("settings-" + o.section()))
                .grow(1);
        var panel = ui.row(side, k.separatorVertical(), right).width(820).height(560).radius(t.radiusLg())
                .border(1, t.border()).background(t.background()).shadow(k.shadowLg()).clip()
                .onKey("escape", new Harness.CloseDialog());
        var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(new Harness.CloseDialog());
        return ui.stack(scrim, ui.stack(panel).align(Align.CENTER).padding(Insets.all(t.space(6))));
    }

    private static Icon icon(Settings.Section s) {
        return switch (s) {
            case MODEL -> Icons.BRACES;
            case AGENT -> Icons.TERMINAL;
            case APPEARANCE -> Icons.SUN;
            case EDITOR -> Icons.FILE_CODE;
        };
    }

    /** A labelled setting: the name and a line of explanation on the left, its control on the right. */
    private static Node<Pad.Msg> row(Kit<Pad.Msg> k, String name, String about, Node<Pad.Msg> control) {
        var ui = k.ui();
        var t = k.theme();
        var label = ui.column(k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()),
                k.text(about, Type.XS).color(t.mutedForeground())).gap(t.space(0.5f)).grow(1);
        return ui.column(ui.row(label, control).gap(t.space(4)).align(Align.CENTER).padding(Insets.symmetric(t.space(3), 0)),
                k.separator());
    }

    /** A setting whose control is wide: it goes under its label. */
    private static Node<Pad.Msg> block(Kit<Pad.Msg> k, String name, String about, Node<Pad.Msg> control) {
        var ui = k.ui();
        var t = k.theme();
        return ui.column(ui.column(k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()),
                        k.text(about, Type.XS).color(t.mutedForeground())).gap(t.space(0.5f)), control, k.separator())
                .gap(t.space(2.5f)).padding(Insets.of(t.space(3), 0, 0, 0));
    }

    // ---- sections ------------------------------------------------------------------------------------

    private static List<Node<Pad.Msg>> model(Settings.Open o, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var d = o.draft();
        var providers = k.segmented(
                k.segment("Anthropic", d.provider() == AgentSettings.Provider.ANTHROPIC,
                        new Settings.SetProvider(AgentSettings.Provider.ANTHROPIC)),
                k.segment("OpenAI-compatible", d.provider() == AgentSettings.Provider.OPENAI,
                        new Settings.SetProvider(AgentSettings.Provider.OPENAI)),
                k.segment("Codex", d.provider() == AgentSettings.Provider.CODEX,
                        new Settings.SetProvider(AgentSettings.Provider.CODEX)));
        var keyNote = o.savedKey().isBlank() ? "No key saved yet."
                : "Saved: " + o.savedKey() + ". Paste a new key to replace it.";
        var chips = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (var name : Settings.suggestions(d.provider())) {
            chips.add(k.segment(name, name.equals(d.model()), new Settings.ModelName(name)).key(name));
        }
        var out = new ArrayList<Node<Pad.Msg>>();
        out.add(row(k, "Provider", "Who serves the model.", providers));
        if (d.provider() == AgentSettings.Provider.CODEX) {
            out.add(row(k, "Account", "OpenAI's Codex command line runs the agent and signs in by itself, with your"
                            + " ChatGPT plan (codex login). Codex does not stop to ask: Ask and Plan only read, Edits"
                            + " may change the folder, Auto may also use the network.",
                    k.button("Sign in to Codex", new Harness.SignInCodex(), Kit.Variant.OUTLINE, Kit.Size.SM)));
            out.add(block(k, "Model", "Empty for Codex's own default, or the name of one of its models.",
                    k.input(d.model(), "Codex's default", Settings.ModelName::new, Kit.Size.DEFAULT)));
            out.add(ui.row(ui.spacer(), k.button("Save model", new Settings.SaveModel()))
                    .padding(Insets.of(t.space(4), 0, 0, 0)));
            return out;
        }
        if (d.provider() == AgentSettings.Provider.ANTHROPIC) {
            boolean in = d.auth() == AgentSettings.Auth.CONSOLE;
            var account = in
                    ? ui.row(k.button("Sign in again", new Harness.SignIn(), Kit.Variant.OUTLINE, Kit.Size.SM),
                            k.button("Sign out", new Harness.SignOut(), Kit.Variant.GHOST, Kit.Size.SM)).gap(t.space(2))
                    : ui.row(k.button("Sign in", new Harness.SignIn(), Kit.Variant.OUTLINE, Kit.Size.SM));
            out.add(row(k, "Account", in
                    ? "Signed in with your Anthropic Console account: the agent bills to its API usage, and the key"
                            + " below is not used."
                    : "Instead of a key, sign in with an Anthropic Console account (API usage, not a Claude"
                            + " subscription), through Anthropic's ant command line.", account));
        }
        out.add(block(k, "API key", keyNote + " Kept in ~/.lotuspad/agent.properties, readable by you only.",
                k.input(d.key(), d.provider() == AgentSettings.Provider.ANTHROPIC ? "sk-ant-…" : "sk-…",
                        Settings.KeyDraft::new, Kit.Size.DEFAULT)));
        out.add(block(k, "Model", "The model's name as the provider spells it.",
                ui.column(k.input(d.model(), "model name", Settings.ModelName::new, Kit.Size.DEFAULT), ui.row(chips).gap(t.space(1.5f)))
                        .gap(t.space(2))));
        out.add(block(k, "Address", d.provider() == AgentSettings.Provider.OPENAI
                        ? "For Ollama, DeepSeek, OpenRouter or a proxy, such as http://localhost:11434/v1."
                        : "Leave empty for Anthropic's own; set it for a proxy.",
                k.input(d.baseUrl(), "default", Settings.BaseUrl::new, Kit.Size.DEFAULT)));
        out.add(ui.row(ui.spacer(), k.button("Save model", new Settings.SaveModel())).padding(Insets.of(t.space(4), 0, 0, 0)));
        return out;
    }

    private static List<Node<Pad.Msg>> agentSection(Pad.Model m, Settings.Open o, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var p = m.prefs();
        var a = p.agent();
        var mode = p.defaultMode();
        var modes = k.segmented(k.segment("Ask", mode == Session.Mode.ASK, new Settings.SetDefaultMode(Session.Mode.ASK)),
                k.segment("Edits", mode == Session.Mode.ACCEPT_EDITS, new Settings.SetDefaultMode(Session.Mode.ACCEPT_EDITS)),
                k.segment("Plan", mode == Session.Mode.PLAN, new Settings.SetDefaultMode(Session.Mode.PLAN)),
                k.segment("Auto", mode == Session.Mode.AUTO, new Settings.SetDefaultMode(Session.Mode.AUTO)));
        var patterns = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (var pattern : a.allowedCommands()) {
            patterns.add(k.framed(ui.row(k.icon(Icons.TERMINAL, 14), k.text(pattern, Type.SM).fontFamily(t.fonts().mono())
                                    .color(t.foreground()).grow(1),
                            k.iconButton(Icons.X, new Settings.RemovePattern(pattern), Kit.Size.XS)).gap(t.space(2))
                    .align(Align.CENTER), Kit.Size.DEFAULT).key(pattern));
        }
        var add = ui.row(k.input(o.pattern(), "mvn test  ·  git *  ·  npm run *", Settings.PatternDraft::new, Kit.Size.DEFAULT).grow(1)
                        .onKey("enter", new Settings.AddPattern()),
                k.button("Add", new Settings.AddPattern(), Kit.Variant.OUTLINE, Kit.Size.DEFAULT)).gap(t.space(2)).align(Align.CENTER);
        var out = new ArrayList<Node<Pad.Msg>>();
        out.add(row(k, "New sessions start in", "What the agent may do without asking.", modes));
        out.add(block(k, "Commands that run without asking",
                "Exact commands, or a beginning followed by *. Chained commands (&&, ;, |) run only if every part is listed.",
                ui.column(ui.column(patterns).gap(t.space(1.5f)), add).gap(t.space(2))));
        out.add(row(k, "Read instructions", "Give the agent your ~/.lotuspad/AGENTS.md, then the folder's AGENTS.md (or its CLAUDE.md when there is none).",
                k.toggle(a.readAgentsMd(), new Settings.ToggleAgentsMd())));
        out.add(row(k, "Steps per request", "The most tool calls and replies one request may take.",
                k.input(o.steps(), "60", Settings.StepsDraft::new, Kit.Size.DEFAULT).width(90)));
        return out;
    }

    private static List<Node<Pad.Msg>> appearance(Pad.Model m, Kit<Pad.Msg> k) {
        var p = m.prefs();
        var a = p.appearance();
        var looks = k.segmented(k.segment("System", a == Prefs.Appearance.SYSTEM, new Settings.SetAppearance(Prefs.Appearance.SYSTEM)),
                k.segment("Light", a == Prefs.Appearance.LIGHT, new Settings.SetAppearance(Prefs.Appearance.LIGHT)),
                k.segment("Dark", a == Prefs.Appearance.DARK, new Settings.SetAppearance(Prefs.Appearance.DARK)));
        var sizes = new ArrayList<Node<Pad.Msg>>();
        for (int size : Prefs.CODE_SIZES) {
            sizes.add(k.segment(String.valueOf(size), size == p.codeSize(), new Settings.SetCodeSize(size)));
        }
        var syntax = m.syntax().map(s -> s.name()).orElse("The theme's own");
        var uiSizes = new ArrayList<Node<Pad.Msg>>();
        for (int size : Prefs.UI_SIZES) {
            uiSizes.add(k.segment(String.valueOf(size), size == p.uiSize(), new Settings.SetUiSize(size)));
        }
        var fonts = k.segmented(k.segment("System", p.uiFont() == Prefs.UiFont.SYSTEM, new Settings.SetUiFont(Prefs.UiFont.SYSTEM)),
                k.segment("Auvyx", p.uiFont() == Prefs.UiFont.AUVYX, new Settings.SetUiFont(Prefs.UiFont.AUVYX)));
        var out = new ArrayList<Node<Pad.Msg>>();
        out.add(row(k, "Appearance", "Light, dark, or as macOS is.", looks));
        out.add(row(k, "Workbench font", "The font of everything but code: the system's, or the bundled Auvyx faces.",
                fonts));
        out.add(row(k, "Workbench font size", "The size of lists, tabs, menus and the conversation.", segments(k, uiSizes)));
        out.add(row(k, "Code size", "The size of code in editors and diffs.", segments(k, sizes)));
        out.add(row(k, "Syntax colours", "Open a TextMate .tmTheme or VS Code theme .json and press ⇧⌘T to use it.",
                k.text(syntax, Type.SM).color(k.theme().mutedForeground())));
        return out;
    }

    private static Node<Pad.Msg> segments(Kit<Pad.Msg> k, List<Node<Pad.Msg>> parts) {
        return switch (parts.size()) {
            case 5 -> k.segmented(parts.get(0), parts.get(1), parts.get(2), parts.get(3), parts.get(4));
            case 4 -> k.segmented(parts.get(0), parts.get(1), parts.get(2), parts.get(3));
            default -> k.segmented(parts.getFirst());
        };
    }

    private static List<Node<Pad.Msg>> editor(Pad.Model m, Kit<Pad.Msg> k) {
        var p = m.prefs();
        var i = p.indent();
        var indents = k.segmented(k.segment("2 spaces", !i.tabs() && i.unit().length() == 2, new Settings.SetIndent(Indent.spaces(2))),
                k.segment("4 spaces", !i.tabs() && i.unit().length() == 4, new Settings.SetIndent(Indent.spaces(4))),
                k.segment("8 spaces", !i.tabs() && i.unit().length() == 8, new Settings.SetIndent(Indent.spaces(8))),
                k.segment("Tabs", i.tabs(), new Settings.SetIndent(Indent.TABS)));
        var out = new ArrayList<Node<Pad.Msg>>();
        out.add(row(k, "Indent for new files", "Files you open keep the indent they use.", indents));
        out.add(row(k, "Line numbers", "Numbers in the gutter of editors.", k.toggle(p.lineNumbers(),
                new Settings.ToggleLineNumbers())));
        out.add(row(k, "Indent guides", "A faint line at each level of indent.", k.toggle(p.guides(),
                new Settings.ToggleGuides())));
        out.add(row(k, "Close brackets and quotes", "Typing ( [ { or a quote adds the closing one.",
                k.toggle(p.autoClose(), new Settings.ToggleAutoClose())));
        return out;
    }
}
