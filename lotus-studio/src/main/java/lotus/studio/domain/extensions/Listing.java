package lotus.studio.domain.extensions;

import java.util.Locale;
import java.util.Objects;

/**
 * An extension the registry offers. Value type.
 *
 * @param namespace its publisher, as the registry spells it
 * @param name its name, as the registry spells it
 * @param title its name for people
 * @param description one line about it, or {@code ""}
 * @param version its newest version
 * @param downloads how many times it was downloaded
 */
public record Listing(
    String namespace,
    String name,
    String title,
    String description,
    Semver version,
    long downloads) {

  public Listing {
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(description, "description");
    Objects.requireNonNull(version, "version");
    if (!ExtensionManifest.validId(
        namespace.toLowerCase(Locale.ROOT) + "." + name.toLowerCase(Locale.ROOT))) {
      throw new IllegalArgumentException("not an extension: " + namespace + "." + name);
    }
  }

  /** Its id once installed: {@code namespace.name} in lower case. */
  public String id() {
    return (namespace + "." + name).toLowerCase(Locale.ROOT);
  }

  /** The name of its package's file in the registry: {@code namespace.name-version.vsix}. */
  public String packageFile() {
    return namespace + "." + name + "-" + version + ".vsix";
  }
}
