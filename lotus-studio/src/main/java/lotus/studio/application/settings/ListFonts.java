package lotus.studio.application.settings;

import java.util.List;
import lotus.studio.application.Request;

/** List the font families installed on the machine, sorted. Value type. */
public record ListFonts() implements Request<List<String>> {}
