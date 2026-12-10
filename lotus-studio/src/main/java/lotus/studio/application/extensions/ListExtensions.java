package lotus.studio.application.extensions;

import java.util.List;
import lotus.studio.application.Request;
import lotus.studio.domain.extensions.Installed;

/** List the extensions installed, in id order. */
public record ListExtensions() implements Request<List<Installed>> {}
