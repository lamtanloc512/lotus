package lotus.studio.domain.extensions;

import java.util.Objects;

/**
 * An installed extension. Value type.
 *
 * @param entry its line in the index
 * @param manifest what its manifest says
 */
public record Installed(ExtensionIndex.Entry entry, ExtensionManifest manifest) {

  public Installed {
    Objects.requireNonNull(entry, "entry");
    Objects.requireNonNull(manifest, "manifest");
  }

  /** Its id. */
  public String id() {
    return entry.id();
  }
}
