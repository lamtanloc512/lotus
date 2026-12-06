package lotus.pad;

import java.util.Map;
import java.util.Optional;

/**
 * What a control's tooltip says, from the message it sends: the title of the command that sends the same message in
 * this state, with its key in the user's key map ("Folder Panel  ⌘B"), or a few words for a message no command sends.
 * Pure.
 *
 * <p>Law ({@code TipsTest}): a command's tooltip names its title, and its key when it has one.
 */
final class Tips {

    private Tips() {
    }

    /** The words for messages that no command sends, by their class. */
    private static final Map<Class<?>, String> OWN = Map.ofEntries(
            Map.entry(Harness.NewSession.class, "New Session"),
            Map.entry(Harness.CloseTab.class, "Close Tab"),
            Map.entry(Harness.RenameSession.class, "Rename Session"),
            Map.entry(Pad.Close.class, "Close Tab"),
            Map.entry(Harness.ShowBeside.class, "Show Overview"),
            Map.entry(Harness.CloseDialog.class, "Close"),
            Map.entry(Projects.Add.class, "Add Project"),
            Map.entry(Crews.NewBot.class, "New Bot"),
            Map.entry(Crews.ClearOverride.class, "Use the Bot as It Is"),
            Map.entry(Crews.Toggle.class, "Use This Bot Here"),
            Map.entry(Pad.NewDoc.class, "New File"),
            Map.entry(Pad.OpenFolder.class, "Open Folder"),
            Map.entry(Code.RestartServers.class, "Restart Language Servers"),
            Map.entry(Harness.Stop.class, "Stop"),
            Map.entry(Harness.Send.class, "Send"));

    /** What a control sending {@code msg} in {@code m} does, if it is said anywhere. */
    static Optional<String> of(Pad.Model m, Pad.Msg msg) {
        if (msg instanceof StatusBar.Page(var page)) {
            var id = switch (page) {
                case FILES -> "git.files";
                case GIT -> "git.panel";
                case SEARCH -> "find.in-files";
                case OUTLINE -> "view.outline";
            };
            var name = switch (page) {
                case FILES -> "Project Panel";
                case GIT -> "Git Panel";
                case SEARCH -> "Search";
                case OUTLINE -> "Outline";
            };
            return Optional.of(keyed(m, id, name));
        }
        if (msg instanceof Settings.Show) {
            return Optional.of(keyed(m, "app.settings", "Settings"));
        }
        for (var c : PadCommands.REGISTRY.commands()) {
            if (c.action() instanceof Command.Send<Pad.Model, Pad.Msg>(var message)
                    && message.apply(m).filter(msg::equals).isPresent()) {
                return Optional.of(keyed(m, c.id().value(), c.title().replace("…", "")));
            }
        }
        return Optional.ofNullable(OWN.get(msg.getClass()));
    }

    /** {@code title}, then command {@code id}'s key in the user's key map when it has one. */
    private static String keyed(Pad.Model m, String id, String title) {
        return PadCommands.keyLabel(id, m.keymap(), lotus.api.Platform.current()).map(key -> title + "  " + key)
                .orElse(title);
    }
}
