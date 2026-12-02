package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The harness's views: the sessions and changes in the side panel, the conversation with tool cards and
 * approvals, the composer, the model setup card, and the file and diff dialogs. Pure functions of the
 * state, built from the Auvyx kit only.
 */
final class HarnessView {

    private HarnessView() {
    }

    // ---- side panel --------------------------------------------------------------------------------

    static Node<Pad.Msg> sidebar(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var header = ui.row(section(k, "Sessions"), ui.spacer(), k.iconButton(Icons.PLUS, new Harness.NewSession(), Kit.Size.XS))
                .align(Align.CENTER).height(t.space(9)).padding(Insets.of(0, t.space(2), 0, t.space(3)));
        var order = new ArrayList<Integer>();
        for (int i = h.sessions().size() - 1; i >= 0; i--) {
            order.add(i); // newest first
        }
        var list = ui.column(ui.each(order, i -> h.sessions().get(i).id(), i -> {
            var s = h.sessions().get(i);
            var lead = switch (s.phase()) {
                case RUNNING -> k.dot(8, t.info());
                case ASKING -> k.dot(8, t.warning());
                case IDLE -> k.dot(8, t.mutedForeground().withAlpha(0.35));
            };
            var meta = s.changes().isEmpty() ? "" : String.valueOf(s.changes().size());
            return k.sidebarItem(lead, s.title(), meta, i == h.current(), new Harness.PickSession(i));
        })).gap(t.space(0.25f)).padding(Insets.symmetric(0, t.space(2)));
        var changes = Harness.changes(h);
        var changed = changes.isEmpty()
                ? ui.column(k.text("No changes yet", Type.XS).color(t.mutedForeground())).padding(Insets.symmetric(t.space(1), t.space(3)))
                : ui.column(ui.each(changes, FileChange::path, c -> changeRow(k, c))).gap(t.space(0.25f))
                        .padding(Insets.symmetric(0, t.space(2)));
        var changesHeader = ui.row(section(k, "Changes"), ui.spacer(),
                        k.text(changes.isEmpty() ? "" : totals(changes), Type.XS).color(t.mutedForeground()))
                .align(Align.CENTER).height(t.space(9)).padding(Insets.symmetric(0, t.space(3)));
        return ui.column(header, ui.column(list).grow(1).scrollY(), k.separator(), changesHeader,
                        ui.column(changed).scrollY().height(220))
                .width(260).background(t.muted().withAlpha(0.5));
    }

    private static Node<Pad.Msg> section(Kit<Pad.Msg> k, String name) {
        return k.text(name.toUpperCase(Locale.ROOT), Type.XS).fontWeight(FontWeight.SEMI_BOLD)
                .color(k.theme().mutedForeground());
    }

    private static String totals(List<FileChange> changes) {
        int a = 0;
        int r = 0;
        for (var c : changes) {
            var n = c.counts();
            a += n[0];
            r += n[1];
        }
        return "+" + a + " −" + r;
    }

    private static Node<Pad.Msg> changeRow(Kit<Pad.Msg> k, FileChange c) {
        var ui = k.ui();
        var t = k.theme();
        var n = c.counts();
        var name = c.path().contains("/") ? c.path().substring(c.path().lastIndexOf('/') + 1) : c.path();
        return ui.row(k.icon(PadView.fileIcon(name), 14),
                        k.text(c.path(), Type.SM).color(t.foreground()).maxLines(1).grow(1),
                        k.text("+" + n[0], Type.XS).color(t.success()), k.text("−" + n[1], Type.XS).color(t.destructive()))
                .gap(t.space(1.5f)).align(Align.CENTER).height(t.space(8)).padding(Insets.symmetric(0, t.space(2)))
                .radius(t.radiusMd()).hover(Style.empty().background(t.accent())).transition(Kit.COLORS)
                .onPress(new Harness.OpenDiff(c.path()));
    }

    // ---- the conversation -------------------------------------------------------------------------

    static Node<Pad.Msg> main(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var s = h.session();
        var parts = new ArrayList<Node<Pad.Msg>>();
        if (!h.ready()) {
            parts.add(setup(h, k));
        }
        if (s.items().isEmpty()) {
            var folder = m.root().getFileName() == null ? m.root().toString() : m.root().getFileName().toString();
            parts.add(ui.column(k.heading("What should the agent do in " + folder + "?", Type.XL),
                    k.muted("It reads the folder, edits files and runs commands there. You review every change as a"
                            + " diff, and approve edits and commands as the mode below says."))
                    .gap(t.space(2)).padding(Insets.of(t.space(16), 0, 0, 0)));
        }
        for (var item : s.items()) {
            parts.add(item(item, s, k));
        }
        if (s.phase() == Session.Phase.ASKING) {
            parts.add(approval(s, k));
        } else if (s.phase() == Session.Phase.RUNNING) {
            parts.add(ui.row(k.dot(8, t.info()), k.text("Working…", Type.SM).color(t.mutedForeground()))
                    .gap(t.space(2)).align(Align.CENTER));
        }
        var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = 0; i < parts.size(); i++) {
            keyed.add(parts.get(i).key(s.id() + ":" + i));
        }
        var transcript = ui.column(ui.column(keyed).gap(t.space(4)).maxWidth(820).padding(Insets.symmetric(t.space(6), t.space(6))))
                .align(Align.CENTER).grow(1).scrollY(lotus.api.ScrollAnchor.END);
        var notice = m.notice().isEmpty() ? ui.row()
                : ui.row(k.text(m.notice(), Type.XS).color(t.mutedForeground()).maxLines(1)).padding(Insets.symmetric(0, t.space(6)));
        return ui.column(transcript.key("transcript-" + s.id()), notice.key("notice"), composer(h, k).key("composer")).grow(1);
    }

    private static Node<Pad.Msg> setup(Harness.State h, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        return k.card(k.cardHeader("Connect a model", "Paste an Anthropic API key to let the agent work. It is saved"
                        + " in ~/.lotuspad/agent.properties, readable by you only. Other providers: edit that file."),
                k.cardSection(ui.row(k.input(h.keyDraft(), "sk-ant-…", Harness.KeyDraft::new).grow(1)
                                        .onKey("enter", new Harness.SaveKey()),
                                k.button("Save", new Harness.SaveKey()))
                        .gap(t.space(2)).align(Align.CENTER)));
    }

    private static Node<Pad.Msg> item(Session.Item item, Session s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        return switch (item) {
            case Session.User(var text) -> ui.row(ui.spacer(), ui.column(k.body(text).color(t.foreground()))
                    .padding(Insets.symmetric(t.space(2.5f), t.space(3.5f))).radius(t.radiusLg())
                    .background(t.muted()).maxWidth(620));
            case Session.Reply(var _, var text) -> reply(text, k);
            case Session.Thought(var _, var text) -> ui.column(k.text("Thinking", Type.XS).fontWeight(FontWeight.MEDIUM)
                            .color(t.mutedForeground()), k.text(text.strip(), Type.SM).color(t.mutedForeground()))
                    .gap(t.space(1)).padding(Insets.of(0, 0, 0, t.space(3)));
            case Session.Tool tool -> toolCard(tool, s, k);
            case Session.Notice(var text, var error) -> k.text(text, Type.SM)
                    .color(error ? t.destructive() : t.mutedForeground());
        };
    }

    /** The reply's text: paragraphs, and fenced code blocks in the code font. */
    private static Node<Pad.Msg> reply(String text, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var blocks = new ArrayList<Node<Pad.Msg>>();
        var prose = new StringBuilder();
        var code = new StringBuilder();
        boolean inCode = false;
        for (var line : text.split("\n", -1)) {
            if (line.strip().startsWith("```")) {
                if (inCode) {
                    blocks.add(codeBlock(code.toString().stripTrailing(), k));
                    code.setLength(0);
                } else if (!prose.toString().isBlank()) {
                    blocks.add(k.body(prose.toString().strip()).color(t.foreground()));
                    prose.setLength(0);
                }
                inCode = !inCode;
                continue;
            }
            (inCode ? code : prose).append(line).append('\n');
        }
        if (inCode && !code.isEmpty()) {
            blocks.add(codeBlock(code.toString().stripTrailing(), k));
        }
        if (!prose.toString().isBlank()) {
            blocks.add(k.body(prose.toString().strip()).color(t.foreground()));
        }
        var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = 0; i < blocks.size(); i++) {
            keyed.add(blocks.get(i).key(i));
        }
        return ui.column(keyed).gap(t.space(3));
    }

    private static Node<Pad.Msg> codeBlock(String code, Kit<Pad.Msg> k) {
        var t = k.theme();
        return k.ui().column(k.text(code, Type.SM).fontFamily(t.fonts().mono()).color(t.foreground()))
                .padding(Insets.symmetric(t.space(2.5f), t.space(3))).radius(t.radiusMd()).background(t.muted());
    }

    private static final Pattern ARG = Pattern.compile("\"(\\w+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** A string argument of a tool's JSON input, unescaped, or {@code ""}. */
    static String arg(String json, String name) {
        var m = ARG.matcher(json);
        while (m.find()) {
            if (m.group(1).equals(name)) {
                return m.group(2).replace("\\n", "\n").replace("\\t", "\t").replace("\\\"", "\"").replace("\\\\", "\\");
            }
        }
        return "";
    }

    /** How a tool call reads in the conversation: an icon and a sentence. */
    static String summary(Session.Tool tool) {
        var input = tool.input();
        return switch (tool.name()) {
            case "read_file" -> "Read " + tool.path();
            case "list_files" -> "Listed " + (tool.path().isEmpty() ? "the folder" : tool.path());
            case "glob_files" -> "Found files matching " + arg(input, "pattern");
            case "grep_files" -> "Searched for " + arg(input, "pattern");
            case "write_file" -> "Wrote " + tool.path();
            case "edit_file" -> "Edited " + tool.path();
            case "execute" -> "Ran a command";
            default -> "Used " + tool.name();
        };
    }

    private static lotus.api.Icon icon(Session.Tool tool) {
        return switch (tool.name()) {
            case "read_file" -> Icons.FILE_TEXT;
            case "list_files" -> Icons.FOLDER_OPEN;
            case "glob_files", "grep_files" -> Icons.SEARCH;
            case "write_file", "edit_file" -> Icons.FILE_CODE;
            case "execute" -> Icons.TERMINAL;
            default -> Icons.SETTINGS;
        };
    }

    private static Node<Pad.Msg> toolCard(Session.Tool tool, Session s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var state = switch (tool.state()) {
            case RUNNING -> k.text("Running", Type.XS).color(t.info());
            case ASKING -> k.text("Needs your OK", Type.XS).color(t.warning());
            case DONE -> k.icon(Icons.CHECK, 14).color(t.success());
            case FAILED -> k.text("Failed", Type.XS).color(t.destructive());
            case DENIED -> k.text("Not run", Type.XS).color(t.mutedForeground());
        };
        var head = ui.row(k.icon(icon(tool), 15), k.text(summary(tool), Type.SM).color(t.foreground()).maxLines(1).grow(1),
                        badge(tool, s, k), state)
                .gap(t.space(2)).align(Align.CENTER).height(t.space(9)).padding(Insets.symmetric(0, t.space(3)));
        var opens = !tool.path().isEmpty() && !tool.name().equals("list_files");
        Node.Box<Pad.Msg> card;
        if (tool.name().equals("execute")) {
            var command = arg(tool.input(), "command");
            var out = lastLines(tool.output(), 8);
            card = out.isEmpty() || tool.state() == Session.ToolState.ASKING
                    ? ui.column(head, mono("$ " + command, k))
                    : ui.column(head, mono("$ " + command + "\n" + out, k));
        } else {
            card = ui.column(head);
        }
        card = card.radius(t.radiusMd()).border(1, t.border()).background(t.card());
        if (opens) {
            Pad.Msg open = s.changes().containsKey(tool.path()) ? new Harness.OpenDiff(tool.path())
                    : new Harness.OpenFile(tool.path());
            card = card.hover(Style.empty().background(t.accent())).transition(Kit.COLORS).onPress(open);
        }
        return card;
    }

    /** {@code +a −r} for an edit or write, from its input. */
    private static Node<Pad.Msg> badge(Session.Tool tool, Session s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        int[] n = switch (tool.name()) {
            case "edit_file" -> new FileChange("", arg(tool.input(), "old_string"), arg(tool.input(), "new_string")).counts();
            case "write_file" -> new FileChange("", "", arg(tool.input(), "content")).counts();
            default -> null;
        };
        if (n == null) {
            return ui.row();
        }
        return ui.row(k.text("+" + n[0], Type.XS).color(t.success()), k.text("−" + n[1], Type.XS).color(t.destructive()))
                .gap(t.space(1));
    }

    private static Node<Pad.Msg> mono(String text, Kit<Pad.Msg> k) {
        var t = k.theme();
        return k.ui().column(k.text(text, Type.XS).fontFamily(t.fonts().mono()).color(t.mutedForeground()))
                .padding(Insets.of(t.space(2), t.space(3), t.space(2.5f), t.space(3))).background(t.muted().withAlpha(0.6));
    }

    private static String lastLines(String text, int n) {
        var lines = text.strip().lines().toList();
        return String.join("\n", lines.subList(Math.max(0, lines.size() - n), lines.size()));
    }

    /** The card that asks the user to allow what the agent waits on, with a preview of each call. */
    private static Node<Pad.Msg> approval(Session s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var previews = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (var tool : s.asking()) {
            var preview = switch (tool.name()) {
                case "edit_file" -> diffRows(Diff.lines(arg(tool.input(), "old_string"), arg(tool.input(), "new_string")), k, 14);
                case "write_file" -> diffRows(Diff.lines("", arg(tool.input(), "content")), k, 14);
                case "execute" -> mono("$ " + arg(tool.input(), "command"), k);
                default -> ui.row();
            };
            previews.add(ui.column(ui.row(k.icon(icon(tool), 15), k.text(summary(tool), Type.SM).fontWeight(FontWeight.MEDIUM)
                                    .color(t.foreground()).maxLines(1).grow(1)).gap(t.space(2)).align(Align.CENTER),
                            preview).gap(t.space(2)).key(tool.call()));
        }
        var buttons = ui.row(k.button("Allow", new Harness.Answer(true)), k.button("Deny", new Harness.Answer(false),
                        Kit.Variant.OUTLINE), ui.spacer(),
                k.text("“Edits” mode allows file edits without asking", Type.XS).color(t.mutedForeground()))
                .gap(t.space(2)).align(Align.CENTER);
        return ui.column(k.text("The agent wants to:", Type.SM).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground()),
                        ui.column(previews).gap(t.space(3)), buttons)
                .gap(t.space(3)).padding(Insets.all(t.space(4))).radius(t.radiusLg()).border(1, t.warning())
                .background(t.warning().withAlpha(0.06)).onKey("mod-enter", new Harness.Answer(true));
    }

    // ---- the composer ------------------------------------------------------------------------------

    private static Node<Pad.Msg> composer(Harness.State h, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var s = h.session();
        var modes = ui.row(modeButton(k, s, Session.Mode.ASK, "Ask"), modeButton(k, s, Session.Mode.ACCEPT_EDITS, "Edits"),
                        modeButton(k, s, Session.Mode.PLAN, "Plan"), modeButton(k, s, Session.Mode.AUTO, "Auto"))
                .gap(t.space(0.5f)).padding(Insets.all(t.space(0.5f))).radius(t.radiusMd()).background(t.muted());
        var action = s.busy()
                ? k.button("Stop", new Harness.Stop(), Kit.Variant.OUTLINE, Kit.Size.SM)
                : k.button("Send", new Harness.Send(), Kit.Variant.PRIMARY, Kit.Size.SM);
        var field = k.input(h.draft(), s.busy() ? "The agent is working…" : "Ask the agent to change something…",
                Harness.Draft::new, true).onKey("enter", new Harness.Send());
        var box = ui.column(field, ui.row(modes, ui.spacer(), k.text(h.model(), Type.XS).color(t.mutedForeground()), action)
                        .gap(t.space(2)).align(Align.CENTER))
                .gap(t.space(2)).maxWidth(820).padding(Insets.all(t.space(3))).radius(t.radiusLg()).border(1, t.border())
                .background(t.card()).shadow(k.shadowXs());
        return ui.column(box).align(Align.CENTER).padding(Insets.of(0, t.space(6), t.space(5), t.space(6)));
    }

    private static Node<Pad.Msg> modeButton(Kit<Pad.Msg> k, Session s, Session.Mode mode, String label) {
        var t = k.theme();
        boolean on = s.mode() == mode;
        var b = k.ui().row(k.text(label, Type.XS).fontWeight(on ? FontWeight.MEDIUM : FontWeight.REGULAR)
                        .color(on ? t.foreground() : t.mutedForeground()))
                .align(Align.CENTER).height(t.space(6)).padding(Insets.symmetric(0, t.space(2.5f))).radius(t.radiusMd() - 2)
                .hover(Style.empty().background(on ? t.background() : t.accent())).transition(Kit.COLORS)
                .onPress(new Harness.ChooseMode(mode));
        return on ? b.background(t.background()).shadow(k.shadowXs()) : b;
    }

    // ---- dialogs -----------------------------------------------------------------------------------

    /** The dialog over everything: a dimmed page that closes it, and the panel in the middle. */
    static Node<Pad.Msg> dialog(Pad.Model m, Harness.Dialog d, Kit<Pad.Msg> k, lotus.kit.Theme theme) {
        var ui = k.ui();
        var t = k.theme();
        String path;
        Node<Pad.Msg> body;
        Node<Pad.Msg> badge = ui.row();
        switch (d) {
            case Harness.FileView(var p, var text) -> {
                path = p;
                body = ui.editor(text, x -> new Harness.Done()).lineNumbers(true).grow(1)
                        .style(Style.empty().fontFamily(t.fonts().mono()).fontSize(13).lineHeight(1.6f).color(t.foreground()))
                        .gutter(Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground()))
                        .highlight(Languages.highlighter(Languages.of(p), theme))
                        .indent(lotus.api.Indent.detect(text, lotus.api.Indent.spaces(4)).guides(t.border()))
                        .key("dialog-file-" + p);
            }
            case Harness.DiffView(var p) -> {
                path = p;
                var change = m.harness().session().changes().get(p);
                if (change == null) {
                    body = ui.column(k.muted("No changes to this file in this session.")).padding(Insets.all(t.space(6)));
                } else {
                    var n = change.counts();
                    badge = ui.row(k.text("+" + n[0], Type.SM).color(t.success()), k.text("−" + n[1], Type.SM)
                            .color(t.destructive())).gap(t.space(1.5f));
                    body = ui.column(diffView(change, k)).grow(1).scrollY().key("dialog-diff-" + p);
                }
            }
        }
        var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
        var header = ui.row(k.icon(PadView.fileIcon(name), 16).color(t.foreground()),
                        k.text(path, Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()).maxLines(1).grow(1), badge,
                        k.button("Open in Editor", new Harness.OpenInEditor(path), Kit.Variant.OUTLINE, Kit.Size.SM),
                        k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
                .gap(t.space(2)).align(Align.CENTER).height(t.space(12)).padding(Insets.symmetric(0, t.space(4)));
        var panel = ui.column(header, k.separator(), body).width(980).height(640).radius(t.radiusLg())
                .border(1, t.border()).background(t.background()).shadow(k.shadowLg())
                .onKey("escape", new Harness.CloseDialog());
        var scrim = ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90)).onPress(new Harness.CloseDialog());
        return ui.stack(scrim, ui.stack(panel).align(Align.CENTER).padding(Insets.all(t.space(6))));
    }

    /** A whole file's changes, hunk by hunk, as {@code git diff} shows them. */
    private static List<Node.Keyed<Pad.Msg>> diffView(FileChange change, Kit<Pad.Msg> k) {
        var out = new ArrayList<Node.Keyed<Pad.Msg>>();
        int shown = 0;
        int i = 0;
        for (var hunk : Diff.hunks(change.lines(), 3)) {
            out.add(k.ui().row(k.text("@@ −" + hunk.oldStart() + " +" + hunk.newStart() + " @@", Type.XS)
                            .fontFamily(k.theme().fonts().mono()).color(k.theme().info()))
                    .padding(Insets.symmetric(k.theme().space(1.5f), k.theme().space(3))).background(k.theme().info().withAlpha(0.08))
                    .key("h" + i++));
            for (var line : hunk.lines()) {
                if (shown++ > 4000) {
                    out.add(k.muted("… more lines").key("more"));
                    return out;
                }
                out.add(diffLine(line, k).key("l" + i++));
            }
        }
        return out;
    }

    /** A few lines of a diff, for a preview. */
    private static Node<Pad.Msg> diffRows(List<Diff.Line> lines, Kit<Pad.Msg> k, int max) {
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        int i = 0;
        for (var line : lines) {
            if (i == max) {
                rows.add(k.text("… " + (lines.size() - max) + " more lines", Type.XS).color(k.theme().mutedForeground())
                        .key("more"));
                break;
            }
            rows.add(diffLine(line, k).key(i++));
        }
        return k.ui().column(rows).radius(k.theme().radiusMd()).border(1, k.theme().border());
    }

    private static Node<Pad.Msg> diffLine(Diff.Line line, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var mono = t.fonts().mono();
        var tint = switch (line.kind()) {
            case ADDED -> t.success().withAlpha(0.13);
            case REMOVED -> t.destructive().withAlpha(0.13);
            case SAME -> Color.TRANSPARENT;
        };
        var sign = switch (line.kind()) {
            case ADDED -> "+";
            case REMOVED -> "−";
            case SAME -> " ";
        };
        var ink = switch (line.kind()) {
            case ADDED -> t.success();
            case REMOVED -> t.destructive();
            case SAME -> t.mutedForeground();
        };
        return ui.row(
                        k.text(line.oldLine() > 0 ? String.valueOf(line.oldLine()) : "", Type.XS).fontFamily(mono)
                                .color(t.mutedForeground().withAlpha(0.7)).width(40),
                        k.text(line.newLine() > 0 ? String.valueOf(line.newLine()) : "", Type.XS).fontFamily(mono)
                                .color(t.mutedForeground().withAlpha(0.7)).width(40),
                        k.text(sign, Type.XS).fontFamily(mono).color(ink).width(14),
                        k.text(line.text().replace("\t", "    "), Type.XS).fontFamily(mono).color(t.foreground())
                                .maxLines(1).grow(1))
                .gap(t.space(1)).padding(Insets.symmetric(t.space(0.5f), t.space(3))).background(tint);
    }
}
