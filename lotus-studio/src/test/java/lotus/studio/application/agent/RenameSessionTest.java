package lotus.studio.application.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The Agent view header's pencil: the Rename Session dialog opens on the session's title, keeps
 * what is typed, and on save gives the session the title and writes it; a blank title is never
 * kept, the same title only closes the dialog, and cancelling leaves the session as it was.
 */
class RenameSessionTest {

  private final AgentHandler handler = new AgentHandler();

  private static Studio studio() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(Path.of("/tmp/studio-rename-test")),
            Map.of(),
            Set.of(),
            Optional.empty(),
            s.folder().facts(),
            s.folder().panel());
    var a = s.agent();
    return s.folder(folder).agent(a.with(a.session().ask("Fix the build")));
  }

  private Studio send(Studio s, AgentMessage... messages) {
    for (var m : messages) {
      s = handler.update(s, m).state();
    }
    return s;
  }

  private static List<Object> requests(Next<Studio, Message> next) {
    List<Object> leaves =
        switch (next.cmd()) {
          case Cmd.None<Message> n -> List.of();
          case Cmd.Leaf<Message> leaf -> List.of(leaf);
          case Cmd.Batch<Message>(var all) -> List.copyOf(all);
        };
    return leaves.stream()
        .mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  @Provide
  Arbitrary<String> titles() {
    return Arbitraries.strings()
        .alpha()
        .numeric()
        .withChars(' ')
        .ofMinLength(1)
        .ofMaxLength(30)
        .filter(x -> !x.isBlank());
  }

  @Example
  void thePencilOpensTheDialogOnTheTitle() {
    var s = studio();
    var id = s.agent().session().id();
    var opened = send(s, new AgentMessage.Rename(id));
    assertThat(opened.agent().renaming())
        .contains(new Agent.Renaming(id, s.agent().session().title()));
    assertThat(send(s, new AgentMessage.Rename("nobody")).agent().renaming()).isEmpty();
  }

  @Property
  void savingGivesTheSessionTheTitleAndWritesIt(@ForAll("titles") String title) {
    var s = studio();
    var id = s.agent().session().id();
    var typed = send(s, new AgentMessage.Rename(id), new AgentMessage.RenameTitle(title));
    var next = handler.update(typed, new AgentMessage.SaveTitle());
    assertThat(next.state().agent().renaming()).isEmpty();
    assertThat(next.state().agent().session().title()).isEqualTo(title.strip());
    if (title.strip().equals(s.agent().session().title())) {
      assertThat(requests(next)).isEmpty();
    } else {
      assertThat(requests(next)).singleElement().isInstanceOf(SaveSession.class);
    }
  }

  @Property
  void cancellingLeavesTheSessionAsItWas(@ForAll("titles") String title) {
    var s = studio();
    var id = s.agent().session().id();
    var after =
        send(
            s,
            new AgentMessage.Rename(id),
            new AgentMessage.RenameTitle(title),
            new AgentMessage.CancelRename());
    assertThat(after.agent()).isEqualTo(s.agent());
  }

  @Example
  void aBlankTitleIsNeverKept() {
    var s = studio();
    var id = s.agent().session().id();
    var typed = send(s, new AgentMessage.Rename(id), new AgentMessage.RenameTitle("   "));
    var next = handler.update(typed, new AgentMessage.SaveTitle());
    assertThat(next.state()).isEqualTo(typed);
    assertThat(requests(next)).isEmpty();
  }
}
