package lotus.studio.application.extensions;

import java.util.Objects;
import lotus.studio.application.Request;

/** Remove the extension {@code id} and its folder. */
public record UninstallExtension(String id) implements Request<Boolean> {
  public UninstallExtension {
    Objects.requireNonNull(id, "id");
  }
}
