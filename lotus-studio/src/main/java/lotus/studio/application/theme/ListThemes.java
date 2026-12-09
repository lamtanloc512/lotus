package lotus.studio.application.theme;

import lotus.studio.application.Request;
import lotus.studio.domain.theme.Shelf;

/** List the theme files in the themes folder, each with its look. Value type. */
public record ListThemes() implements Request<Shelf> {}
