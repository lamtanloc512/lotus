package lotus.studio.domain.extensions;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens to extensions and their picker. Value types. */
public sealed interface ExtensionsMessage extends Message {

  /** Open the picker on Open VSX's colour themes. */
  record Browse() implements ExtensionsMessage {}

  /** Open the picker on the extensions installed. */
  record Manage() implements ExtensionsMessage {}

  /** The field's text changed. */
  record Typed(String text) implements ExtensionsMessage {}

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements ExtensionsMessage {}

  /** Act on the chosen row (Enter): install what is offered, remove what is installed. */
  record Confirm() implements ExtensionsMessage {}

  /** Act on row {@code index} (a click). */
  record Pick(int index) implements ExtensionsMessage {}

  /** Close the picker. */
  record Close() implements ExtensionsMessage {}

  /** Search number {@code attempt}, answered. */
  record Searched(int attempt, Result<List<Listing>> found) implements ExtensionsMessage {}

  /** The extensions installed, listed. */
  record Listed(Result<List<Installed>> installed) implements ExtensionsMessage {}

  /** Install a package file ({@code .vsix}, {@code .lotusext}) the user chooses. */
  record InstallFile() implements ExtensionsMessage {}

  /** Install an extension's folder the user chooses. */
  record InstallFolder() implements ExtensionsMessage {}

  /** The user's choice of what to install; empty when they cancelled. */
  record Chosen(Result<Optional<Path>> source) implements ExtensionsMessage {
    public Chosen {
      Objects.requireNonNull(source, "source");
    }
  }

  /** An extension, installed or not (the error says why). */
  record Done(Result<Installed> installed) implements ExtensionsMessage {}

  /** The extension {@code id}, removed or not. */
  record Removed(String id, Result<Boolean> removed) implements ExtensionsMessage {}
}
