package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Cmd;
import lotus.kit.Kit;
import lotus.process.Exit;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * What Lotuspad has screen readers say: every notification as it shows (title, then message), an error at once; a
 * pinned notification's updates in place say nothing; a command that ends says its name and how it ended, at once when
 * it failed or could not start.
 */
class AnnounceLawsTest {

    /** A Lotuspad as it starts on an empty folder, made once. */
    private static final class Started {
        private static final Pad.Model MODEL = start();

        private static Pad.Model start() {
            try {
                var root = java.nio.file.Files.createTempDirectory("announce");
                var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { },
                        Pad.Watcher.NONE, Pad.Shell.NONE, List::of, LanguagePort.NONE, SessionStore.NONE,
                        lotus.git.GitPort.NONE, new TerminalsTest.Recorded());
                return lotus.core.Headless.start(Lotuspad.program(root, lotus.kit.Theme.dark(), Optional.empty(), env,
                                PadView.Chrome.PLAIN), lotus.core.Size.of(1200, 800),
                        lotus.core.TextMeasurer.monospace(), lotus.api.Platform.LINUX).settle().state();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }

    private static Pad.Model model() {
        return Started.MODEL;
    }

    @SuppressWarnings("unchecked")
    private static List<Cmd.Announce<Pad.Msg>> said(Cmd<Pad.Msg> cmd) {
        return cmd.leaves().stream().filter(l -> l instanceof Cmd.Announce<?>)
                .map(l -> (Cmd.Announce<Pad.Msg>) l).toList();
    }

    @Provide
    Arbitrary<String> words() {
        return Arbitraries.oneOf(Arbitraries.of("", " ", "Saved", "Could not save", "Done!", "Install?", "Note:"),
                Arbitraries.strings().withChars("ab .:é漢").ofMaxLength(20));
    }

    @Property(tries = 300)
    void aNotificationSaysItsTitleThenItsMessageAndAnErrorAtOnce(@ForAll Kit.Tone tone,
                                                                @ForAll("words") String title,
                                                                @ForAll("words") String message) {
        var announced = said(Toasts.said(tone, title, message));
        if (title.isBlank() && message.isBlank()) {
            assertThat(announced).isEmpty();
            return;
        }
        assertThat(announced).hasSize(1);
        var a = announced.getFirst();
        assertThat(a.text()).startsWith(title.isBlank() ? message.strip() : title.strip()).endsWith(
                message.isBlank() ? title.strip() : message.strip());
        assertThat(a.how()).isEqualTo(tone == Kit.Tone.ERROR ? Access.Politeness.ASSERTIVE : Access.Politeness.POLITE);
    }

    @Property(tries = 200)
    void showingPinningAndEndingSayTheNotificationAndAPinnedUpdateSaysNothing(@ForAll Kit.Tone tone,
                                                                              @ForAll Kit.Tone later,
                                                                              @ForAll("words") String title,
                                                                              @ForAll("words") String message) {
        var m = model();
        assertThat(said(Toasts.show(m, tone, title, message).cmd()))
                .isEqualTo(said(Toasts.said(tone, title, message)));
        var pinned = Toasts.pin(m, tone, title, message);
        assertThat(said(pinned.cmd())).isEqualTo(said(Toasts.said(tone, title, message)));
        int id = m.toasts().next();
        var p = pinned.state();
        assertThat(said(Toasts.replace(p, id, later, "Downloading 40%", message, true).cmd())).isEmpty();
        assertThat(said(Toasts.replace(p, id, later, "Downloaded", message, false).cmd()))
                .isEqualTo(said(Toasts.said(later, "Downloaded", message)));
        assertThat(said(Toasts.update(p, new Toasts.Close(id)).cmd())).isEmpty();
        var gone = Toasts.update(p, new Toasts.Close(id)).state();
        assertThat(said(Toasts.replace(gone, id, later, "Downloading 50%", message, true).cmd())).isEmpty();
        assertThat(said(Toasts.replace(gone, id, later, "Downloaded", message, false).cmd()))
                .isEqualTo(said(Toasts.said(later, "Downloaded", message)));
    }

    @Provide
    Arbitrary<Exit> exits() {
        return Arbitraries.oneOf(Arbitraries.integers().between(0, 255).map(Exit.Exited::new),
                Arbitraries.integers().between(1, 31).map(Exit.Killed::new),
                Arbitraries.of("no such file", "denied").map(Exit.NotStarted::new));
    }

    @Property(tries = 300)
    void aCommandThatEndsSaysItsNameAndHowAtOnceWhenItFailed(@ForAll("words") String title, @ForAll("exits") Exit exit) {
        var announced = said(Terminals.said(title, exit));
        assertThat(announced).hasSize(1);
        var a = announced.getFirst();
        var how = Terminals.ended(exit);
        assertThat(a.text()).startsWith(title.strip()).endsWithIgnoringCase(how);
        boolean failed = exit instanceof Exit.NotStarted || exit instanceof Exit.Exited(var code) && code != 0;
        assertThat(a.how()).isEqualTo(failed ? Access.Politeness.ASSERTIVE : Access.Politeness.POLITE);
    }

    @Example
    void aNotificationWithAnActionIsSaidToo() {
        var next = Toasts.show(model(), Kit.Tone.WARNING, "A session needs an answer", "“Fix” waits for you.",
                Optional.of(new Toasts.Action("Show", new Toasts.Close(0))));
        assertThat(said(next.cmd())).extracting(Cmd.Announce::text)
                .containsExactly("A session needs an answer. “Fix” waits for you.");
    }
}
